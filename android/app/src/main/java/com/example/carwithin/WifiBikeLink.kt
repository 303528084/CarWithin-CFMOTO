// Portions derived from MoreLife (c) 2026, MIT. See docs/android-morelife-port.md.
package com.example.carwithin

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import java.net.Inet4Address

/**
 * 连接仪表热点（春风 6.2 寸走「仪表开热点 + 普通 TCP」；CarWith 开热点时 P2P 必 BUSY）。
 *
 * 用 `WifiNetworkSpecifier` 而不是让用户去系统设置里手动连：配网信息存一次，
 * 以后每次投屏自动重连，断线按 1s→2s→4s→8s→15s 退避重试。
 *
 * 两个刻意的设计：
 * 1. 如果手机已经连着这个热点（用户手动连的），直接复用，不再弹系统配网框；
 * 2. 热点不在扫描列表里时不去 requestNetwork——那会让系统弹一个永远转圈的
 *    “正在搜索设备”，而是静默等待热点出现。
 *
 * 注意：`WifiNetworkSpecifier` 是 API 29+。低版本只能提示手动连接，不能假装能自动入网。
 */
class WifiBikeLink(
    private val context: Context,
    private val log: (String) -> Unit,
    /** 是否需要把进程绑定到该 Network（仪表 socket 自己按 Network 绑定时不用）。 */
    private val bindProcess: Boolean = true,
) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val wifiManager = context.getSystemService(WifiManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var attempt = 0
    private var warnedSsidUnreadable = false

    /** release() 之后重试线程必须立刻失效，否则会把进程网络重新绑回热点。 */
    @Volatile
    private var released = false

    /**
     * 扫描列表为空时是否还允许盲发一次 requestNetwork。
     * 首次允许（热点可能刚开、扫描结果还是旧的），失败一次后就只等扫描到再说，
     * 免得系统“正在搜索设备”对话框反复弹。
     */
    private var allowBlindRequest = true

    companion object {
        /** 自动重试上限：约 1+2+4+8 + 15×11 ≈ 3 分钟，之后交给用户手动处理。 */
        private const val MAX_ATTEMPTS = 15

        /**
         * Wi-Fi 参数校验：不合规直接拒绝，绝不把非法值喂给系统 API。
         * `WifiNetworkSpecifier` 的 `setWpa2Passphrase` 对非法口令会抛 IllegalArgumentException，
         * 而调用点常在主线程，抛出去就是崩溃。返回 null 表示通过。
         */
        internal fun validate(ssid: String, password: String): String? {
            if (ssid.isBlank()) return null
            val ssidBytes = runCatching { ssid.toByteArray(Charsets.UTF_8).size }.getOrDefault(0)
            if (ssidBytes > 32) return "热点名超过 32 字节，这个码可能不是 Wi-Fi 码"
            if (password.isNotBlank()) {
                val bytes = runCatching { password.toByteArray(Charsets.UTF_8) }.getOrDefault(ByteArray(0))
                if (bytes.size !in 8..63) return "热点密码长度不是 8–63 字节，无法自动加入"
                if (bytes.any { it < 0x20 || it > 0x7e }) return "热点密码含不可打印字符，无法自动加入"
            }
            return null
        }
    }

    @Volatile
    var network: Network? = null
        private set

    @Volatile
    var ssid: String = ""
        private set

    fun connect(targetSsid: String, password: String) {
        if (released) return
        // 先校验参数再进系统 API：setWpa2Passphrase 对非法口令会直接抛 IllegalArgumentException，
        // 而这条路径是在主线程调用的，抛出去就是崩溃。
        val problem = validate(targetSsid, password)
        if (problem != null) {
            log("[WIFI] " + problem)
            return
        }
        release()
        released = false
        ssid = targetSsid
        if (targetSsid.isBlank()) {
            log("[WIFI] 未配置车辆热点，使用手机当前网络")
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            log("[WIFI] 系统低于 Android 10，不能自动加入热点 $targetSsid，请手动连接")
            return
        }

        adoptExistingConnection(targetSsid)?.let { existing ->
            network = existing
            if (bindProcess) {
                runCatching { manager?.bindProcessToNetwork(existing) }
            }
            log("[WIFI] 复用系统已连接的热点 $targetSsid")
            return
        }

        if (!isSsidVisible(targetSsid)) {
            log("[WIFI] 扫描列表里暂时没有 $targetSsid，等待热点开启（不弹系统配网框）")
            scheduleRetry(targetSsid, password)
            return
        }

        val specifier = runCatching {
            WifiNetworkSpecifier.Builder().apply {
                setSsid(targetSsid)
                if (password.isNotBlank()) setWpa2Passphrase(password)
            }.build()
        }.getOrElse { error ->
            log("[WIFI] 热点参数不被系统接受：" + (error.message ?: error.javaClass.simpleName))
            return
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()
        val networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                this@WifiBikeLink.network = network
                attempt = 0
                allowBlindRequest = true
                if (bindProcess) {
                    runCatching { manager?.bindProcessToNetwork(network) }
                }
                log("[WIFI] 已连接 $targetSsid")
            }

            override fun onUnavailable() {
                allowBlindRequest = false
                log("[WIFI] 热点不可达，稍后重试")
                scheduleRetry(targetSsid, password)
            }

            override fun onLost(network: Network) {
                if (this@WifiBikeLink.network == network) {
                    this@WifiBikeLink.network = null
                    log("[WIFI] 热点断开")
                    scheduleRetry(targetSsid, password)
                }
            }
        }
        callback = networkCallback
        log("[WIFI] 请求连接 $targetSsid")
        try {
            manager?.requestNetwork(request, networkCallback, 30_000)
        } catch (error: Exception) {
            log("[WIFI] 请求失败 ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    /** 手机当前已经连着目标热点时，直接拿来用。 */
    private fun adoptExistingConnection(targetSsid: String): Network? {
        val info = runCatching { wifiManager?.connectionInfo }.getOrNull() ?: return null
        val raw = info.ssid?.trim('"')
        if (raw.isNullOrBlank() || raw == "<unknown ssid>" || raw == WifiManager.UNKNOWN_SSID) {
            // Android 13+ 没给位置权限时读不到名称，只能走 requestNetwork（会弹系统配网框）
            if (!warnedSsidUnreadable) {
                warnedSsidUnreadable = true
                log("[WIFI] 读不到当前 Wi-Fi 名称（缺位置权限），改为直接请求连接")
            }
            return null
        }
        if (raw != targetSsid) return null
        val active = manager?.activeNetwork ?: return null
        val capabilities = manager?.getNetworkCapabilities(active) ?: return null
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
        val address = manager?.getLinkProperties(active)?.linkAddresses
            ?.map(LinkAddress::getAddress)
            ?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { !it.isLoopbackAddress }
            ?: return null
        return if (!address.isAnyLocalAddress) active else null
    }

    private fun isSsidVisible(targetSsid: String): Boolean {
        runCatching { wifiManager?.startScan() }
        val results = runCatching { wifiManager?.scanResults }.getOrNull()
        if (results.isNullOrEmpty()) return allowBlindRequest
        return results.any { it.SSID == targetSsid }
    }

    private fun scheduleRetry(targetSsid: String, password: String) {
        attempt++
        val delay = when {
            attempt <= 1 -> 1_000L
            attempt == 2 -> 2_000L
            attempt == 3 -> 4_000L
            attempt == 4 -> 8_000L
            else -> 15_000L
        }
        Thread({
            try {
                Thread.sleep(delay)
            } catch (interrupted: InterruptedException) {
                return@Thread
            }
            if (released || ssid != targetSsid || network != null) return@Thread
            if (!isSsidVisible(targetSsid)) {
                // 热点还没出现：继续静默等，别把系统配网对话框一次次弹到用户脸上。
                // 有上限，避免离开热点场景后仍无限期重试。
                if (attempt >= MAX_ATTEMPTS) {
                    log("[WIFI] 多次未发现 $targetSsid，停止自动重试")
                    return@Thread
                }
                log("[WIFI] 仍未发现 $targetSsid，${delay / 1000}s 后再试")
                scheduleRetry(targetSsid, password)
                return@Thread
            }
            connect(targetSsid, password)
        }, "carwithin-wifi-retry").start()
    }

    fun release() {
        released = true
        ssid = ""
        val pending = callback
        callback = null
        if (pending != null) runCatching { manager?.unregisterNetworkCallback(pending) }
        if (bindProcess && network != null) {
            // 只在确实由我们绑定时恢复默认网络；恢复两次也只是幂等。
            runCatching { manager?.bindProcessToNetwork(null) }
        }
        network = null
    }

    /** Wi-Fi 参数校验调用点是 companion 的 validate（供 UI 预检复用）。 */
}
