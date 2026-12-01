package com.example.carwithin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「画布比例 = 输出比例」这条几何的回归测试（纯 JVM，`StreamProfile` 不依赖 Android）。
 *
 * 现场现象：CarLife 画布 848×480、仪表输出 1024×516，FIT 的 ratio = min(1024/848, 516/480) = 1.075，
 * 画面被缩到 912×516，左右各 56px 黑边。正解是「按仪表尺寸请求画布」，让 ratio 恰好等于 1；
 * 兜底才是切 STRETCH 拉伸铺满。这里把两条路的几何都钉死。
 *
 * 说明：为了让本文件不依赖具体车型（车型画布登记在各自的车型项里），
 * 用 1024×516 的 profile 直接构造同一组参数来验证几何。
 */
class CanvasFillTest {

    /** 与现场一致的编码参数：1024×516、30fps、4.5Mbps、H.264、等比。 */
    private fun instrumentProfile() = StreamProfile(
        1024, 516, 30, 4_500_000, 0, StreamProfile.Scale.FIT,
    )

    @Test
    fun matchingCanvasFillsTheInstrumentEdgeToEdge() {
        // 画布 = 输出：1024×516 的源铺满 1024×516 的输出，ratio = 1，四边都不留黑边。
        assertArrayEquals(floatArrayOf(0f, 0f, 1024f, 516f), instrumentProfile().rect(1024, 516), 0.01f)
    }

    @Test
    fun legacyCanvasLeaves56PixelBarsOnBothSides() {
        // 旧的 848×480 画布：ratio = 516/480 = 1.075，画面缩到 911.6×516，两侧各留 56.2px。
        // 这正是现场拍到的那两条竖黑条（上下不裁）。
        val rect = instrumentProfile().rect(848, 480)
        assertEquals(56.2f, rect[0], 0.1f)
        assertEquals(0f, rect[1], 0.1f)
        assertEquals(967.8f, rect[2], 0.1f)
        assertEquals(516f, rect[3], 0.1f)
    }

    @Test
    fun stretchFillsWithoutBarsAtTheCostOfAspect() {
        val base = instrumentProfile()
        val stretched = base.withScale(StreamProfile.Scale.STRETCH)
        assertArrayEquals(floatArrayOf(0f, 0f, 1024f, 516f), stretched.rect(848, 480), 0.01f)
        assertEquals(StreamProfile.Scale.STRETCH, stretched.scale())
        // 其余字段一个都不能变，否则编码参数会被这次「只改铺满方式」带偏。
        assertEquals(base.width(), stretched.width())
        assertEquals(base.height(), stretched.height())
        assertEquals(base.fps(), stretched.fps())
        assertEquals(base.bitrate(), stretched.bitrate())
        assertEquals(base.rotation(), stretched.rotation())
        assertEquals(base.codec(), stretched.codec())
        assertEquals(base.jpegQuality(), stretched.jpegQuality())
        assertEquals(base.transport(), stretched.transport())
    }

    @Test
    fun withScaleIsANoOpWhenTheScaleAlreadyMatches() {
        val profile = instrumentProfile()
        // 同一引用，调用方才能用 `profile !== base` 判断「真的换了铺满方式」，
        // 否则默认的等比会白记一条日志。
        assertSame(profile, profile.withScale(StreamProfile.Scale.FIT))
        assertSame(profile, profile.withScale(profile.scale()))
    }

    @Test
    fun fillModeMapsToOneUnchangedScaleSemantic() {
        // 开关只在这两个 Scale 之间切换，FramePacing 依赖的语义不能被换掉。
        assertEquals(StreamProfile.Scale.FIT, FillMode.FIT.scale)
        assertEquals(StreamProfile.Scale.STRETCH, FillMode.STRETCH.scale)
        assertEquals(2, FillMode.entries.size)
        assertEquals(FillMode.FIT, FillMode.entries.first())
    }

    @Test
    fun modelsThatDoNotOptInKeepTheLegacyCanvas() {
        // 给 InstrumentModel 加画布参数时，默认值必须还是老的 848×480，
        // 否则没参与这次改动的车型会被静默改掉请求尺寸。
        assertEquals(InstrumentOutput.WIDTH, InstrumentModel.NINEBOT_FIVE.canvasWidth)
        assertEquals(InstrumentOutput.HEIGHT, InstrumentModel.NINEBOT_FIVE.canvasHeight)
        InstrumentModel.entries.forEach { model ->
            assertTrue(model.name, model.canvasWidth > 0)
            assertTrue(model.name, model.canvasHeight > 0)
        }
    }
}
