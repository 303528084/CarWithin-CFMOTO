package com.example.carwithin

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 旧单份配置 → 车库第一辆车。迁移错一次，现场就是「升级后要重新填 IP/热点」，
 * 所以用纯函数把映射规则钉死（不依赖 Android）。
 */
class VehicleMigrationTest {

    private fun migrate(
        model: String? = "CFMOTO_SIX",
        fps: Int = 25,
        fill: String? = "STRETCH",
        host: String? = "192.168.4.1",
        name: String? = "CFMOTO-DIRECT",
        mac: String? = "02:00:00:00:00:01",
        audio: Boolean = true,
        speaker: Boolean = false,
    ) = Vehicle.migrate(
        id = "default",
        legacyModel = model,
        legacyFps = fps,
        legacyFill = fill,
        legacyHost = host,
        legacyTargetName = name,
        legacyTargetMac = mac,
        audioEnabled = audio,
        audioSpeaker = speaker,
    )

    @Test
    fun keepsAllLegacyValues() {
        val vehicle = migrate()
        assertEquals("default", vehicle.id)
        assertEquals("CFMOTO_SIX", vehicle.model)
        assertEquals(25, vehicle.fps)
        assertEquals("STRETCH", vehicle.fillMode)
        assertEquals("192.168.4.1", vehicle.host)
        assertEquals("CFMOTO-DIRECT", vehicle.targetName)
        assertEquals("02:00:00:00:00:01", vehicle.targetMac)
        // 迁移只搬运值；SDK 门禁在 ProjectionService.audioEnabled()。
        assertEquals(true, vehicle.audioEnabled)
        assertEquals(false, vehicle.audioSpeaker)
    }

    @Test
    fun fallsBackWhenFpsUnsupported() {
        assertEquals(20, migrate(fps = 24).fps)
        assertEquals(20, migrate(fps = 0).fps)
        assertEquals(30, migrate(fps = 30).fps)
    }

    @Test
    fun fallsBackWhenFillModeUnknown() {
        assertEquals("FIT", migrate(fill = null).fillMode)
        assertEquals("FIT", migrate(fill = "CROP").fillMode)
    }

    @Test
    fun emptyLegacyGivesUsableDefaults() {
        val vehicle = migrate(model = null, host = null, name = null, mac = null)
        assertEquals("", vehicle.model)
        assertEquals("", vehicle.host)
        assertEquals("", vehicle.targetName)
        assertEquals("", vehicle.targetMac)
        // 没名字、没地址也不能显示空白
        assertEquals("我的车", vehicle.displayName)
    }

    @Test
    fun displayNameFallsBackToHost() {
        val vehicle = migrate(host = "192.168.4.1")
        assertEquals("192.168.4.1", vehicle.displayName)
    }

    @Test
    fun summaryShowsHostAndHotspot() {
        val vehicle = migrate(host = "192.168.4.1").copy(ssid = "CFMOTO-AB12")
        assertEquals("192.168.4.1 · CFMOTO-AB12 · CFMOTO_SIX", vehicle.summary)
        assertEquals("自动发现 · CFMOTO_SIX", migrate(host = null).summary)
    }
}
