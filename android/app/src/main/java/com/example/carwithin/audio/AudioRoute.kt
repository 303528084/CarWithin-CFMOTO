// Portions derived from MoreLife (c) 2026, MIT. See docs/android-morelife-port.md.
package com.example.carwithin.audio

import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.content.Context
import android.os.Build

/**
 * 音频出口：设备枚举与命名、音频焦点、真实出口核对。
 *
 * 从 [AudioOut] 拆出来单独负责「声音最终从哪出去」，因为这部分和 PCM/AAC 解码没关系，
 * 而且是最容易踩坑的一段：
 *  - CarWith 用 REMOTE_SUBMIX 抓本机媒体声音，我们的输出会被同一条旁路吸走；
 *  - 焦点失去时只能压低音量，绝不能 pause()（一暂停 write() 就阻塞，整条链路反压）。
 */
internal class AudioRoute(private val context: Context?, private val log: (String) -> Unit) {

    companion object {
        fun typeName(type: Int): String = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "听筒"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "扬声器"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "有线耳麦"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "有线耳机"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "蓝牙通话"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "蓝牙媒体"
            AudioDeviceInfo.TYPE_HDMI -> "HDMI"
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB 耳机"
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "虚拟声卡(被采集)"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "蓝牙 LE 耳机"
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> "蓝牙 LE 音箱"
            else -> "type=$type"
        }

        fun label(device: AudioDeviceInfo): String =
            "${typeName(device.type)}·${device.productName}"
    }

    private val manager: AudioManager?
        get() = context?.getSystemService(AudioManager::class.java)

    private var focusRequest: AudioFocusRequest? = null
    private var lastRouteKey = ""
    private var trackProvider: (() -> AudioTrack?)? = null

    /** 焦点回调需要拿到当前 track 来做 ducking；由 AudioOut 在轨建立后注入。 */
    fun attachTrack(provider: () -> AudioTrack?) {
        trackProvider = provider
    }

    /** 首次建轨后打一行环境：媒体音量、静音状态、全部输出设备。 */
    fun logEnvironment() {
        val audio = manager ?: return
        val volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val muted = audio.isStreamMute(AudioManager.STREAM_MUSIC)
        val devices = runCatching {
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).joinToString(", ") { label(it) }
        }.getOrDefault("读取失败")
        log("环境 媒体音量 $volume/$max${if (muted) "（静音）" else ""} · 输出设备 [$devices]")
        AudioOut.Stats.note = "音量 $volume/$max"
    }

    /** 申请焦点（AUDIOFOCUS_GAIN）。重复调用是空转。 */
    fun requestFocus(attributes: AudioAttributes) {
        val audio = manager ?: return
        if (focusRequest != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { change ->
                log("音频焦点变化 $change")
                // 失去焦点只压低音量，绝不 pause：一旦暂停，write() 会阻塞，
                // 整条 media 通道跟着反压，视频也会卡住。
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                        runCatching { trackProvider?.invoke()?.setVolume(0.3f) }

                    AudioManager.AUDIOFOCUS_GAIN ->
                        runCatching { trackProvider?.invoke()?.setVolume(1f) }

                    else -> Unit
                }
            }
            .build()
        val result = runCatching { audio.requestAudioFocus(request) }.getOrElse { -1 }
        focusRequest = request
        log("音频焦点" + if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) "已获取" else "被拒绝($result)")
    }

    fun abandonFocus() {
        val request = focusRequest ?: return
        focusRequest = null
        runCatching { manager?.abandonAudioFocusRequest(request) }
    }

    /** 核对真实出口；落到虚拟声卡就改走物理设备。 */
    fun checkRoute(track: AudioTrack?, speakerOnly: Boolean, force: Boolean = false) {
        val out = track ?: return
        val device = out.routedDevice
        val key = device?.let { "${it.type}:${it.id}" } ?: "none"
        if (!force && key == lastRouteKey) return
        lastRouteKey = key
        val text = device?.let { label(it) } ?: "未确定"
        AudioOut.Stats.route = text
        if (device == null || device.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX) {
            log("输出落到${if (device == null) "未知设备" else "虚拟声卡"}（大概率被采集旁路），改走物理输出")
            pinPhysical(out, speakerOnly)
        } else {
            log("实际输出 $text")
        }
    }

    /** 强制走手机扬声器：蓝牙连通但仍想外放时用。 */
    fun preferSpeaker(track: AudioTrack) = pinPhysical(track, speakerOnly = true)

    fun pinPhysical(track: AudioTrack, speakerOnly: Boolean) {
        val audio = manager ?: return
        val outputs = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
            ?: return
        val target = if (speakerOnly) {
            outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        } else {
            outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            } ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        }
        if (target == null) {
            log("没有可用的物理输出设备")
            return
        }
        val ok = runCatching { track.preferredDevice = target }.isSuccess
        log("指定输出 → ${label(target)}（${if (ok) "已提交" else "被拒绝"}）")
    }

    fun resetRouteKey() {
        lastRouteKey = ""
    }

    fun release() {
        abandonFocus()
        AudioOut.Stats.route = "—"
    }

    /**
     * 建 AudioTrack：声明 USAGE_MEDIA + ALLOW_CAPTURE_BY_NONE（API 29+），
     * 播放后核对真实出口。失败返回 null，由 AudioOut 决定是否放弃接管。
     */
    fun openTrack(sampleRate: Int, channels: Int, speakerOnly: Boolean): AudioTrack? {
        val channelMask =
            if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBytes <= 0) {
            log("AudioTrack 不支持 ${sampleRate}Hz/${channels}ch")
            return null
        }

        // 关键：把自己从“可被采集”里摘出去，否则会被 CarWith 的 REMOTE_SUBMIX 旁路吸走。
        val attributesBuilder = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            attributesBuilder.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
        }
        val attributes = attributesBuilder.build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(channelMask)
            .build()

        val created = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBytes * 4)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrElse { error ->
            log("创建 AudioTrack 失败：${error.javaClass.simpleName}")
            return null
        }

        if (created.state != AudioTrack.STATE_INITIALIZED) {
            log("AudioTrack 初始化失败 state=${created.state}")
            runCatching { created.release() }
            return null
        }

        logEnvironment()
        requestFocus(attributes)
        if (speakerOnly) preferSpeaker(created)
        created.play()
        runCatching { created.setVolume(1f) }
        resetRouteKey()
        checkRoute(created, speakerOnly, force = true)
        return created
    }
}
