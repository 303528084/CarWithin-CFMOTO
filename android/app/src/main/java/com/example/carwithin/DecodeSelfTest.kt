package com.example.carwithin

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.view.Surface
import java.nio.ByteBuffer

/**
 * 本机解码延迟自测：本机编码 → 解码 → 上屏，**不需要连车机**。
 *
 * 为什么需要它：现场反馈「点返回、切功能特别慢」，但慢在哪一段一直没数据。整条链是
 * 「对端画车机 UI → 编码 → 网络 → 我们解码 → 上屏」，再加上触摸反向回去，我们**只可能
 * 改到解码和渲染这一段**。这个自测把这一段单独闭环量出来：用本机编码器造一路和 CarLife
 * 同规格（1024×576@30fps）的流，喂给自己的解码器，压到你正在看的那个 SurfaceView 上。
 *
 * 判读：
 * - 平均、峰值都在一百多毫秒以内 → 我们这段没问题，用户说的「特别慢」在对端；
 * - 几百毫秒以上，或积压一直涨 → 是我们的问题。
 *
 * ⚠️ 这个数**系统性偏低**：真实链路里还有对端的编码、网络传输、以及它自己画 UI 的时间，
 * 自测里全省掉了。所以它只能用来**排除「我们慢」**，不能用来证明「整条链就这么快」。
 *
 * 从 [ProjectionService] 拆出来，避免它继续顶 1300 行棘轮；这里只有纯编解码，不碰协议。
 */
internal object DecodeSelfTest {

    private const val WIDTH = 1024
    private const val HEIGHT = 576
    private const val FPS = 30
    private const val FRAMES = 150

    fun run(
        out: Surface,
        sourceRunning: Boolean,
        alreadyRunning: Boolean,
        markRunning: (Boolean) -> Unit,
        record: (String) -> Unit,
        postMain: (() -> Unit) -> Unit,
        onResult: (String) -> Unit,
    ) {
        if (sourceRunning) {
            val message = "自测前先停掉 CarLife：解码器和预览 Surface 被它占着"
            record(message)
            postMain { onResult(message) }
            return
        }
        if (alreadyRunning) {
            postMain { onResult("自测已经在跑了") }
            return
        }
        if (!out.isValid) {
            postMain { onResult("自测用的画面还没就绪，稍等一下再点") }
            return
        }
        markRunning(true)
        record("本机自测开始：本机编码 → 解码 → 上屏，约 6 秒")
        Thread({
            val summary = try {
                loop(out)
            } catch (failure: Throwable) {
                "自测失败：" + failure
            } finally {
                markRunning(false)
            }
            record(summary)
            postMain { onResult(summary) }
        }, "decode-selftest").start()
    }

    /** 跑一遍收数，返回一句可读的结论。 */
    private fun loop(out: Surface): String {
        val frameUs = 1_000_000L / FPS
        // 用独立的解码器实例，不碰会话里那个（这时候会话根本没起）。
        val decoder = SurfaceAvcDecoder(Handler(Looper.getMainLooper()))
        val latencySum = java.util.concurrent.atomic.AtomicLong()
        val shown = java.util.concurrent.atomic.AtomicLong()
        decoder.onFrameShown = {
            latencySum.addAndGet(decoder.lastLatencyMs)
            shown.incrementAndGet()
        }
        decoder.attach(out)

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = encoder.createInputSurface()
        encoder.start()
        val gpu = GpuEncoderSurface(inputSurface, WIDTH, HEIGHT)

        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint()
        val info = MediaCodec.BufferInfo()
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        var fed = 0

        try {
            for (i in 0 until FRAMES) {
                val startedNs = System.nanoTime()
                // 每帧挪一根竖条：画面真的在变，编码器才会吐出接近真实码率的帧，
                // 解码开销才不会被「静止画面几乎全是跳过块」低估。
                canvas.drawColor(android.graphics.Color.rgb(12, 18, 28))
                paint.color = android.graphics.Color.rgb(240, 200, 60)
                val barX = (i * 12) % (WIDTH - 120)
                canvas.drawRect(barX.toFloat(), 0f, (barX + 120).toFloat(), HEIGHT.toFloat(), paint)
                gpu.submit(bitmap, i * frameUs, true)

                // 把编码器已经吐出来的帧全部转手喂给解码器。
                while (true) {
                    val index = encoder.dequeueOutputBuffer(info, 0)
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val changed = encoder.outputFormat
                        sps = changed.getByteBuffer("csd-0")?.let(::toBytes) ?: sps
                        pps = changed.getByteBuffer("csd-1")?.let(::toBytes) ?: pps
                        continue
                    }
                    if (index < 0) continue
                    val buffer = encoder.getOutputBuffer(index)
                    if (buffer == null) {
                        encoder.releaseOutputBuffer(index, false)
                        continue
                    }
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!isConfig && info.size > 0 && sps != null && pps != null) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val data = ByteArray(info.size)
                        buffer.get(data)
                        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        decoder.feed(data, key, sps, pps, i * frameUs, WIDTH, HEIGHT)
                        fed++
                    }
                    encoder.releaseOutputBuffer(index, false)
                }

                // 按目标帧率配速。喂太快会让解码器积压，量出来的就不是稳态延迟了。
                val spentMs = (System.nanoTime() - startedNs) / 1_000_000
                val restMs = frameUs / 1000 - spentMs
                if (restMs > 0) Thread.sleep(restMs)
            }
        } finally {
            runCatching { gpu.close() }      // 内部会 release inputSurface
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
        }

        // 等最后几帧走完解码流水线再收数。
        Thread.sleep(500)
        val rendered = shown.get()
        val average = if (rendered > 0) latencySum.get() / rendered else 0
        decoder.closeCodec()
        return "自测完成：" + fed + " 帧送入 / " + rendered + " 帧上屏" +
            "，平均解码延迟 " + average + " ms" +
            "，峰值 " + decoder.takePeakLatencyMs() + " ms" +
            "，积压 " + (fed - rendered) +
            "（不含对端编码、网络、对端画 UI 的时间）"
    }

    private fun toBytes(buffer: ByteBuffer): ByteArray {
        val copy = buffer.duplicate()
        val bytes = ByteArray(copy.remaining())
        copy.get(bytes)
        return bytes
    }
}
