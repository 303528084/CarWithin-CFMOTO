package com.example.carwithin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.ServerSocket

/**
 * 仪表直连的地址判定与探测测试（纯 JVM，无 Android 依赖）。
 *
 * 背景：春风 6.2 寸走「仪表热点 + 普通 TCP」，P2P 在 CarWith 开热点时必然 BUSY，所以现场只剩
 * 「填 IP」和「自动找 IP」两条路。选错本机地址会让 socket 绑到蜂窝网卡上、连不上仪表，
 * 因此这里的判定规则必须钉死。
 */
class DirectProbeTest {
    private fun ip(text: String): Inet4Address = DirectProbe.parseIpv4(text)!!

    @Test
    fun parsesPlainDottedIpv4() {
        assertEquals("192.168.43.1", DirectProbe.text(ip("192.168.43.1")))
        assertEquals("10.0.0.254", DirectProbe.text(ip("10.0.0.254")))
        assertEquals("0.0.0.0", DirectProbe.text(ip("0.0.0.0")))
    }

    @Test
    fun rejectsMalformedAddressesInsteadOfThrowing() {
        listOf("", " ", "192.168.43", "192.168.43.1.7", "192.168.43.256", "192.168.43.-1",
            "192.168.43.a", "192.168..1", "仪表", "192.168.43.1 ").forEachIndexed { index, text ->
            val parsed = DirectProbe.parseIpv4(text)
            // 唯一例外：末尾空格的合法地址允许被 trim 掉后解析成功。
            if (text == "192.168.43.1 ") {
                assertEquals("192.168.43.1", DirectProbe.text(parsed!!))
            } else {
                assertNull("第 $index 个非法输入不应被解析：<$text>", parsed)
            }
        }
    }

    @Test
    fun sameSubnetComparesByTwentyFourBitPrefix() {
        assertTrue(DirectProbe.sameSubnet(ip("192.168.43.10"), ip("192.168.43.1")))
        assertTrue(DirectProbe.sameSubnet(ip("10.10.10.99"), ip("10.10.10.1")))
        assertTrue(!DirectProbe.sameSubnet(ip("192.168.44.10"), ip("192.168.43.1")))
        assertTrue(!DirectProbe.sameSubnet(ip("10.10.11.99"), ip("10.10.10.1")))
    }

    @Test
    fun sameSubnetHonoursExplicitPrefix() {
        assertTrue(DirectProbe.sameSubnet(ip("192.168.43.10"), ip("192.168.44.1"), 16))
        assertTrue(!DirectProbe.sameSubnet(ip("192.168.43.10"), ip("192.168.44.1"), 24))
        assertTrue(DirectProbe.sameSubnet(ip("10.1.2.3"), ip("192.168.1.1"), 0))
        assertTrue(!DirectProbe.sameSubnet(ip("10.1.2.3"), ip("10.1.2.3"), 33))
    }

    @Test
    fun pickLocalChoosesTheAddressOnTheInstrumentSubnet() {
        val candidates = listOf(ip("10.44.65.180"), ip("192.168.43.10"), ip("10.10.10.99"))
        assertEquals("192.168.43.10", DirectProbe.text(DirectProbe.pickLocal(ip("192.168.43.1"), candidates)!!))
        // 候选顺序即优先级：第一个同网段的就是答案。
        assertEquals(
            "10.10.10.99",
            DirectProbe.text(DirectProbe.pickLocal(ip("10.10.10.1"), listOf(ip("10.10.10.99"), ip("10.10.10.98")))!!),
        )
    }

    @Test
    fun pickLocalReturnsNullWhenNoAddressMatches() {
        val candidates = listOf(ip("10.44.65.180"))
        assertNull(DirectProbe.pickLocal(ip("192.168.43.1"), candidates))
        assertNull(DirectProbe.pickLocal(ip("192.168.43.1"), emptyList()))
    }

    @Test
    fun subnetScanCoversTwoToTwoHundredFiftyFourOnly() {
        val hosts = DirectProbe.subnet24Hosts(ip("192.168.43.10"))
        assertEquals(254, hosts.size)
        assertEquals("192.168.43.1", hosts.first())
        assertEquals("192.168.43.254", hosts.last())
        assertTrue(!hosts.contains("192.168.43.0"))
        assertTrue(!hosts.contains("192.168.43.255"))
    }

    @Test
    fun dhcpIntIsReadLittleEndian() {
        // WifiManager.dhcpInfo 把 192.168.43.1 存成 0x012BA8C0（最低字节是 192）。
        assertEquals("192.168.43.1", DirectProbe.dhcpText(0x012BA8C0))
        assertEquals("10.10.10.1", DirectProbe.dhcpText(0x010A0A0A))
        assertEquals("", DirectProbe.dhcpText(0))
    }

    @Test
    fun scanFindsTheFirstListenerOnTheSubnet() {
        // 本机起一个 10930 监听模拟仪表；起不来（端口被占）就跳过，不让测试环境问题变成红灯。
        val server = try {
            ServerSocket(DirectProbe.PORT, 1, java.net.InetAddress.getByName("127.0.0.1"))
        } catch (blocked: Exception) {
            return
        }
        try {
            val found = StringBuilder()
            val done = java.util.concurrent.CountDownLatch(1)
            DirectProbe.scan(
                ip("127.0.0.1"),
                onFound = { found.append(it) },
                onDone = { done.countDown() },
            )
            assertTrue("扫描应在 20 秒内结束", done.await(20, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals("127.0.0.1", found.toString())
        } finally {
            server.close()
        }
    }

    @Test
    fun scanReportsNothingWhenNoPortAnswers() {
        // 192.0.2.0/24 是 TEST-NET-1（RFC 5737）保留段，本机不可能有地址，也不会有人监听，
        // 因此探测必然全部失败：onDone 必须回调、onFound 必须一次都不触发。
        val done = java.util.concurrent.CountDownLatch(1)
        val hits = java.util.concurrent.atomic.AtomicInteger()
        DirectProbe.scan(ip("192.0.2.7"), onFound = { hits.incrementAndGet() }, onDone = { done.countDown() })
        assertTrue("扫描必须回调 onDone", done.await(30, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(0, hits.get())
    }
}
