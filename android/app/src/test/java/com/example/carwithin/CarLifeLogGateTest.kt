package com.example.carwithin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CarLife 协议栈日志节流规则测试。
 *
 * 背景：把 `CarLifeLink.setSink` 接上之后，逐帧日志「视频帧 #n ...」会以 20~30 条/秒的速度
 * 涌进只有 30 行的日志区，必须节流；这里的断言锁定节流策略，防止有人「顺手」放大上限。
 */
class CarLifeLogGateTest {
    @Test
    fun firstThreeVideoFrameLinesPassSoTheHandshakeRemainsVisible() {
        assertTrue(CarLifeLogGate.shouldEmit(1))
        assertTrue(CarLifeLogGate.shouldEmit(2))
        assertTrue(CarLifeLogGate.shouldEmit(3))
    }

    @Test
    fun fourthVideoFrameLineIsDropped() {
        assertFalse(CarLifeLogGate.shouldEmit(4))
        assertFalse(CarLifeLogGate.shouldEmit(5))
        assertFalse(CarLifeLogGate.shouldEmit(102))
    }

    @Test
    fun everyHundredthLineAfterTheHeadPasses() {
        assertTrue(CarLifeLogGate.shouldEmit(103))
        assertTrue(CarLifeLogGate.shouldEmit(203))
        assertTrue(CarLifeLogGate.shouldEmit(303))
        assertFalse(CarLifeLogGate.shouldEmit(104))
        assertFalse(CarLifeLogGate.shouldEmit(202))
    }

    @Test
    fun nonPositiveIndexIsNeverEmitted() {
        assertFalse(CarLifeLogGate.shouldEmit(0))
        assertFalse(CarLifeLogGate.shouldEmit(-1))
    }

    @Test
    fun onlyVideoFrameLinesAreTreatedAsPerFrameLogs() {
        assertTrue(CarLifeLogGate.isVideoFrameLine("视频帧 #1 字节=1024 累计=1024 加密=false"))
        assertFalse(CarLifeLogGate.isVideoFrameLine("已连接 VIDEO 端口 8240"))
        assertFalse(CarLifeLogGate.isVideoFrameLine("通道结束：VIDEO 通道被对端重置（Connection reset）"))
    }

    @Test
    fun filterPassesEverythingExceptThrottledVideoFrameLines() {
        val filter = CarLifeLogFilter()
        // 非逐帧日志一律放行，且不占用逐帧配额。
        assertTrue(filter.accept("七通道连通 7240/8240/9240/9241/9242/9340/9440 耗时 18ms（第 1 次尝试）"))
        assertTrue(filter.accept("← CMD 65538 (MD_VERSION) 长度=2"))
        assertEquals(0, filter.seenVideoFrameLines())

        val emitted = (1..205).count { filter.accept("视频帧 #$it 字节=2048 累计=0 加密=true") }
        // 前 3 条 + 第 103、203 条 = 5 条放行，其余 200 条全部丢弃。
        assertEquals(5, emitted)
        assertEquals(205, filter.seenVideoFrameLines())
    }

    @Test
    fun filterDropsBlankLines() {
        val filter = CarLifeLogFilter()
        assertFalse(filter.accept(""))
        assertFalse(filter.accept("   "))
        assertEquals(0, filter.seenVideoFrameLines())
    }
}
