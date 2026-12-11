// Portions derived from MoreLife (c) 2026, MIT. See docs/android-morelife-port.md.
package com.example.carwithin.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import com.example.carwithin.DiagLog
import kotlin.math.PI
import kotlin.math.sin

/**
 * 车机没有喇叭：CarLife 的 media 通道（9240）原本是给车机功放用的。我们扮演车机，
 * 就得把它读走（不读会反压整条链路），顺带在手机上播出来。
 *
 * 三个真机踩过的坑：
 *  1. 首包是 8 字节 protobuf 格式声明，不是声音；采样率写死 48k 会让 44.1k 的流变调。
 *  2. 发送端（CarWith）用 REMOTE_SUBMIX 抓本机声音，我们的输出会被同一条旁路吸走；
 *     所以 AudioTrack 声明 ALLOW_CAPTURE_BY_NONE（API 29+），并盯住真实出口。
 *  3. 后台播媒体要申请音频焦点；失焦只降音量不 pause()——一旦暂停，write() 会阻塞。
 *
 * 线程：`feed()` 由 media 读线程调用，`release()` 由会话收尾（主线程）调用。
 * 因此 `release()` 只置 closed 标志并关流，**不**在锁外拆 track：残留的一帧
 * 看到 closed 就直接丢弃，不会重建 AudioTrack 造成泄漏或抢回焦点。
 *
 * 出口设备、焦点、格式解码分别交给 [AudioRoute] 与 [AudioDecoder]。
 */
