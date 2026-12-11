package com.example.carwithin

import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 热点模式下的连车编排：加入仪表热点 → 直连仪表 IP（或扫 10930 自动找）。
 *
 * 从 [ProjectionService] 抽出来，一是让服务不再继续膨胀（1300 行棘轮），
 * 二是这段流程有独立的等待/扫描/回调三段逻辑，和协议栈无关。
 *
 * 两条纪律：
 *  1. **单飞**：同一时刻只允许一次入网尝试，连点扫码/手点连接不会并发两条链路；
 *  2. **失效即弃**：服务销毁后所有回调直接丢弃，避免迟到的失败回调驱动
 *     `prepareInstrumentFallback` 去连一辆已经不需要连的车（甚至 `sender.execute` 已 shutdown）。
 *
 * 回调一律投递到主线程，失败信息是**给用户看的一句话**。
 */
internal class HotspotConnector(private val service: ProjectionService) {

    private companion object {
        /** 等系统完成配网的上限：WifiNetworkSpecifier 本身 30s 超时，这里留点余量。 */
        const val JOIN_TIMEOUT_MS = 20_000L
    }

    private val inFlight = AtomicBoolean(false)

    fun connect(target: Vehicle, onResult: (String?) -> Unit) {
        if (service.isDestroyed()) {
            onResult("服务已停止，请回到 App 重试")
            return
        }
        if (target.ssid.isBlank()) {
            val host = target.host.takeIf { it.isNotBlank() }
            if (host == null) {
                onResult("这辆车还没记录热点：先扫仪表上的二维码")
                return
            }
            onResult(if (service.connectDirect(host)) null else "直连仪表失败")
            return
        }
        // 先校验再入网：非法参数直接给原因，不要空等 20s 后报一句误导的"密码正确吗"。
        WifiBikeLink.validate(target.ssid, target.password)?.let { problem ->
            onResult(problem)
            return
        }
        if (!inFlight.compareAndSet(false, true)) {
            onResult("正在连接，请稍候")
            return
        }
        val link = WifiBikeLink(service, { service.record(it) }, bindProcess = target.bindToBike)
        service.holdWifiLink(link)
        link.connect(target.ssid, target.password)
        Thread({
            try {
                if (!awaitAndConnect(target, link, onResult)) return@Thread
            } finally {
                inFlight.set(false)
            }
        }, "carwithin-hotspot").start()
    }

    private fun awaitAndConnect(target: Vehicle, link: WifiBikeLink, onResult: (String?) -> Unit): Boolean {
        val network = awaitNetwork(link)
        if (network == null) {
            deliver(onResult) { "没连上仪表热点 " + target.ssid + "：确认仪表已停在投屏页、密码正确" }
            return true
        }
        val host = target.host.takeIf { it.isNotBlank() }
        if (host != null) {
            deliver(onResult) { if (service.connectDirect(host, network)) null else "直连仪表失败" }
            return true
        }
        scanForInstrument(network, link, onResult)
        return true
    }

    private fun awaitNetwork(link: WifiBikeLink): Network? {
        val deadline = SystemClock.elapsedRealtime() + JOIN_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (service.isDestroyed()) return null
            link.network?.let { return it }
            try {
                Thread.sleep(200)
            } catch (interrupted: InterruptedException) {
                return null
            }
        }
        return null
    }

    /** 二维码没带 IP：在本机热点网段里探 10930。 */
    private fun scanForInstrument(network: Network, link: WifiBikeLink, onResult: (String?) -> Unit) {
        val local = runCatching {
            service.getSystemService(ConnectivityManager::class.java)
                ?.getLinkProperties(network)?.linkAddresses
                ?.mapNotNull { (it.address as? Inet4Address)?.let(DirectProbe::text) }
                ?.firstOrNull { DirectProbe.parseIpv4(it) != null }
        }.getOrNull()
        val localIp = local?.let(DirectProbe::parseIpv4)
        if (localIp == null) {
            deliver(onResult) { "连上热点但拿不到本机 IP" }
            return
        }
        service.record("自动查找仪表：" + DirectProbe.text(localIp) + "/24 的 " + DirectProbe.PORT)
        val answered = AtomicBoolean(false)
        DirectProbe.scan(
            localIp,
            onFound = { found ->
                if (answered.compareAndSet(false, true)) {
                    deliver(onResult) { if (service.connectDirect(found, link.network)) null else "直连仪表失败" }
                }
            },
            onDone = {
                if (answered.compareAndSet(false, true)) {
                    deliver(onResult) { "本网段没有仪表应答（" + DirectProbe.PORT + "）" }
                }
            },
        )
    }

    /** 统一走主线程，并在服务已销毁时丢弃。 */
    private fun deliver(onResult: (String?) -> Unit, message: () -> String?) {
        service.postToMain { if (!service.isDestroyed()) onResult(message()) }
    }
}
