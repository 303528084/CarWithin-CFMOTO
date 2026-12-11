package com.example.carwithin

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal object AndroidUpdates {
    /**
     * 本分支发布仓库（`mine` 远端）。上游 `xmz28/CarWithin` 只发 iOS 清单，Android 包在这里，
     * 所以更新检查必须指自己，否则永远查不到可装的 Android 版本。
     *
     * 注意：「检查更新」会**真的**去这个仓库找 Release，并按清单安装对应的 APK。
     * 仓库里没有带清单的 `android-vX.Y.Z` 发布时，界面只会显示「尚无 Android 发布」，不会误装。
     */
    const val REPO = "https://github.com/303528084/CarWithin-CFMOTO62"
    private const val API = "https://api.github.com/repos/303528084/CarWithin-CFMOTO62/releases"

    /** 清单名：优先新名，兼容上游/旧包的两种命名。 */
    private val MANIFESTS = listOf("update.json", "android-update.json")
    private const val DAY = 24 * 60 * 60 * 1000L
    private const val RETRY = 15 * 60 * 1000L

    /** 本分支标签形如 `android-v1.1.1`；同时兼容纯数字标签 `v1.1.1`。 */
    private val safeTag = Regex("(?:android-)?v[0-9]+(?:\\.[0-9]+){1,2}")
    private val safeApk = Regex("[a-zA-Z0-9._-]+\\.apk")
    private val digest = Regex("[a-fA-F0-9]{64}")

    data class Release(val tag: String, val name: String, val notes: String) {
        val url get() = "$REPO/releases/tag/$tag"
    }

    data class Update(
        val release: Release,
        val version: String,
        val build: Int,
        val minSdk: Int,
        val notes: String,
        val download: String,
        /** 安装包 sha256；清单没给时为 null，此时只能打开发布页手装。 */
        val sha256: String?,
    )

    private data class Candidate(val release: Release, val assets: JSONArray)

    fun isDue(context: Context): Boolean {
        val next = context.getSharedPreferences("android_updates", Context.MODE_PRIVATE).getLong("next_check", 0)
        val now = System.currentTimeMillis()
        return next <= now || next - now > DAY
    }

    fun markChecked(context: Context, success: Boolean) {
        context.getSharedPreferences("android_updates", Context.MODE_PRIVATE).edit()
            .putLong("next_check", System.currentTimeMillis() + if (success) DAY else RETRY)
            .apply()
    }

    /** 历史：列所有 Android 标签（含没有清单的旧发布），不因缺清单而从历史里消失。 */
    suspend fun history(): List<Release> = withContext(Dispatchers.IO) {
        releases().map { it.first }
    }

    /**
     * 检查更新：遍历发布列表，取**第一个能解析出清单**的 Android 发布。
     * 不能用 `/releases/latest`：同一仓库还有 iOS 发布，`latest` 按发布时间取，
     * 最新一条是 iOS 时就会误判「没有 Android 版本」。
     */
    suspend fun inspect(): Update? = withContext(Dispatchers.IO) {
        for ((release, assets) in releases()) {
            val candidate = candidate(release, assets) ?: continue
            runCatching { metadata(candidate) }.getOrNull()?.let { return@withContext it }
        }
        null
    }

    /** 所有 Android 标签的发布（按发布时间倒序），history 与 inspect 共用。 */
    private fun releases(): List<Pair<Release, JSONArray>> {
        val result = mutableListOf<Pair<Release, JSONArray>>()
        for (page in 1..5) {
            val values = JSONArray(read("$API?per_page=30&page=$page", 4 * 1024 * 1024))
            for (index in 0 until values.length()) {
                val entry = values.getJSONObject(index)
                val tag = entry.optString("tag_name")
                if (entry.optBoolean("draft") || entry.optBoolean("prerelease")) continue
                if (!safeTag.matches(tag)) continue
                val assets = entry.optJSONArray("assets") ?: continue
                result.add(Release(tag, entry.optString("name", tag), entry.optString("body")) to assets)
            }
            if (values.length() < 30) break
        }
        // GitHub 的 releases 列表默认按发布时间倒序，直接沿用，避免按字符串排序把
        // v1.10 排到 v1.9 前面。
        return result
    }

    private fun candidate(release: Release, assets: JSONArray): Candidate? {
        MANIFESTS.firstNotNullOfOrNull { assets.asset(it) } ?: return null
        return Candidate(release, assets)
    }

    private fun metadata(candidate: Candidate): Update {
        val tag = candidate.release.tag
        val manifestName = MANIFESTS.first { candidate.assets.asset(it) != null }
        val manifest = checkNotNull(candidate.assets.asset(manifestName))
        val manifestUrl = "$REPO/releases/download/$tag/$manifestName"
        check(manifest.getString("browser_download_url") == manifestUrl && manifest.getLong("size") in 1..131_072) {
            "Android 更新清单地址或大小无效"
        }
        val json = JSONObject(read(manifestUrl, 131_072))
        val version = json.getString("versionName")
        val build = json.getInt("versionCode")
        val minSdk = json.optInt("minSdk", 26)
        val apk = json.getString("apkName")
        // sha256 可选：有则本地强校验后走应用内安装；没有就退化成「打开发布页」，不判为无更新。
        val sha256 = json.optString("sha256").takeIf { digest.matches(it) }
        check(tag.endsWith("v$version") &&
            build > 0 && minSdk >= 26 && safeApk.matches(apk)
        ) { "Android 更新清单内容无效" }
        val download = "$REPO/releases/download/$tag/$apk"
        val asset = checkNotNull(candidate.assets.asset(apk)) { "发布中缺少 APK 附件" }
        val assetDigest = asset.optString("digest")
        val size = asset.getLong("size")
        check(asset.getString("browser_download_url") == download && size > 0 &&
            (!json.has("size") || json.getLong("size") == size) &&
            (sha256 == null || assetDigest.isBlank() || assetDigest == "null" ||
                assetDigest.equals("sha256:$sha256", true))
        ) { "APK 附件与更新清单不一致" }
        return Update(candidate.release, version, build, minSdk, json.optString("notes"), download, sha256)
    }

    private fun JSONArray.asset(name: String): JSONObject? =
        (0 until length()).map { getJSONObject(it) }.singleOrNull { it.optString("name") == name }

    private fun read(address: String, limit: Int): String {
        val connection = URL(address).openConnection() as HttpsURLConnection
        connection.connectTimeout = 7000
        connection.readTimeout = 7000
        connection.setRequestProperty("User-Agent", "CarWithin-Android/" + BuildConfig.VERSION_NAME)
        try {
            check(connection.responseCode == 200) { "GitHub 返回 HTTP " + connection.responseCode }
            val bytes = connection.inputStream.use { stream ->
                val result = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    check(result.size() + read <= limit) { "GitHub 响应超出大小限制" }
                    result.write(buffer, 0, read)
                }
                result.toByteArray()
            }
            return bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
}