class AudioOut(
    private val context: Context?,
    private val log: (String) -> Unit = { DiagLog.log("AUDIO", it) },
    /** 每次 feed 都读一遍，设置页开关即时生效。 */
    private val enabled: () -> Boolean = { true },
    private val forceSpeaker: () -> Boolean = { false },
) {

    companion object {
        private const val TAG = "[AUD]"
        private const val DEFAULT_RATE = 44_100
        private const val DEFAULT_CHANNELS = 2
        private const val TONE_HZ = 440.0

        /** 单次 write 超过这个时间才视为「阻塞」并放弃接管（正常 write 是毫秒级）。 */
        private const val BLOCK_GUARD_MS = 3_000L

        /** 试听：走和投屏完全相同的 AudioTrack 配置，能听到就说明输出通路没问题。 */
        fun playTone(context: Context, forceSpeaker: Boolean, seconds: Double = 2.0) {
            val probe = AudioOut(context, { DiagLog.log("AUDIO", it) }, { true }, { forceSpeaker })
            try {
                probe.tone(forceSpeaker, seconds)
            } finally {
                probe.release()
            }
        }
    }

    private enum class Mode { UNKNOWN, PCM, AAC }

    /** 诊断报告读的运行状态快照。 */
    object Stats {
        @Volatile var format: String = "未开始"
        @Volatile var route: String = "—"
        @Volatile var writtenKb: Long = 0
        @Volatile var note: String = ""
    }

    private val route = AudioRoute(context, log)
    private val decoder = AudioDecoder(log)

    private var mode = Mode.UNKNOWN
    private var firstPacketLogged = false
    private var firstWriteLogged = false
    private var playing = false

    /** media 读线程与 release() 之间的唯一闩锁；置位后 feed 一律丢弃。 */
    @Volatile
    private var closed = false

    @Volatile
    private var failed = false

    /** 正在 write 的标志与开始时刻：看门狗用它判断「write 永久阻塞」。 */
    @Volatile
    private var inWrite = false

    @Volatile
    private var writeStartedAt = 0L

    @Volatile
    private var watchdog: Thread? = null

    private var pcmRate = DEFAULT_RATE
    private var pcmChannels = DEFAULT_CHANNELS
    private var pcmBits = 16

    private var track: AudioTrack? = null
    private var trackRate = 0
    private var trackChannels = 0
    private var trackSpeakerOnly = false

    private var playedBytes = 0L
    private var logStep = 0L
    private var writeFailures = 0

    /** media 通道收到一包（12 字节通道头已剥掉）。 */
    fun feed(payload: ByteArray) {
        if (closed || failed || payload.isEmpty() || !enabled()) return

        // 1. 先看是不是「格式声明包」——它不是声音，写进去只有爆音
        val config = AudioFormatHint.parse(payload)
        if (config != null) {
            applyConfig(config[0], config[1], config[2])
            return
        }

        if (!firstPacketLogged) {
            firstPacketLogged = true
            log("$TAG 首包 ${payload.size}B · 头 ${hex(payload, 16)}")
        }
        try {
            if (mode == Mode.UNKNOWN) mode = detect(payload)
            when (mode) {
                Mode.AAC -> {
                    val usable = decoder.decode(payload) { pcm -> writePcm(pcm) }
                    if (!usable) {
                        // 本机没有 AAC 解码器：继续重试只会每包建一次 codec + 刷日志。
                        failed = true
                        log("$TAG AAC 解码不可用，停止接管音频")
                        dropTrack()
                        return
                    }
                    decoder.outputRate.takeIf { it > 0 }?.let { pcmRate = it }
                    decoder.outputChannels.takeIf { it > 0 }?.let { pcmChannels = it }
                }

                Mode.PCM -> writePcm(payload)
                Mode.UNKNOWN -> Unit
            }
            val step = playedBytes / (512 * 1024)
            if (step > logStep) {
                logStep = step
                log("$TAG 已播放 ${playedBytes / 1024}KB · ${pcmRate}Hz/${pcmChannels}ch · 出口 ${Stats.route}")
                Stats.writtenKb = playedBytes / 1024
                route.checkRoute(track, trackSpeakerOnly)
            }
        } catch (error: Throwable) {
            failed = true
            log("$TAG 播放失败，停止接管音频：${error.javaClass.simpleName}: ${error.message}")
            dropTrack()
        }
    }

    /**
     * 会话收尾。只置标志 + 关解码器/焦点；track 由 media 线程或看门狗收尾，
     * 避免主线程在 write() 进行中 flush/release。
     */
    fun release() {
        closed = true
        decoder.release()
        route.release()
        watchdog?.interrupt()
        watchdog = null
        if (!inWrite) dropTrack() else failed = true
        playing = false
    }

    // ---------------- 格式判定 ----------------

    private fun applyConfig(rate: Int, channels: Int, bits: Int) {
        val changed = rate != pcmRate || channels != pcmChannels || bits != pcmBits
        pcmRate = rate
        pcmChannels = channels
        pcmBits = bits
        if (bits != 16) {
            log("$TAG 发送端声明 ${bits}bit，本机按 16bit 输出")
        }
        if (changed || mode == Mode.UNKNOWN) {
            log("$TAG 发送端声明 ${rate}Hz/${channels}ch/${bits}bit")
        }
        Stats.format = "${pcmRate}Hz/${pcmChannels}ch/${pcmBits}bit"
        if (mode == Mode.UNKNOWN) mode = Mode.PCM
    }

    private fun detect(payload: ByteArray): Mode {
        if (decoder.isAdts(payload)) {
            val rate = decoder.sampleRate(payload, pcmRate)
            log("$TAG 判定为 AAC/ADTS（${rate}Hz）")
            Stats.format = "AAC ${rate}Hz"
            return Mode.AAC
        }
        log("$TAG 判定为裸 PCM ${pcmRate}Hz/${pcmChannels}ch（无 ADTS 头）")
        Stats.format = "${pcmRate}Hz/${pcmChannels}ch/${pcmBits}bit"
        return Mode.PCM
    }

    // ---------------- PCM ----------------

    private fun writePcm(data: ByteArray) {
        if (closed) return
        val out = ensureTrack(pcmRate, pcmChannels, forceSpeaker()) ?: return
        val startedAt = SystemClock.elapsedRealtime()
        val written = try {
            inWrite = true
            writeStartedAt = startedAt
            out.write(data, 0, data.size)
        } catch (error: Throwable) {
            log("$TAG 写入异常，重建输出：${error.javaClass.simpleName}")
            dropTrack()
            return
        } finally {
            inWrite = false
        }
        if (!closed && SystemClock.elapsedRealtime() - startedAt > BLOCK_GUARD_MS) {
            // 阻塞超阈值说明对端把整条通道压死了；继续写只会拖住读线程，放弃接管。
            failed = true
            log("$TAG 单次写入 ${SystemClock.elapsedRealtime() - startedAt}ms，判定阻塞，停止接管音频")
            dropTrack()
            return
        }
        if (written < 0) {
            writeFailures++
            if (writeFailures == 1 || writeFailures % 64 == 0) {
                log("$TAG 写入失败 code=$written（连续 $writeFailures 次）")
                Stats.note = "写入失败 $written"
            }
            if (writeFailures >= 8) dropTrack()
            return
        }
        writeFailures = 0
        playedBytes += written
        if (!firstWriteLogged) {
            firstWriteLogged = true
            log("$TAG 首次写入 ${written}/${data.size}B · 输出 ${trackRate}Hz/${trackChannels}ch")
        }
    }

    private fun ensureTrack(sampleRate: Int, channels: Int, speakerOnly: Boolean): AudioTrack? {
        if (closed) return null
        val current = track
        if (current != null &&
            trackRate == sampleRate &&
            trackChannels == channels &&
            trackSpeakerOnly == speakerOnly
        ) {
            if (current.playState != AudioTrack.PLAYSTATE_PLAYING) {
                runCatching { current.play() }
                log("$TAG 输出被暂停，重新 play()")
            }
            return current
        }
        dropTrack()

        val created = openTrack(sampleRate, channels, speakerOnly) ?: return null
        if (closed) {
            // release() 恰好在我们建轨期间到达：直接收回，绝不留下一个没人释放的 AudioTrack。
            runCatching { created.release() }
            return null
        }
        track = created
        trackRate = sampleRate
        trackChannels = channels
        trackSpeakerOnly = speakerOnly
        route.attachTrack { track }
        startWatchdog()
        if (!playing) {
            playing = true
            log(
                "$TAG 开始播放 ${sampleRate}Hz/${channels}ch" +
                    if (speakerOnly) "（强制扬声器）" else "（跟随系统路由）",
            )
        }
        return created
    }

    private fun openTrack(sampleRate: Int, channels: Int, speakerOnly: Boolean): AudioTrack? =
        route.openTrack(sampleRate, channels, speakerOnly)

    /**
     * 写阻塞看门狗：AudioTrack.write 在缓冲区持续满时会无限阻塞，把 media 读线程钉死；
     * 写完再判超时兜不住「永久阻塞」，所以需要独立线程定时检查。
     */
    private fun startWatchdog() {
        if (watchdog != null) return
        val worker = Thread({
            while (!closed) {
                try {
                    Thread.sleep(500)
                } catch (interrupted: InterruptedException) {
                    return@Thread
                }
                if (inWrite && SystemClock.elapsedRealtime() - writeStartedAt > BLOCK_GUARD_MS) {
                    failed = true
                    log("$TAG 写入阻塞超过 ${BLOCK_GUARD_MS}ms（对端在反压），停止接管音频")
                    runCatching { track?.pause() }
                    runCatching { track?.flush() }
                    runCatching { track?.release() }
                    track = null
                    return@Thread
                }
            }
        }, "audio-watchdog")
        worker.isDaemon = true
        watchdog = worker
        worker.start()
    }

    private fun dropTrack() {
        val old = track ?: return
        track = null
        trackRate = 0
        trackChannels = 0
        playing = false
        runCatching { if (inWrite) old.pause() }
        runCatching { old.flush() }
        runCatching { old.release() }
    }

    // ---------------- 试听 ----------------

    private fun tone(forceSpeaker: Boolean, seconds: Double) {
        mode = Mode.PCM
        pcmRate = DEFAULT_RATE
        pcmChannels = DEFAULT_CHANNELS
        pcmBits = 16
        val out = ensureTrack(pcmRate, pcmChannels, forceSpeaker) ?: return
        log("$TAG 试听开始 ${seconds}s · ${TONE_HZ.toInt()}Hz")
        val total = (pcmRate * pcmChannels * 2 * seconds).toInt()
        val chunk = ByteArray(4096)
        var produced = 0
        var phase = 0.0
        while (produced < total) {
            for (frame in 0 until chunk.size / 4) {
                val value = (sin(phase) * 0.3 * Short.MAX_VALUE).toInt()
                phase += 2 * PI * TONE_HZ / pcmRate
                if (phase > 2 * PI) phase -= 2 * PI
                chunk[frame * 4] = (value and 0xff).toByte()
                chunk[frame * 4 + 1] = ((value shr 8) and 0xff).toByte()
                chunk[frame * 4 + 2] = chunk[frame * 4]
                chunk[frame * 4 + 3] = chunk[frame * 4 + 1]
            }
            val size = minOf(chunk.size, total - produced)
            val written = runCatching { out.write(chunk, 0, size) }.getOrElse { -1 }
            if (written < 0) {
                log("$TAG 试听写入失败 code=$written")
                return
            }
            produced += written
        }
        runCatching { Thread.sleep(((seconds + 0.6) * 1000).toLong()) }
        log("$TAG 试听结束 · 实际写入 ${produced}B · 出口 ${Stats.route}")
    }

    private fun hex(data: ByteArray, max: Int): String =
        data.take(max).joinToString(" ") { "%02x".format(it) }
}
