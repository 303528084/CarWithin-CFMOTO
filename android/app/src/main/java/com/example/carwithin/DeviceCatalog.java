package com.example.carwithin;

/** Name families suggest a protocol; the P2P controller still verifies the full selected identity. */
public final class DeviceCatalog {
    private DeviceCatalog() {}
    public static boolean ninebotCandidate(String name) {
        return name!=null && name.matches("DIRECT-9c4h[A-Za-z0-9]{4,16}");
    }
    public static boolean zeehoCandidate(String name) {
        return name!=null && name.matches("ZEEHO-[A-Fa-f0-9]{6}");
    }
    public static boolean tailingCandidate(String name) {
        return name!=null && name.matches("TL-DASH-[A-Fa-f0-9]{6}");
    }
    /** CFMOTO dash. The iOS capture only proves the PXC HUName family ("CFMOTO-1A2B3C"), so the
     *  Wi-Fi Direct device name is matched loosely (CFMOTO / MotoPlay / EasyConn prefixes).
     *  待实车确认：拿到真机的 Wi-Fi Direct 设备名后应收紧为固定长度正则。 */
    public static boolean cfmotoCandidate(String name) {
        return name!=null && name.matches("(?i)(cfmoto|motoplay|easy[_-]?conn)[-_ ]?[A-Za-z0-9]{0,16}");
    }
}
