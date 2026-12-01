package com.example.carwithin

/**
 * 本机 CarLife 宿主（车联组件）的探测目录。
 *
 * 「同机 CarLife」不是 CarWithin 自己实现的：手机里另有一个厂商/百度的车联组件在
 * 127.0.0.1 或 wlan/p2p 私网地址上监听 7240/8240/9240/9241/9242/9340/9440，CarWithin 只是
 * 以「车机」身份去连它，所以必须先把这个宿主 App 叫到前台，让它进入 CarLife 连接界面。
 *
 * 顺序即优先级，`com.oplus.ocar` 保持在第一位，避免已验证的 OPPO 路径回归：
 * 1. `com.oplus.ocar` —— OPPO Car+，`com.oplus.ocar.CarlifeActivity` 可直接进 CarLife；
 * 2. `com.miui.carlink` —— 小米 CarWith 本体（真机核实过的真实包名）。它没有 MAIN/LAUNCHER
 *    入口，只导出设置页 `UCarScreenSettingsActivity`，且必须带上 action
 *    `miui.intent.action.UCAR_APP_SETTINGS` 才能落到正确的页面级别；
 * 3. `com.baidu.carlife.xiaomi` —— 小米 CarWith 内置的百度 CarLife 组件，可直接拉起，
 *    但只见欢迎页（虚拟屏/投屏 Surface 不在这条路径上创建），因此只作兜底；
 * 4. `com.baidu.carlife.oppo` —— OPPO 上的百度 CarLife 组件，旧机型兜底。
 *
 * 2026-12-01 真机结论（Redmi 23113RKC6C / HyperOS）：
 * - 小米 CarWith 实为 `com.miui.carlink`；旧名 `com.xiaomi.carwith` 在真机上不存在，已移除。
 * - `com.baidu.carlife.xiaomi` 的入口 Activity 是 `com.baidu.carlife.CarlifeActivity`，
 *   `am start -n` 可拉起且 7 端口全部进入 LISTEN；但其 intent-filter action 被百度故意写成
 *   `android.intent.action.fake.SEND`，`getLaunchIntentForPackage()` 必然返回 null，
 *   所以这一条必须用 ComponentName 直启。
 * - 直接把 `CarlifeActivity` 拉到前台只能看到欢迎页，要拿画面必须走 CarWith 自己的
 *   「设置页 → CarLife 连接 → 无线连接」，这是 2 号候选要带 action 的原因。
 *
 * @property pkg 宿主包名
 * @property activity 入口 Activity 类名；null 表示只能靠 launch intent 兜底探测
 * @property label 日志与 UI 里显示的中文名
 * @property action 启动时必须携带的 action（同一 Activity 的不同页面级别会据此分流，null 表示不需要）
 */
data class CarLifeHost(
    val pkg: String,
    val activity: String?,
    val label: String,
    val action: String? = null,
)

object CarLifeHosts {
    /** 探测顺序即优先级；第一个探测成功即停止。 */
    val candidates: List<CarLifeHost> = listOf(
        CarLifeHost("com.oplus.ocar", "com.oplus.ocar.CarlifeActivity", "OPPO Car+"),
        CarLifeHost(
            "com.miui.carlink",
            "com.carwith.launcher.settings.phone.UCarScreenSettingsActivity",
            "小米 CarWith",
            action = "miui.intent.action.UCAR_APP_SETTINGS",
        ),
        CarLifeHost(
            "com.baidu.carlife.xiaomi",
            "com.baidu.carlife.CarlifeActivity",
            "小米 CarWith（百度 CarLife）",
        ),
        CarLifeHost(
            "com.baidu.carlife.oppo",
            "com.baidu.carlife.CarlifeActivity",
            "OPPO CarLife（百度组件）",
        ),
    )

    /** 诊断日志里统一带上包名、组件名与 action，方便用户回帖定位。 */
    fun describe(host: CarLifeHost): String {
        val component = host.activity?.let { " / $it" }.orEmpty()
        val action = host.action?.let { " / action=$it" }.orEmpty()
        return "${host.label}（${host.pkg}$component$action）"
    }

    /**
     * 全失败时的可操作提示。
     *
     * @param installed 本次探测中确认已安装的宿主，用来区分「一个都没装」和「装了但拉不起来」。
     */
    fun failureHint(installed: List<CarLifeHost>): String = when {
        installed.isEmpty() ->
            "未找到本机 CarLife 宿主（已查 " + candidates.joinToString("、") { it.pkg } + "）。" +
                "请确认手机自带车联组件：小米/红米在「设置 → 更多连接 → CarWith」里开启，" +
                "OPPO 需安装 Car+。也可以先在系统里手动打开车联组件再回到 CarWithin。"
        else ->
            "检测到 " + installed.joinToString("、") { it.label } + "，但都不接受启动请求。" +
                "小米/红米请在 CarWith 里依次进入「CarLife 连接 → 无线连接」（需先连接车机蓝牙）；" +
                "若设置页没有弹出，请到「设置 → 应用设置 → 应用管理 → CarWithin → 权限管理」打开" +
                "「后台弹出界面」，再回到 CarWithin 重新点「启动本机 CarLife」。OPPO 机型请确认 Car+ 已授予自启动/后台弹出权限。"
    }
}
