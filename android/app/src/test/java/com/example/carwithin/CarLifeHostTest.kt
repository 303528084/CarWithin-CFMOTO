package com.example.carwithin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本机 CarLife 宿主目录测试。
 *
 * 只覆盖「探测顺序 / 包名 / 组件名 / action / 诊断文案」这些纯逻辑；真实能否拉起依赖机上的
 * Car+ / CarWith 版本与 MIUI 权限，必须实机验证。
 */
class CarLifeHostTest {
    private fun host(pkg: String): CarLifeHost = CarLifeHosts.candidates.first { it.pkg == pkg }

    @Test
    fun oppoCarPlusStaysFirstSoTheVerifiedPathDoesNotRegress() {
        // 防回归：OPPO 路径已实机验证，不允许被小米条目插到前面。
        val first = CarLifeHosts.candidates.first()
        assertEquals("com.oplus.ocar", first.pkg)
        assertEquals("com.oplus.ocar.CarlifeActivity", first.activity)
        assertEquals("OPPO Car+", first.label)
        assertNull(first.action)
    }

    @Test
    fun probeOrderCoversOppoXiaomiCarWithAndBaiduFallbacks() {
        assertEquals(
            listOf(
                "com.oplus.ocar",
                "com.miui.carlink",
                "com.baidu.carlife.xiaomi",
                "com.baidu.carlife.oppo",
            ),
            CarLifeHosts.candidates.map { it.pkg },
        )
    }

    @Test
    fun xiaomiCarWithUsesTheRealPackageComponentAndAction() {
        // 2026-12-01 真机核实：小米 CarWith 是 com.miui.carlink，没有 launcher 入口，
        // 只有带 miui.intent.action.UCAR_APP_SETTINGS 的一级设置页能正确打开。
        val carWith = host("com.miui.carlink")
        assertEquals("小米 CarWith", carWith.label)
        assertEquals("com.carwith.launcher.settings.phone.UCarScreenSettingsActivity", carWith.activity)
        assertEquals("miui.intent.action.UCAR_APP_SETTINGS", carWith.action)
    }

    @Test
    fun legacyXiaomiCarWithPackageIsGone() {
        // com.xiaomi.carwith 在真机上不存在，继续保留只会多一次无意义的探测失败。
        assertTrue(CarLifeHosts.candidates.none { it.pkg == "com.xiaomi.carwith" })
    }

    @Test
    fun carWithSettingsPageIsProbedBeforeTheBaiduWelcomeScreenHost() {
        // 百度 CarlifeActivity 只能拿到欢迎页（虚拟屏/投屏 Surface 不创建），
        // 必须排在 CarWith 设置页之后只在兜底位置。
        val carWith = CarLifeHosts.candidates.indexOfFirst { it.pkg == "com.miui.carlink" }
        val baiduXiaomi = CarLifeHosts.candidates.indexOfFirst { it.pkg == "com.baidu.carlife.xiaomi" }
        assertTrue(carWith >= 0 && baiduXiaomi >= 0)
        assertTrue("CarWith 设置页必须排在百度欢迎页之前", carWith < baiduXiaomi)
    }

    @Test
    fun baiduCarlifeXiaomiEntryUsesTheVerifiedComponentName() {
        // 该包 intent-filter 是 fake.SEND，getLaunchIntentForPackage 必然拿不到，
        // 必须靠 ComponentName 直启；它不需要 action。
        assertEquals("com.baidu.carlife.CarlifeActivity", host("com.baidu.carlife.xiaomi").activity)
        assertNull(host("com.baidu.carlife.xiaomi").action)
    }

    @Test
    fun describeIncludesPackageComponentAndActionForDiagnostics() {
        assertEquals(
            "OPPO Car+（com.oplus.ocar / com.oplus.ocar.CarlifeActivity）",
            CarLifeHosts.describe(host("com.oplus.ocar")),
        )
        assertEquals(
            "小米 CarWith（com.miui.carlink / " +
                "com.carwith.launcher.settings.phone.UCarScreenSettingsActivity / " +
                "action=miui.intent.action.UCAR_APP_SETTINGS）",
            CarLifeHosts.describe(host("com.miui.carlink")),
        )
        assertEquals(
            "小米 CarWith（百度 CarLife）（com.baidu.carlife.xiaomi / com.baidu.carlife.CarlifeActivity）",
            CarLifeHosts.describe(host("com.baidu.carlife.xiaomi")),
        )
    }

    @Test
    fun failureHintSeparatesNothingInstalledFromNotLaunchable() {
        val nothing = CarLifeHosts.failureHint(emptyList())
        assertTrue(nothing.contains("未找到本机 CarLife 宿主"))
        assertTrue(nothing.contains("CarWith"))
        assertTrue(nothing.contains("com.miui.carlink"))
        assertTrue(nothing.contains("com.baidu.carlife.xiaomi"))
        assertFalse(nothing.contains("com.xiaomi.carwith"))

        val installed = CarLifeHosts.candidates.take(2)
        val blocked = CarLifeHosts.failureHint(installed)
        assertTrue(blocked.contains("OPPO Car+"))
        assertTrue(blocked.contains("小米 CarWith"))
        assertTrue(blocked.contains("CarLife 连接 → 无线连接"))
        assertTrue(blocked.contains("后台弹出界面"))
        assertFalse(blocked.contains("未找到本机 CarLife 宿主"))
        assertFalse(blocked.contains("com.xiaomi.carwith"))
    }

    @Test
    fun hostWithoutComponentIsNotMistakenForOneWithComponent() {
        val host = CarLifeHost("com.example.host", null, "示例宿主")
        assertNull(host.activity)
        assertNull(host.action)
        assertEquals("示例宿主（com.example.host）", CarLifeHosts.describe(host))
    }

    @Test
    fun actionDefaultsToNullSoExistingEntriesStayUnchanged() {
        val host = CarLifeHost("com.example.host", "com.example.host.MainActivity", "示例宿主")
        assertNull(host.action)
        assertEquals(
            "示例宿主（com.example.host / com.example.host.MainActivity）",
            CarLifeHosts.describe(host),
        )
    }
}
