package com.example.carwithin

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.example.carwithin.vendor.media.H264Decoder

/**
 * 本机自测：量「解码 + 渲染」这一段占多少延迟，**不需要连车机**。
 *
 * 逻辑原本内联在 [ProjectionService] 里（`runDecodeSelfTest` + `runSelfTestLoop`），
 * 抽出来只为让服务类保持可读；行为、判读口径与线程模型都没有改动。
 */
internal object DecodeSelfTest {

    /**
     * [out] 由调用方给（界面上那个自测用的 SurfaceView）。不抢会话里的预览 Surface：
     * 没连车机时主页根本不挂预览，那条路径永远是 null。
     * [onResult] 在**主线程**回调，供 UI 弹结果；同时也会 `record` 一份进日志。
     */
    fun run(
        out: Surface,
        sourceRunning: Boolean,
        alreadyRunning: Boolean,
        markRunning: (Boolean) -> Unit,
        record: (String) -> Unit,
        postMain: ((() -> Unit) -> Unit),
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
                runLoop(out)
            } catch (failure: Throwable) {
                "自测失败：" + failure
            } finally {
                markRunning(false)
            }
            record(summary)
            postMain { onResult(summary) }
        }, "decode-selftest").start()
    }

    private fun runLoop(out: Surface): String {
        val width = 1024
        val height = 576
        val fps = 30
        val frames = 150                     // 30fps × 5 秒
        val frameUs = 1_000_000L / fps

        // 用独立的解码器实例，不碰会话里那个（这时候会话根本没起）。
        val decoder = SurfaceAvcDecoder(Handler(Looper.getMainLooper()))
        val latencySum = java.util.concurrent.atomic.AtomicLong()
        val shown = java.util.concurrent.atomic.AtomicLong()
        decoder.onFrameShown = {
            // 监听器里先更新 lastLatencyMs 再回调 onFrameShown，所以这里读到的就是这一帧的。
            latencySum.addAndGet(decoder.lastLatencyMs)
            shown.incrementAndGet()
        }
        decoder.attach(out)

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = encoder.createInputSurface()
        encoder.start()
        val gpu = GpuEncoderSurface(inputSurface, width, height)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint()
        val info = MediaCodec.BufferInfo()
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        var fed = 0

        try {
            for (i in 0 until frames) {
                val startedNs = System.nanoTime()
                // 每帧挪一根竖条：画面真的在变，编码器才会吐出接近真实码率的帧，
                // 解码开销才不会被「静止画面几乎全是跳过块」低估。
                canvas.drawColor(android.graphics.Color.rgb(12, 18, 28))
                paint.color = android.graphics.Color.rgb(240, 200, 60)
                val barX = (i * 12) % (width - 120)
                canvas.drawRect(barX.toFloat(), 0f, (barX + 120).toFloat(), height.toFloat(), paint)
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
                        decoder.feed(data, key, sps, pps, i * frameUs, width, height)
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

    private fun toBytes(buffer: java.nio.ByteBuffer): ByteArray {
        val copy = buffer.duplicate()
        val bytes = ByteArray(copy.remaining())
        copy.get(bytes)
        return bytes
    }
}
