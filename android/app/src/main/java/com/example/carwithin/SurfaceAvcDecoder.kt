package com.example.carwithin

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/** Used by one CarLife session. Call feed, attach and close under that session's lock. */
internal class SurfaceAvcDecoder(private val callbackHandler: Handler) {
    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    @Volatile private var activeDecoder: MediaCodec? = null
    private val rendered = AtomicLong()
    val framesRendered: Long get() = rendered.get()

    /**
     * 帧到达时刻（纳秒），用来量「帧到达 → 真正上屏」这段解码渲染延迟。
     *
     * 为什么需要它：现场反馈「点返回、切换功能特别慢」，但慢在哪一段完全没数据。这条链路
     * 有两段可能：①我们自己的解码/渲染积压（这一项能量出来）②对端把车机 UI 画完再编码
     * 发过来（我们量不到）。分开之后才知道值不值得改。
     *
     * 解码基本是 FIFO，所以上屏回调时 poll 最老的一个到达时刻，拿到的就是这一帧的近似延迟。
     * 容量 64：真积压到这个数早就出问题了，丢掉的只是采样。
     */
    private val arrivals = java.util.concurrent.LinkedBlockingQueue<Long>(64)
    @Volatile var lastLatencyMs = 0L
        private set
    @Volatile var peakLatencyMs = 0L
        private set

    /** 读一次并清零峰值，供每秒心跳打一行用。 */
    fun takePeakLatencyMs(): Long {
        val peak = peakLatencyMs
        peakLatencyMs = 0L
        return peak
    }

    /** 触摸时刻（elapsedRealtime），由会话在 DOWN 时写入；上屏回调消费一次就清零。 */
    @Volatile var touchAt = 0L

    /** 每有一帧真正上屏就回调一次（在 callbackHandler 线程上），给会话算「触摸→上屏」用。 */
    @Volatile var onFrameShown: (() -> Unit)? = null
    val needsKeyFrame: Boolean get() = surface?.isValid == true && codec == null
    var dropped = 0L
        private set
    var width = 0
        private set
    var height = 0
        private set

    fun attach(next: Surface?) {
        if (next === surface) return
        closeCodec()
        surface = next
    }

    fun feed(data: ByteArray, key: Boolean, sps: ByteArray?, pps: ByteArray?, pts: Long, w: Int, h: Int) {
        val output = surface?.takeIf { it.isValid } ?: return
        if (codec == null) {
            if (!key || sps == null || pps == null) return
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
                format.setByteBuffer("csd-0", ByteBuffer.wrap(sps))
                format.setByteBuffer("csd-1", ByteBuffer.wrap(pps))
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)
                decoder.configure(format, output, null, 0)
                decoder.setOnFrameRenderedListener({ instance, _, systemNanos ->
                    if (activeDecoder === instance) {
                        rendered.incrementAndGet()
                        // 这一帧从「到达」到「上屏」花了多久，见 arrivals 的注释。
                        //
                        // ⚠️ 不能直接用 systemNanos：官方文档说它和 `System.nanoTime()` 同一
                        // 时间基，但**实测这台机器（23113RKC6C / MIUI）给的是另一个基**。
                        // 直接相减得到 -9100404 ms（≈ 差值正好等于系统运行时长），说明它是个
                        // 从 0 起算的小数值，不是 nanoTime。
                        //
                        // 所以只做一次「同基校验」：和现在相差不到 1 秒才信它；否则退化成
                        // 「回调触发时刻」——比真实上屏晚几毫秒（handler 派发），偏大，但方向对。
                        val nowNs = System.nanoTime()
                        val sameBase = kotlin.math.abs(nowNs - systemNanos) < 1_000_000_000L
                        val shownNs = if (sameBase) systemNanos else nowNs
                        val arrived = arrivals.poll()
                        if (arrived != null) {
                            val ms = (shownNs - arrived) / 1_000_000
                            lastLatencyMs = ms
                            if (ms > peakLatencyMs) peakLatencyMs = ms
                        }
                        onFrameShown?.invoke()
                    }
                }, callbackHandler)
                decoder.start()
                codec = decoder
                activeDecoder = decoder
                width = w
                height = h
            } catch (failure: Exception) {
                decoder.release()
                throw failure
            }
        }
        val decoder = checkNotNull(codec)
        drain(decoder)
        val index = decoder.dequeueInputBuffer(10_000)
        if (index < 0) {
            dropped++
            closeCodec()
            return
        }
        val buffer = checkNotNull(decoder.getInputBuffer(index))
        buffer.clear()
        check(buffer.remaining() >= data.size) { "CarLife 视频帧大于解码缓冲区" }
        buffer.put(data)
        arrivals.offer(System.nanoTime())
        decoder.queueInputBuffer(index, 0, data.size, pts, 0)
        drain(decoder)
    }

    private fun drain(decoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = decoder.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val format = decoder.outputFormat
                width = size(format, MediaFormat.KEY_WIDTH, "crop-left", "crop-right")
                height = size(format, MediaFormat.KEY_HEIGHT, "crop-top", "crop-bottom")
                continue
            }
            if (index < 0) return
            decoder.releaseOutputBuffer(index, info.size > 0)
        }
    }

    private fun size(format: MediaFormat, dimension: String, start: String, end: String): Int {
        if (!format.containsKey(end)) return format.getInteger(dimension)
        return format.getInteger(end) + 1 - if (format.containsKey(start)) format.getInteger(start) else 0
    }

    fun closeCodec() {
        val decoder = codec ?: return
        codec = null
        activeDecoder = null
        runCatching { decoder.stop() }
        decoder.release()
    }
}
