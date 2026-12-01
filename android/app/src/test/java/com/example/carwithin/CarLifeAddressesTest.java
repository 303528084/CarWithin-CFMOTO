package com.example.carwithin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.example.carwithin.vendor.carlife.CarLifeAddresses;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/**
 * CarLife 接收地址候选规则测试。
 *
 * 背景：小米 CarWith 走 Wi-Fi / WLAN 直连时只把 7 个端口绑在 wlan/p2p 网卡的私网 IPv4 上，
 * 写死 127.0.0.1 会一直连不上。这里锁定「哪些地址可以探、探的顺序、探几个」这三条规则。
 */
public class CarLifeAddressesTest {

    @Test
    public void privateAndLinkLocalRangesAreUsable() {
        assertTrue(CarLifeAddresses.usableIpv4("10.0.0.5"));
        assertTrue(CarLifeAddresses.usableIpv4("172.16.3.4"));
        assertTrue(CarLifeAddresses.usableIpv4("172.31.255.254"));
        assertTrue(CarLifeAddresses.usableIpv4("192.168.43.1"));
        assertTrue(CarLifeAddresses.usableIpv4("169.254.1.1"));
        assertTrue(CarLifeAddresses.usableIpv4("100.64.0.1"));
        assertTrue(CarLifeAddresses.usableIpv4("100.127.255.1"));
    }

    @Test
    public void publicAndOutOfRangeAddressesAreRejected() {
        assertFalse(CarLifeAddresses.usableIpv4("172.32.1.1"));
        assertFalse(CarLifeAddresses.usableIpv4("172.15.0.1"));
        assertFalse(CarLifeAddresses.usableIpv4("100.128.0.1"));
        assertFalse(CarLifeAddresses.usableIpv4("100.63.0.1"));
        assertFalse(CarLifeAddresses.usableIpv4("8.8.8.8"));
        assertFalse(CarLifeAddresses.usableIpv4("0.0.0.0"));
        assertFalse(CarLifeAddresses.usableIpv4("192.169.1.1"));
        assertFalse(CarLifeAddresses.usableIpv4("169.253.1.1"));
    }

    @Test
    public void loopbackIsAlwaysUsable() {
        assertTrue(CarLifeAddresses.usableIpv4("127.0.0.1"));
        assertTrue(CarLifeAddresses.usableIpv4(" 127.0.0.1 "));
    }

    @Test
    public void malformedAddressesAreRejected() {
        assertFalse(CarLifeAddresses.usableIpv4(null));
        assertFalse(CarLifeAddresses.usableIpv4(""));
        assertFalse(CarLifeAddresses.usableIpv4("not-an-ip"));
        assertFalse(CarLifeAddresses.usableIpv4("192.168.1"));
        assertFalse(CarLifeAddresses.usableIpv4("192.168.1.256"));
        assertFalse(CarLifeAddresses.usableIpv4("192.168.1.-1"));
        assertFalse(CarLifeAddresses.usableIpv4("a.b.c.d"));
    }

    @Test
    public void surroundingWhitespaceIsTolerated() {
        // 网卡枚举出来的 hostAddress 一般没有空格，但配置/日志粘贴过来的值可能带，
        // 这里显式固定「先 trim 再判定」，避免候选表出现 " 10.0.0.5" 这种连不上的条目。
        assertTrue(CarLifeAddresses.usableIpv4("10.0.0.5 "));
        assertEquals(Arrays.asList("127.0.0.1", "10.0.0.5"),
            CarLifeAddresses.candidates(Arrays.asList(" 10.0.0.5")));
    }

    @Test
    public void wifiAndP2pInterfaceNamesAreEnumerated() {
        assertTrue(CarLifeAddresses.isWifiInterface("wlan0"));
        assertTrue(CarLifeAddresses.isWifiInterface("WLAN1"));
        assertTrue(CarLifeAddresses.isWifiInterface("p2p0"));
        assertTrue(CarLifeAddresses.isWifiInterface("p2p-wlan0-0"));
        assertTrue(CarLifeAddresses.isWifiInterface("swlan0"));
        assertTrue(CarLifeAddresses.isWifiInterface("ap0"));
        assertTrue(CarLifeAddresses.isWifiInterface("ap12"));
        assertTrue(CarLifeAddresses.isWifiInterface("wifi0"));
    }

    @Test
    public void cellularEthernetAndVirtualInterfacesAreRejected() {
        assertFalse(CarLifeAddresses.isWifiInterface("rmnet_data0"));
        assertFalse(CarLifeAddresses.isWifiInterface("eth0"));
        assertFalse(CarLifeAddresses.isWifiInterface("dummy0"));
        assertFalse(CarLifeAddresses.isWifiInterface("tun0"));
        assertFalse(CarLifeAddresses.isWifiInterface("ap"));
        assertFalse(CarLifeAddresses.isWifiInterface("apx0"));
        assertFalse(CarLifeAddresses.isWifiInterface(null));
    }

    @Test
    public void candidatesStartWithLoopbackAndKeepInputOrder() {
        List<String> candidates = CarLifeAddresses.candidates(
            Arrays.asList("192.168.43.1", "10.42.0.1"));
        assertEquals(Arrays.asList("127.0.0.1", "192.168.43.1", "10.42.0.1"), candidates);
    }

    @Test
    public void candidatesWithEmptyOrMissingInputFallBackToLoopback() {
        assertEquals(Collections.singletonList("127.0.0.1"), CarLifeAddresses.candidates(null));
        assertEquals(Collections.singletonList("127.0.0.1"),
            CarLifeAddresses.candidates(new ArrayList<String>()));
        assertEquals(Collections.singletonList("127.0.0.1"),
            CarLifeAddresses.candidates(Arrays.asList(null, "", "8.8.8.8", "not-an-ip")));
    }

    @Test
    public void candidatesDeduplicateIncludingLoopback() {
        List<String> candidates = CarLifeAddresses.candidates(
            Arrays.asList("192.168.43.1", "192.168.43.1", "127.0.0.1", "192.168.43.1"));
        assertEquals(Arrays.asList("127.0.0.1", "192.168.43.1"), candidates);
    }

    @Test
    public void candidatesCapAtFourAddresses() {
        List<String> candidates = CarLifeAddresses.candidates(Arrays.asList(
            "192.168.1.2", "192.168.1.3", "10.0.0.5", "172.16.0.2", "169.254.4.5"));
        assertEquals(CarLifeAddresses.MAX_ADDRESSES, candidates.size());
        assertEquals(
            Arrays.asList("127.0.0.1", "192.168.1.2", "192.168.1.3", "10.0.0.5"), candidates);
    }

    @Test
    public void candidatesNeverContainPublicAddresses() {
        List<String> candidates = CarLifeAddresses.candidates(
            Arrays.asList("8.8.8.8", "1.1.1.1", "192.168.31.24"));
        assertEquals(Arrays.asList("127.0.0.1", "192.168.31.24"), candidates);
    }
}
