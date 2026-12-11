// Portions derived from MoreLife (c) 2026, MIT. See docs/android-morelife-port.md.
package com.example.carwithin.audio

import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer

/**
 * AAC/ADTS 解码：ADTS 头解析 + MediaCodec 解码 + 把 PCM 交给调用方。
 *
 * 关键：**配置态与输出态必须分开**。解码器输出格式（`INFO_OUTPUT_FORMAT_CHANGED`）
 * 在 HE-AAC 的 SBR 倍频、部分机型重采样到 48k 时与 ADTS 头声明不同；如果把它写回
 * 配置态，下一包就会判定"格式变了"→ 重建解码器，形成每包一次 create/release。
 * 所以这里只暴露 `outputRate/outputChannels`，`ensure()` 始终按 ADTS 头比对。
 */
internal class AudioDecoder(private val log: (String) -> Unit) {

    private var codec: MediaCodec? = null
    private var codecRate = 0
    private var codecChannels = 0

    /** 解码器实际输出格式（可能被重采样/倍频），只用于建 AudioTrack。 */
    @Volatile
    var outputRate: Int = 0
        private set

    @Volatile
    var outputChannels: Int = 0
        private set

    /** ADTS 头同步字判定。payload 太短一律当 PCM，不做猜测。 */
    fun isAdts(payload: ByteArray): Boolean = payload.size > 7 &&
        (payload[0].toInt() and 0xff) == 0xff &&
        (payload[1].toInt() and 0xf0) == 0xf0 &&
        (payload[1].toInt() and 0x06) != 0

    fun sampleRate(payload: ByteArray, fallback: Int): Int {
        if (payload.size < 3) return fallback
        val index = (payload[2].toInt() and 0x3c) shr 2
        val table = intArrayOf(
            96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050,
            16000, 12000, 11025, 8000, 7350, 48000, 48000, 48000,
        )
        return table.getOrElse(index) { fallback }
    }

    fun channels(payload: ByteArray): Int {
        if (payload.size < 4) return 2
        val value = ((payload[2].toInt() and 0x01) shl 2) or ((payload[3].toInt() and 0xc0) shr 6)
        return value.coerceIn(1, 2)
    }

    /**
     * 解一包 AAC。[sink] 收到解码后的 PCM；返回 false 表示「本机没有 AAC 解码器」，
     * 调用方应永久停止接管（否则每个包都会重试创建 codec 并刷日志）。
     */
    fun decode(payload: ByteArray, sink: (ByteArray) -> Unit): Boolean {
        val rate = sampleRate(payload, 44_100)
        val channels = channels(payload)
        val decoder = ensure(payload, rate, channels) ?: return false

        val inputIndex = decoder.dequeueInputBuffer(10_000)
        if (inputIndex >= 0) {
            val input: ByteBuffer = decoder.getInputBuffer(inputIndex) ?: return true
            input.clear()
            input.put(payload, 0, payload.size)
            decoder.queueInputBuffer(inputIndex, 0, payload.size, System.nanoTime() / 1000, 0)
        }
        drain(decoder, sink)
        return true
    }

    fun release() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        codecRate = 0
        codecChannels = 0
        outputRate = 0
        outputChannels = 0
    }

    private fun ensure(payload: ByteArray, rate: Int, channels: Int): MediaCodec? {
        val current = codec
        if (current != null && codecRate == rate && codecChannels == channels) return current
        release()

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels)
        format.setByteBuffer("csd-0", config(payload, rate, channels))
        val created = runCatching { MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC) }
            .getOrNull()
        if (created == null) {
            log("设备没有 AAC 解码器")
            return null
        }
        val started = runCatching {
            created.configure(format, null, null, 0)
            created.start()
        }.isSuccess
        if (!started) {
            log("AAC 解码器启动失败")
            runCatching { created.release() }
            return null
        }
        codec = created
        codecRate = rate
        codecChannels = channels
        log("AAC 解码器就绪 ${rate}Hz/${channels}ch")
        return created
    }

    /** 从 ADTS 头拼出 AudioSpecificConfig（csd-0）：objectType 2bit + freqIndex 4bit + channel 4bit。 */
    private fun config(data: ByteArray, rate: Int, channels: Int): ByteBuffer {
        val freqIndex = intArrayOf(
            96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050,
            16000, 12000, 11025, 8000, 7350,
        ).indexOf(rate).takeIf { it >= 0 } ?: 3
        val profile = ((data[2].toInt() and 0xc0) shr 6) + 1
        val value = (profile shl 11) or (freqIndex shl 7) or (channels shl 3)
        return ByteBuffer.allocate(2).apply {
            put(((value shr 8) and 0xff).toByte())
            put((value and 0xff).toByte())
            rewind()
        }
    }

    private fun drain(decoder: MediaCodec, sink: (ByteArray) -> Unit) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            when (val index = decoder.dequeueOutputBuffer(info, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val out = decoder.outputFormat
                    outputRate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    outputChannels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                }

                else -> {
                    if (index < 0) return
                    val buffer = decoder.getOutputBuffer(index)
                    if (buffer != null && info.size > 0) {
                        val bytes = ByteArray(info.size)
                        buffer.position(info.offset)
                        buffer.get(bytes, 0, info.size)
                        sink(bytes)
                    }
                    decoder.releaseOutputBuffer(index, false)
                }
            }
        }
    }
}
