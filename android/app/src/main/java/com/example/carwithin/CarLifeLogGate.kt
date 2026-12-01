package com.example.carwithin

import java.util.concurrent.atomic.AtomicInteger

/**
 * CarLife 协议栈日志的节流规则（纯函数，便于单测）。
 *
 * 背景：`CarLifeLink.d(...)` 里有一条逐帧日志「视频帧 #n ...」，一旦把 sink 接到日志区，
 * 不节流会在一秒内刷爆 30 行的 UI 日志缓冲，反而看不到握手过程。
 * 策略：以「视频帧」开头的行只放行前 [HEAD_LINES] 条，之后每 [STRIDE] 条放行 1 条；
 * 其余日志一律放行（它们本来就有各自的上限，例如 CMD 只打 60 条）。
 */
internal object CarLifeLogGate {
    /** 逐帧日志的固定前缀，必须与 `CarLifeLink.dispatch` 里的文案保持一致。 */
    const val VIDEO_FRAME_PREFIX: String = "视频帧"

    /** 每条会话开头无条件放行的逐帧日志条数。 */
    const val HEAD_LINES: Int = 3

    /** 越过 [HEAD_LINES] 之后的放行间隔。 */
    const val STRIDE: Int = 100

    /** 该条日志是否属于「逐帧」这一类。 */
    fun isVideoFrameLine(message: String): Boolean = message.startsWith(VIDEO_FRAME_PREFIX)

    /**
     * 第 [index] 条逐帧日志（从 1 开始）是否放行。
     *
     * `index = 1..3` 放行；`index = 4` 丢弃；`index = 103`、`203`… 放行。
     */
    fun shouldEmit(index: Int): Boolean {
        if (index <= 0) return false
        if (index <= HEAD_LINES) return true
        return (index - HEAD_LINES) % STRIDE == 0
    }
}

/**
 * 有状态的节流过滤器：给 [CarLifeLogGate] 套一个计数器，可直接交给 `CarLifeLink.setSink`。
 *
 * 线程安全（协议栈 7 个读线程 + 写线程都会打日志）；被丢弃的消息不保留任何引用，不会累积内存。
 */
internal class CarLifeLogFilter {
    private val videoFrameLines = AtomicInteger(0)

    /** 是否应当把这条日志写进日志区。 */
    fun accept(message: String): Boolean {
        if (message.isBlank()) return false
        if (!CarLifeLogGate.isVideoFrameLine(message)) return true
        return CarLifeLogGate.shouldEmit(videoFrameLines.incrementAndGet())
    }

    /** 已到达的逐帧日志总条数（含被丢弃的），仅用于诊断。 */
    fun seenVideoFrameLines(): Int = videoFrameLines.get()
}
