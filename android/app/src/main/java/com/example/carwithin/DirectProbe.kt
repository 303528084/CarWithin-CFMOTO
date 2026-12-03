package com.example.carwithin

import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 仪表直连的地址判定与探测（只有 `java.net`，不依赖 Android，可纯 JVM 单测）。
 *
 * 为什么需要直连：春风 6.2 寸的互联是「仪表自己开热点 + 普通 TCP」，不是 Wi-Fi Direct；
 * 而 CarWith 一旦开了热点就占着 AP，P2P 扫描必然返回 reason=2（BUSY）。所以这条路绕开 P2P，
 * 用手工构造的 `P2pController.Route` 让现有的 PXC 会话直接连仪表 IP。
 *
 * 网卡枚举留在调用方（[ProjectionService.connectDirect]），这里只负责纯计算与探测。
 */
object DirectProbe {
    /** 仪表监听的控制口：手机连上去发 `0x70000010`「请求投屏」。 */
    const val PORT: Int = 10930

    /** 扫描并发度：254 个地址 / 32 线程 × 200ms ≈ 2 秒扫完一个 /24。 */
    private const val THREADS: Int = 32

    /** 按 /24 判定同网段（仪表热点基本都是 192.168.x.1 这种默认网段）。 */
    const val PREFIX: Int = 24

    /** 同一时刻只允许一次扫描，避免连点把线程池堆爆。 */
    private val running = AtomicBoolean(false)

    /** 点分文本 → IPv4；非法返回 null（不抛异常，调用方直接拿去提示用户）。 */
    fun parseIpv4(text: String): Inet4Address? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (index in 0..3) {
            val part = parts[index]
            if (part.isEmpty() || part.length > 3) return null
            for (character in part) {
                if (character < '0' || character > '9') return null
            }
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[index] = value
        }
        return makeIpv4(octets)
    }

    /** IPv4 → 点分文本（`hostAddress` 理论上非空，这里兜底成空串）。 */
    fun text(address: Inet4Address): String = address.hostAddress ?: ""

    /** 两个 IPv4 是否在同一网段；[prefix] 缺省 /24。 */
    fun sameSubnet(left: Inet4Address, right: Inet4Address, prefix: Int = PREFIX): Boolean {
        if (prefix !in 0..32) return false
        val mask = if (prefix == 0) 0 else -1 shl (32 - prefix)
        return (toInt(left) and mask) == (toInt(right) and mask)
    }

    /**
     * 在候选本机地址里挑出与 [remote] 同网段的那个。
     *
     * 候选顺序由调用方决定（Wi-Fi 类接口在前），这里只取第一个同网段的，
     * 这样「同一网段有多个地址」时行为可预测。
     */
    fun pickLocal(remote: Inet4Address, candidates: List<Inet4Address>): Inet4Address? =
        candidates.firstOrNull { sameSubnet(it, remote) }

    /**
     * [local] 所在 /24 的 254 个主机地址（跳过网络地址 .0 与广播地址 .255）。
     *
     * 返回文本形式：`InetSocketAddress` 需要主机名，先用文本可以顺带打日志。
     */
    fun subnet24Hosts(local: Inet4Address): List<String> {
        val octets = toOctets(local)
        val base = (octets[0] shl 24) or (octets[1] shl 16) or (octets[2] shl 8)
        return (1..254).map { host ->
            text(makeIpv4(intArrayOf(
                (base ushr 24) and 0xFF,
                (base ushr 16) and 0xFF,
                (base ushr 8) and 0xFF,
                host,
            )))
        }
    }

    /**
     * `WifiManager.DhcpInfo` 的地址字段是小端 int，转成点分文本；0 表示取不到。
     *
     * 例：192.168.43.1 存成 `0x0143A8C0`，不按小端读会得到 1.67.168.192 这种废地址。
     */
    fun dhcpText(value: Int): String {
        if (value == 0) return ""
        return (value and 0xFF).toString() + "." +
            ((value ushr 8) and 0xFF) + "." +
            ((value ushr 16) and 0xFF) + "." +
            ((value ushr 24) and 0xFF)
    }

    /**
     * 在 [local] 所在 /24 上并发探测 [PORT]，第一个连通的通过 [onFound] 回调。
     *
     * 回调都在探测线程上触发（**不是主线程**），调用方自己切线程。
     * [onFound] 最多一次；[onDone] 恰好一次，无论找到与否——用它来收尾 UI 的「扫描中」。
     * 已有扫描在跑时直接 [onDone]，不排队。
     */
    fun scan(local: Inet4Address, timeoutMs: Int = 200, onFound: (String) -> Unit, onDone: () -> Unit) {
        val hosts = subnet24Hosts(local)
        if (!running.compareAndSet(false, true)) {
            onDone()
            return
        }
        val found = AtomicBoolean(false)
        // 守护线程 + 单次线程池：扫描结束即回收，不会因为用户反复点而留下常驻线程。
        val pool = Executors.newFixedThreadPool(THREADS) { runnable ->
            Thread(runnable, "DirectProbe").apply { isDaemon = true }
        }
        for (host in hosts) {
            if (found.get()) break
            try {
                pool.execute {
                    if (found.get()) return@execute
                    if (!probe(host, local, timeoutMs)) return@execute
                    if (found.compareAndSet(false, true)) {
                        onFound(host)
                        // 已经找到就不必再打完剩下的地址。
                        pool.shutdownNow()
                    }
                }
            } catch (_: RejectedExecutionException) {
                // 竞态：某一探测线程已抢先找到目标并 shutdownNow，本循环还在派发剩余地址。
                // 必须在此吞掉并停止派发，否则异常会冒泡出 scan() 交给调用方。
                // 真机上仪表常在 .1，首个地址即命中，比 CI 更容易踩到这条路径。
                break
            }
        }
        pool.shutdown()
        Thread({
            try {
                if (!pool.awaitTermination(timeoutMs.toLong() * 4 + 30_000L, TimeUnit.MILLISECONDS)) {
                    pool.shutdownNow()
                }
            } catch (interrupted: InterruptedException) {
                pool.shutdownNow()
                Thread.currentThread().interrupt()
            } finally {
                running.set(false)
                onDone()
            }
        }, "DirectProbe-done").apply { isDaemon = true }.start()
    }

    /** 单个地址探测：从 [local] 绑定源地址，确保流量走对网卡（多网卡手机才会有歧义）。 */
    private fun probe(host: String, local: Inet4Address, timeoutMs: Int): Boolean {
        val socket = Socket()
        return try {
            socket.bind(InetSocketAddress(local, 0))
            socket.connect(InetSocketAddress(host, PORT), timeoutMs)
            true
        } catch (error: Exception) {
            false
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
                // 探测失败时关闭也可能抛，忽略即可——这条路径只想知道「通不通」。
            }
        }
    }

    private fun makeIpv4(octets: IntArray): Inet4Address =
        InetAddress.getByAddress(byteArrayOf(
            octets[0].toByte(), octets[1].toByte(), octets[2].toByte(), octets[3].toByte(),
        )) as Inet4Address

    private fun toOctets(address: Inet4Address): IntArray {
        val bytes = address.address
        return intArrayOf(
            bytes[0].toInt() and 0xFF,
            bytes[1].toInt() and 0xFF,
            bytes[2].toInt() and 0xFF,
            bytes[3].toInt() and 0xFF,
        )
    }

    private fun toInt(address: Inet4Address): Int {
        val octets = toOctets(address)
        return (octets[0] shl 24) or (octets[1] shl 16) or (octets[2] shl 8) or octets[3]
    }
}
