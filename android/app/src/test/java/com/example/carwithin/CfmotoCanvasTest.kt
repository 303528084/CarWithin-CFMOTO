package com.example.carwithin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 春风 6.2 寸的画布登记：请求画布必须等于该车型的输出尺寸，`rect()` 才会返回满屏。
 *
 * 本文件跟「春风 PXC 输出通道」一起走，因为它引用了 `CFMOTO_SIX` / `cfmoto62()` / `CFMOTO_PXC`；
 * 与车型无关的几何计算在 `CanvasFillTest` 里。
 */
class CfmotoCanvasTest {

    @Test
    fun onlyCfmotoRequestsTheInstrumentCanvas() {
        // 其他车型一律保持 848×480，避免顺手把已验证过的机型改坏。
        assertEquals(1024, InstrumentModel.CFMOTO_SIX.canvasWidth)
        assertEquals(516, InstrumentModel.CFMOTO_SIX.canvasHeight)
        InstrumentModel.entries.filter { it != InstrumentModel.CFMOTO_SIX }.forEach { model ->
            assertEquals(model.name, InstrumentOutput.WIDTH, model.canvasWidth)
            assertEquals(model.name, InstrumentOutput.HEIGHT, model.canvasHeight)
        }
    }

    @Test
    fun cfmotoCanvasMatchesItsOutputProfile() {
        // 正解成立的前提：请求画布 == 输出尺寸。任何一边被改动，这里先红。
        val profile = InstrumentModel.CFMOTO_SIX.profile
        assertEquals(profile.width(), InstrumentModel.CFMOTO_SIX.canvasWidth)
        assertEquals(profile.height(), InstrumentModel.CFMOTO_SIX.canvasHeight)
        assertTrue(StreamProfile.cfmoto62().transport() == StreamProfile.Transport.CFMOTO_PXC)
    }
}
