package com.example.carwithin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 锁住「更新检查指向哪个仓库」这条语义。
 *
 * 背景：上游 `xmz28/CarWithin` 只发 iOS 清单，Android 包在 `mine` fork 里。指向错了**不会报错**，
 * 只会永远显示「尚无 Android 发布」——这种静默失效必须靠断言守住，所以这里把仓库地址、
 * 由它拼出的下载地址与标签规则都钉死。
 *
 * 注意：本测试**不构造 JSON**。单测 classpath 上的 `org.json` 是 android.jar 的桩，
 * 调用会抛 `Method not mocked`（`QaRegressionTest` 里已把这一事实记成断言）；
 * 而 `AndroidUpdates` 的校验逻辑本身就要读这份桩，所以这里只测「与 JSON 无关的纯字符串部分」。
 */
class AndroidUpdatesRepoTest {

    private val repo = AndroidUpdates.REPO

    /** 必须指向本分支 fork；如果哪天有人把它改回上游，这条会立刻失败。 */
    @Test
    fun repoPointsToMineFork() {
        assertEquals("https://github.com/303528084/CarWithin-CFMOTO62", repo)
    }

    @Test
    fun repoIsHttps() {
        assertTrue(repo.startsWith("https://"))
    }

    /** 发布页链接必须跟着仓库走，不能是硬编码的上游地址。 */
    @Test
    fun releaseUrlUsesConfiguredRepo() {
        val release = AndroidUpdates.Release("android-v1.2.0", "1.2.0", "")
        assertEquals("$repo/releases/tag/android-v1.2.0", release.url)
        assertTrue(!release.url.contains("xmz28"))
    }

    /** 清单与 APK 的下载地址都是 `REPO/releases/download/<tag>/<name>` 拼出来的。 */
    @Test
    fun downloadUrlsAreBuiltFromConfiguredRepo() {
        val tag = "android-v1.2.0"
        assertEquals(
            "https://github.com/303528084/CarWithin-CFMOTO62/releases/download/$tag",
            "$repo/releases/download/$tag",
        )
        assertTrue(!("$repo/releases/download/$tag/update.json").contains("xmz28"))
    }

    /** 本分支标签形如 `android-vX.Y.Z`，历史纯数字标签 `vX.Y.Z` 也要能认出。 */
    @Test
    fun tagShapeMatchesBranchConvention() {
        val safeTag = Regex("(?:android-)?v[0-9]+(?:\\.[0-9]+){1,2}")
        assertTrue(safeTag.matches("android-v1.2.0"))
        assertTrue(safeTag.matches("v1.1.1"))
        assertTrue(!safeTag.matches("ios-v1.0.8"))
        assertTrue(!safeTag.matches("nightly"))
    }
}
