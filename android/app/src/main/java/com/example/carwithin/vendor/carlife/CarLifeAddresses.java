// Derived from QITOU (c) 2026, AGPL-3.0-or-later. Re-implemented for CarWithin. See bundled notices.
package com.example.carwithin.vendor.carlife;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * CarLife 接收端地址候选规则（纯函数，不依赖 Android 类，便于单测）。
 *
 * <p>背景：本机 CarLife 宿主（Car+ / CarWith）不一定把 7 个端口绑在回环上——小米 CarWith 走
 * Wi-Fi 或 WLAN 直连时，端口只监听在 wlan/p2p 类网卡的私网 IPv4 上。所以要以「车机」身份连接时，
 * 必须按候选列表逐个探测，而不是写死 {@code 127.0.0.1}。
 *
 * <p>安全边界：只探测**本机自己拥有的地址**，不做任何网段扫描、不解析主机名。
 * 因此候选一律是数字点分 IPv4，且仅限私网 / 链路本地 / 运营商级 NAT 段与回环。
 *
 * <p>网卡枚举（{@code NetworkInterface}）留在调用方 {@link CarLifeLink}，本类只做判定与排序，
 * 这样单测不需要任何 Android 环境。
 */
public final class CarLifeAddresses {

    /** 回环地址：永远排第一，也是所有平台都成立的兜底。 */
    public static final String LOOPBACK = "127.0.0.1";

    /** 候选上限：地址越多探测越慢，4 个足够覆盖回环 + wlan + p2p + 热点。 */
    public static final int MAX_ADDRESSES = 4;

    /** ap 类热点接口名形如 ap0 / ap1。 */
    private static final String AP_PATTERN = "ap\\d+";

    private CarLifeAddresses() {}

    /**
     * 生成候选地址列表：回环第一，其后是网卡 IPv4，去重后最多 {@link #MAX_ADDRESSES} 个。
     *
     * @param interfaceAddresses 网卡枚举出来的地址（顺序即优先级，可含 null / 非法项 / 重复项）
     * @return 非空列表，第一项固定为 {@link #LOOPBACK}
     */
    public static List<String> candidates(List<String> interfaceAddresses) {
        Set<String> ordered = new LinkedHashSet<>();
        ordered.add(LOOPBACK);
        if (interfaceAddresses != null) {
            for (String raw : interfaceAddresses) {
                if (raw == null) {
                    continue;
                }
                String address = raw.trim();
                if (!usableIpv4(address)) {
                    continue;
                }
                ordered.add(address);
            }
        }
        List<String> result = new ArrayList<>(MAX_ADDRESSES);
        for (String address : ordered) {
            if (result.size() >= MAX_ADDRESSES) {
                break;
            }
            result.add(address);
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * 该网卡是否可能承载 CarLife 宿主端口（Wi-Fi / WLAN 直连 / 热点）。
     *
     * <p>宽松大小写匹配：{@code wlan*}、{@code p2p*}、{@code swlan*}、{@code ap<数字>}、{@code wifi*}。
     * 蜂窝（rmnet/data）、以太网、tun、dummy 一律排除。
     */
    public static boolean isWifiInterface(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.startsWith("wlan")
                || lower.startsWith("p2p")
                || lower.startsWith("swlan")
                || lower.startsWith("wifi")
                || lower.matches(AP_PATTERN);
    }

    /**
     * 是否是「本机可用」的 IPv4：回环直接放行，其余只接受私网 / 链路本地 / CGNAT 段。
     *
     * <p>放行：{@code 127.0.0.1}、{@code 10.*}、{@code 172.16-31.*}、{@code 192.168.*}、
     * {@code 169.254.*}、{@code 100.64-127.*}；其它（公网、0.0.0.0、格式非法）一律拒绝。
     */
    public static boolean usableIpv4(String address) {
        if (address == null) {
            return false;
        }
        String text = address.trim();
        if (LOOPBACK.equals(text)) {
            return true;
        }
        String[] parts = text.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        int[] numbers = new int[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            for (int c = 0; c < part.length(); c++) {
                char ch = part.charAt(c);
                if (ch < '0' || ch > '9') {
                    return false;
                }
            }
            int value = Integer.parseInt(part);
            if (value < 0 || value > 255) {
                return false;
            }
            numbers[i] = value;
        }
        if (numbers[0] == 10) {
            return true;
        }
        if (numbers[0] == 172 && numbers[1] >= 16 && numbers[1] <= 31) {
            return true;
        }
        if (numbers[0] == 192 && numbers[1] == 168) {
            return true;
        }
        if (numbers[0] == 169 && numbers[1] == 254) {
            return true;
        }
        return numbers[0] == 100 && numbers[1] >= 64 && numbers[1] <= 127;
    }
}
