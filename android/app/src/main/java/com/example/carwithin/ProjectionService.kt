package com.example.carwithin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pDevice
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Surface
import androidx.core.app.ServiceCompat
import com.example.carwithin.audio.AudioOut
import com.example.carwithin.vendor.carlife.CarLifeAddresses
import com.example.carwithin.vendor.carlife.CarLifeLink
import com.example.carwithin.vendor.media.H264Decoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.Executors

/** 画面铺满方式：直接映射到 [StreamProfile.Scale]，`FramePacing` 依赖的语义保持不变。 */
internal enum class FillMode(val title: String, val scale: StreamProfile.Scale, val hint: String) {
    FIT("等比留边", StreamProfile.Scale.FIT, "等比留边：画布与仪表比例不一致时左右会留黑边。"),
    STRETCH("拉伸铺满", StreamProfile.Scale.STRETCH, "拉伸铺满：横向多拉约 12%，无黑边但比例略有变形。"),
}

internal data class ProjectionState(
    val source: String = "CarLife 未连接",
    val connection: String = "仪表未连接",
    val output: String = "投屏未开始",
    val peers: List<WifiP2pDevice> = emptyList(),
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val carLifeRunning: Boolean = false,
    val width: Int = 1024,
    val height: Int = 516,
    val outputRunning: Boolean = false,
    val testPattern: Boolean = false,
    /**
     * 协商帧率。这个值同时喂两处：CarLife 画布协商（`MSG_VIDEO_INIT` 的第 3 个字段）和
     * 仪表侧输出流的 StreamProfile，所以调高它是「两头一起提」。
     *
     * 默认 20。2026-12-01 曾把默认改到 30 想压画面滞后，**用户实测无效**（他本来就手动
     * 设了 30）：「点返回、切换功能都特别慢」跟帧率无关，所以改回来了——留着只会让仪表侧
     * 编码带宽白翻 1.5 倍。设置页仍可切 20/25/30，想试随时试。
     */
    val fps: Int = 20,
    /** 本分支的主目标是春风 6.2 寸：首次安装默认就是它，不再是九号 5 寸。 */
    val model: InstrumentModel = InstrumentModel.CFMOTO_SIX,
    val fillMode: FillMode = FillMode.FIT,
    val logs: List<String> = emptyList(),
)

class ProjectionService : Service() {
    internal inner class LocalBinder : Binder() {
        val service get() = this@ProjectionService
    }

    private val main = Handler(Looper.getMainLooper())
    private val receiver = Executors.newSingleThreadExecutor()
    private val sender = Executors.newSingleThreadExecutor()
    private val mutableState = MutableStateFlow(ProjectionState())
    internal val state = mutableState.asStateFlow()
    private val preview = VideoPreview()
    /**
     * 预览 SurfaceView 的 Surface。UI 线程写、`decode-selftest` 线程读，**必须 volatile**：
     * 自测启动时要在循环里等它建好，非 volatile 的字段会被 JIT 把读操作提到循环外，
     * 于是永远读到初始的 null（实测就是这样，等满 3 秒仍报「预览画面还没就绪」）。
     */
    @Volatile private var previewSurface: Surface? = null
    private lateinit var p2p: P2pController
    private var route: P2pController.Route? = null
    private var source: CarLifeSession? = null
    private var output: InstrumentOutput? = null
    private var foreground = false
    private var autoOutput = false
    /** 锁屏保活用的两把锁，见 [acquireLocks]；会话结束必须释放，否则会一直耗电。 */
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    /** 上一条进入日志区的文案与时刻，用于 2 秒内的重复抑制（多线程写，故用 volatile）。 */
    @Volatile private var lastRecorded: String? = null
    @Volatile private var lastRecordedAt = 0L
    private val settings by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

    /**
     * 当前车辆（车库里的 active）。旧单份配置在首次启动时迁移成第一辆车，
     * 之后所有「按车型记的仪表地址 / 热点 / 音频开关」都从这里读，写路径双写旧键做回退。
     */
    @Volatile private var vehicle: Vehicle? = null

    /** 热点模式下的连车编排（加入热点 → 直连/扫描），独立成类控制服务体积。 */
    private val hotspot by lazy { HotspotConnector(this) }

    /** 热点模式下的 Wi-Fi 网络（WifiNetworkSpecifier）；P2P 模式为 null。 */
    private var wifiLink: WifiBikeLink? = null

    /** 服务销毁后迟到的线程回调一律丢弃（避免对已 shutdown 的执行器派任务）。 */
    @Volatile private var destroyed = false

    internal fun isDestroyed(): Boolean = destroyed

    override fun onCreate() {
        super.onCreate()
        // 现场取证：进程一起来就把日志目录/文件准备好，握手阶段的日志也能落盘。
        // 用户是带着手机去车边调试的，现场没有电脑，退出即丢的 UI 日志等于没有。
        DiagLog.init(this)
        vehicle = VehicleStore.ensure(this, settings)

        val savedModel = InstrumentModel.entries.find { it.name == settings.getString("model", null) }
        // 一次性迁移：本分支过去默认「九号 5 寸」，现在主目标是春风 6.2 寸。
        // 只对「没主动选过」的旧默认做迁移，标记后不再重复（用户仍可手动改回去）。
        var initialModel = savedModel
        if (initialModel == InstrumentModel.NINEBOT_FIVE && !settings.getBoolean("model_cfmoto_default_applied", false)) {
            initialModel = InstrumentModel.CFMOTO_SIX
            settings.edit()
                .putBoolean("model_cfmoto_default_applied", true)
                .putString("model", InstrumentModel.CFMOTO_SIX.name)
                .apply()
            record("默认输出已切换为春风 6.2 寸（本分支主目标）")
        }
        val savedFill = FillMode.entries.find { it.name == settings.getString("fill_mode", null) } ?: FillMode.FIT
        mutableState.update {
            val model = initialModel ?: it.model
            it.copy(
                // 默认 20（与上面的 val fps 保持一致）。用户没手动选过时走这里。
                fps = settings.getInt("fps", 20).takeIf { fps -> fps in listOf(20, 25, 30) } ?: 20,
                model = model,
                // 画布尺寸跟着车型走：UI 上的预览框比例在连上之前就要对。
                width = model.canvasWidth,
                height = model.canvasHeight,
                fillMode = savedFill,
            )
        }
        p2p = P2pController(this, object : P2pController.Listener {
            override fun log(message: String) = record(message)
            override fun peers(peers: List<WifiP2pDevice>) = mutableState.update { it.copy(peers = peers) }
            override fun route(next: P2pController.Route?) {
                if (next != route) stopOutput()
                route = next
                mutableState.update { it.copy(
                    connected = next != null,
                    connecting = false,
                    connection = next?.let { "已连接 " + it.target().name() } ?: it.connection,
                    output = if (next == null && autoOutput) "等待连接仪表" else it.output,
                ) }
                if (next != null) {
                    val key = state.value.model.name
                    settings.edit().putString("target_name_" + key, next.target().name())
                        .putString("target_mac_" + key, next.target().mac()).apply()
                    if (autoOutput) startOutput(false)
                    vehicle?.let { saveVehicle(it.copy(targetName = next.target().name(), targetMac = next.target().mac())) }
                }
            }
            override fun connectionStatus(message: String, connecting: Boolean) {
                mutableState.update { it.copy(connection = message, connecting = connecting) }
            }
        })
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "投屏会话", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onBind(intent: Intent): IBinder = LocalBinder()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopOutput()
            stopCarLife()
        }
        return START_NOT_STICKY
    }

    internal fun scan() = p2p.scan()

    internal fun selectModel(model: InstrumentModel) {
        if (state.value.connecting || route != null) return
        mutableState.update {
            it.copy(model = model, width = model.canvasWidth, height = model.canvasHeight)
        }
        settings.edit().putString("model", model.name).apply()
        vehicle?.let { saveVehicle(it.copy(model = model.name)) }
    }

    /**
     * 切换「画面铺满」方式。
     *
     * 投屏中不允许改：profile 在 [startOutput] 里就被会话捕获了，中途换 scale 只会让 UI 与实际
     * 输出不一致；等用户停掉投屏再改，语义最清楚。
     */
    internal fun selectFillMode(mode: FillMode) {
        if (output != null) return
        mutableState.update { it.copy(fillMode = mode) }
        settings.edit().putString("fill_mode", mode.name).apply()
        vehicle?.let { saveVehicle(it.copy(fillMode = mode.name)) }
    }

    internal fun connect(device: WifiP2pDevice) {
        if (!state.value.model.matches(device.deviceName)) return
        runCatching { Target(device.deviceName.orEmpty(), device.deviceAddress.orEmpty()) }
            .onSuccess { p2p.connect(it, false) }
            .onFailure { record("设备缺少完整名称或地址") }
    }

    internal fun disconnect() = p2p.disconnect()

    /**
     * 仪表 IP 直连：手工构造一条路由，绕开 Wi-Fi Direct 直接把 PXC 会话打到仪表 IP。
     *
     * 为什么需要它：春风 6.2 寸是「仪表开热点 + 普通 TCP」，而 CarWith 开热点时 AP 与 P2P 不能并存，
     * `discoverPeers` 必然 reason=2（BUSY），现场 P2P 这条路永远不通。仪表只校验 HUID 非空、
     * 不校验 HUName，所以这里用一个合成 [Target] 就能满足 `Route` 的类型要求。
     *
     * 全程只记录、不抛异常：现场没有电脑，用户只能靠日志复盘。
     */
    internal fun connectDirect(host: String): Boolean = connectDirect(host, null)

    /**
     * 直连仪表。`networkOverride` 非空时用它做 Network 绑定（热点模式），
     * 否则退回当前 activeNetwork 的 Wi-Fi 判断（P2P 之外的兜底）。
     */
    internal fun connectDirect(host: String, networkOverride: Network?): Boolean {
        val remote = DirectProbe.parseIpv4(host)
        if (remote == null) {
            record("仪表地址格式不对：$host")
            return false
        }
        // 春风热点本身没有网关（系统里「路由器」显示 0.0.0.0），用户很容易把 0.0.0.0、
        // 网段地址（192.168.0.0）或广播地址（192.168.0.255）当成仪表地址照抄进来。
        // 这些地址不可能是一台在跑的仪表，必须当场拦下并给出正确填法，否则后面只会
        // 表现成「同网段找不到地址」或长时间连不上，排查成本极高。
        val typed = DirectProbe.text(remote)
        if (typed == "0.0.0.0" || typed == "255.255.255.255" ||
            typed.endsWith(".0") || typed.endsWith(".255")
        ) {
            record("$typed 不是仪表地址——那是热点没有网关。请填仪表自己的地址，通常是 192.168.0.1")
            return false
        }
        val candidates = localIpv4Candidates()
        val local = DirectProbe.pickLocal(remote, candidates.map { it.second })
        if (local == null) {
            record("本机没有和 " + DirectProbe.text(remote) + " 同网段的地址，请先连上仪表热点")
            return false
        }
        val iface = candidates.firstOrNull { it.second == local }?.first.orEmpty()
        val network = networkOverride ?: wifiNetwork()
        val next = P2pController.Route(
            Target(DIRECT_TARGET_NAME, DIRECT_TARGET_MAC), iface, local, remote, network,
        )
        // 换路由前先收掉旧会话，否则旧仪表还占着 10920/10922 会让新会话 bind 失败。
        stopOutput("正在切换为仪表直连…")
        route = next
        mutableState.update { it.copy(
            connected = true,
            connecting = false,
            connection = "直连 " + DirectProbe.text(remote),
            output = if (source == null) "等待 CarLife 画面" else it.output,
        ) }
        record("仪表直连：" + iface + " " + DirectProbe.text(local) + " → " + DirectProbe.text(remote) +
            (if (network != null) "（走 Wi-Fi Network）" else "（按接口地址绑定）"))
        // 记住这次成功的直连地址：下次冷启动 route 一定是空的，靠它自动接回来，
        // 否则用户每次都要重新填 IP（投送按钮在 route 为空时是禁用的，看起来像非得手点）。
        settings.edit().putString(KEY_DIRECT_HOST, DirectProbe.text(remote)).apply()
        vehicle?.let { saveVehicle(it.copy(host = DirectProbe.text(remote))) }
        if (source == null) record("已切到直连路由；启动 CarLife 后会自动开始投屏")
        startOutput(false)
        return true
    }

    /** 本机 IPv4 候选（接口名 + 地址），Wi-Fi 类接口排前面，和 P2P 的选口习惯保持一致。 */
    private fun localIpv4Candidates(): List<Pair<String, Inet4Address>> {
        val wifi = ArrayList<Pair<String, Inet4Address>>()
        val other = ArrayList<Pair<String, Inet4Address>>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (iface in Collections.list(interfaces)) {
                val usable = runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)
                if (!usable) continue
                for (address in Collections.list(iface.inetAddresses)) {
                    val ipv4 = address as? Inet4Address ?: continue
                    if (ipv4.isLoopbackAddress || ipv4.isLinkLocalAddress) continue
                    if (!CarLifeAddresses.usableIpv4(DirectProbe.text(ipv4))) continue
                    val entry = iface.name to ipv4
                    if (CarLifeAddresses.isWifiInterface(iface.name)) wifi += entry else other += entry
                }
            }
        } catch (error: Exception) {
            record("枚举本机网卡失败：" + error.message)
        }
        return wifi + other
    }

    /** 当前活跃网络是 Wi-Fi 时返回它，交给 socket 做 Network 绑定；否则 null（按接口地址绑定）。 */
    private fun wifiNetwork(): Network? = try {
        val manager = getSystemService(ConnectivityManager::class.java)
        val active = manager?.activeNetwork
        val capabilities = active?.let { manager?.getNetworkCapabilities(it) }
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) active else null
    } catch (error: Exception) {
        null
    }

    /**
     * 本机 Wi-Fi 侧 IPv4。
     *
     * 给「自动查找仪表」兜底用：Android 13+ 上 `WifiManager.dhcpInfo` 需要附近设备权限，拿不到时
     * 直接枚举网卡还能拿到地址，否则现场就只能靠用户手填 IP。
     */
    internal fun localWifiAddress(): String? = localIpv4Candidates()
        .firstOrNull { CarLifeAddresses.isWifiInterface(it.first) }
        ?.let { DirectProbe.text(it.second) }

    internal fun selectFps(fps: Int) {
        if (source != null || output != null || fps !in listOf(20, 25, 30)) return
        mutableState.update { it.copy(fps = fps) }
        settings.edit().putInt("fps", fps).apply()
        vehicle?.let { saveVehicle(it.copy(fps = fps)) }
    }

    /** 车库里当前车辆；UI 在车库页/音频页读它。 */
    internal fun currentVehicle(): Vehicle? = vehicle

    /** 连接方式：默认为春风 6.2 走热点（其互联就是仪表热点 + TCP），其它车型保持 WLAN 直连。 */
    internal fun connectMode(): String = settings.getString("connect_mode", null)
        ?: if (state.value.model == InstrumentModel.CFMOTO_SIX) "HOTSPOT" else "P2P"

    internal fun selectConnectMode(mode: String) {
        if (mode !in setOf("P2P", "HOTSPOT")) return
        settings.edit().putString("connect_mode", mode).apply()
        if (mode == "P2P") {
            releaseWifiLink()
        }
    }
    /** 切换车辆：停会话、换车型/帧率/画面铺满，旧键同步（迁移期回退）。 */
    internal fun switchVehicle(id: String) {
        val next = VehicleStore.load(this).firstOrNull { it.id == id } ?: return
        stopCarLife()
        stopOutput("已切换车辆")
        vehicle = next
        VehicleStore.setActive(this, id)
        val model = InstrumentModel.entries.find { it.name == next.model } ?: state.value.model
        val fill = FillMode.entries.find { it.name == next.fillMode } ?: FillMode.FIT
        mutableState.update {
            it.copy(model = model, width = model.canvasWidth, height = model.canvasHeight, fps = next.fps, fillMode = fill)
        }
        settings.edit().putString("model", model.name)
            .putString("fill_mode", fill.name)
            .putInt("fps", next.fps)
            .apply()
        record("已切换车辆：" + next.displayName)
    }

    /** 车辆改名。空名字回退到「地址 / 我的车」，不会显示空白。 */
    internal fun renameVehicle(id: String, name: String) {
        val target = VehicleStore.load(this).firstOrNull { it.id == id } ?: return
        val renamed = VehicleStore.update(this, target.copy(name = name.trim()))
        if (vehicle?.id == id) vehicle = renamed
        record("车辆改名：" + renamed.displayName)
    }

    /**
     * 扫码落车：同 SSID 复用已有车；当前车没填热点就填当前车；否则新建一辆。
     * 返回最终保存的那辆车（调用方再决定是否立刻连接）。
     */
    internal fun applyScannedVehicle(qr: QrVehicle): Vehicle {
        val list = VehicleStore.load(this)
        val same = list.firstOrNull { it.ssid == qr.ssid }
        val current = vehicle
        val next = when {
            same != null -> same.copy(
                password = qr.password.ifBlank { same.password },
                host = qr.host ?: same.host,
                targetName = qr.name ?: same.targetName,
                targetMac = qr.mac ?: same.targetMac,
            )

            current != null && current.ssid.isBlank() -> current.copy(
                ssid = qr.ssid,
                password = qr.password,
                host = qr.host ?: current.host,
            )

            else -> VehicleStore.create(this, state.value.model.name, state.value.fps).copy(
                ssid = qr.ssid,
                password = qr.password,
                host = qr.host.orEmpty(),
                name = qr.name.orEmpty(),
            )
        }
        val saved = saveVehicle(next)
        VehicleStore.setActive(this, saved.id)
        return saved
    }

    /**
     * 热点模式：先让手机加入仪表热点，再按该 Network 直连仪表 IP；
     * 二维码没带 IP 时扫本机 /24 的 10930 自动找。回调在主线程。
     */
    internal fun connectHotspotVehicle(target: Vehicle, onResult: (String?) -> Unit) {
        hotspot.connect(target, onResult)
    }

    /** 交给 [HotspotConnector] 持有当前热点链路，切 P2P / 会话结束时统一释放。 */
    internal fun holdWifiLink(link: WifiBikeLink) {
        releaseWifiLink()
        wifiLink = link
    }

    /** HotspotConnector 是独立类，回调必须回主线程。 */
    internal fun postToMain(block: () -> Unit) {
        if (destroyed) return
        main.post { if (!destroyed) block() }
    }

    /**
     * 手动填写热点/IP（二维码扫不出来时的兜底）。同样走「当前车没有热点就填当前车」。
     */
    internal fun applyManualHotspot(ssid: String, password: String, host: String): Vehicle {
        val current = vehicle ?: VehicleStore.create(this, state.value.model.name, state.value.fps)
        val next = current.copy(
            ssid = ssid.trim(),
            password = password,
            host = host.trim(),
        )
        val saved = saveVehicle(next)
        VehicleStore.setActive(this, saved.id)
        return saved
    }

    /** 写车辆并落盘；同时保留调用点各自的旧键双写（迁移期回退）。 */
    private fun saveVehicle(next: Vehicle): Vehicle {
        vehicle = next
        return VehicleStore.update(this, next)
    }

    /** 音频开关：Android 10 以下没有 capture policy，声音可能被 CarWith 抓走，默认不开。 */
    internal fun audioEnabled(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return vehicle?.audioEnabled
            ?: settings.getBoolean("audio_enabled", true)
    }

    internal fun audioForceSpeaker(): Boolean =
        vehicle?.audioSpeaker ?: settings.getBoolean("audio_speaker", false)

    /** 设置页开关：写偏好并同步到当前车辆（音频播放每次读 vehicle，必须双写）。 */
    internal fun setAudioEnabled(enabled: Boolean) {
        settings.edit().putBoolean("audio_enabled", enabled).apply()
        vehicle?.let { saveVehicle(it.copy(audioEnabled = enabled)) }
    }

    internal fun setAudioSpeaker(speaker: Boolean) {
        settings.edit().putBoolean("audio_speaker", speaker).apply()
        vehicle?.let { saveVehicle(it.copy(audioSpeaker = speaker)) }
    }

    internal fun startCarLife(withInstrument: Boolean = false, canReconnect: Boolean = false) {
        if (source != null) return
        if (state.value.testPattern) stopOutput()
        keepRunning()
        // 画布按当前车型请求：与仪表输出同尺寸时 FIT 的 ratio 恰好为 1，铺满且不变形。
        val model = state.value.model
        val session = CarLifeSession(state.value.fps, model.canvasWidth, model.canvasHeight)
        source = session
        autoOutput = withInstrument
        session.attach(previewSurface)
        mutableState.update { it.copy(carLifeRunning = true, source = "等待本机 CarLife 连接（Car+ / CarWith 均可）") }
        record("向 CarLife 请求画布 " + model.canvasWidth + "×" + model.canvasHeight + "（" + model.title + "）")
        receiver.execute { session.link.connect(45_000) }
        if (autoOutput) prepareInstrument(canReconnect)
        main.postDelayed({
            if (source === session && !session.hasPicture) {
                receiver.execute { session.link.requestKeyframe() }
            }
        }, 50_000)
        main.postDelayed({
            if (source === session && !session.hasPicture) {
                finishSource(session, "等待 CarLife 首帧超时，请检查车联组件版本和车联界面")
            }
        }, 75_000)
    }

    private fun prepareInstrument(canReconnect: Boolean) {
        if (route != null) {
            startOutput(false)
            return
        }
        // 热点模式（春风 6.2）：先自动加入仪表热点，再直连/扫描。
        // 失败必须回退到原路径（上次仪表地址直连 → P2P 重连），否则扫码一次就把
        // 实车验证过的「手动连热点 + 手填 IP」整段跳过，用户只看到灰按钮。
        val hotspot = vehicle?.takeIf { it.ssid.isNotBlank() }
        if (connectMode() == "HOTSPOT" && hotspot != null) {
            val session = source
            connectHotspotVehicle(hotspot) { problem ->
                // 迟到的回调（用户已停止/已切车/服务已销毁）不得再驱动回退连接。
                if (problem != null && !destroyed && source === session) {
                    record(problem + "；退回手动路径")
                    prepareInstrumentFallback(canReconnect)
                }
            }
            return
        }
        prepareInstrumentFallback(canReconnect)
    }

    /** 原路径：先试上次直连地址，再试 P2P 记住的仪表。 */
    private fun prepareInstrumentFallback(canReconnect: Boolean) {
        // 冷启动后 route 必然是空的（它只活在内存里），而直连地址此前根本没落盘，
        // 于是每次重开 App 都得重新填 IP、连接、再点投送。这里先把上次的直连地址接回来，
        // 成功时 connectDirect 末尾会自己 startOutput，用户不用再点任何按钮。
        val savedHost = savedDirectHost()
        if (savedHost != null) {
            record("尝试自动直连上次的仪表 " + savedHost)
            if (connectDirect(savedHost)) return
            // 失败原因已经由 connectDirect 记过（没连热点 / 地址不对），继续走原来的提示逻辑。
        }
        val model = state.value.model
        val key = model.name
        val name = vehicle?.targetName?.takeIf { it.isNotBlank() }
            ?: settings.getString("target_name_" + key, null)
        val mac = vehicle?.targetMac?.takeIf { it.isNotBlank() }
            ?: settings.getString("target_mac_" + key, null)
        val target = if (name != null && mac != null && model.matches(name)) {
            runCatching { Target(name, mac) }.getOrNull()
        } else null
        val message = when {
            state.value.connecting -> "等待连接仪表"
            target == null -> "请在当前输出中选择仪表"
            !canReconnect -> "请在当前输出中授权并连接仪表"
            else -> "正在重连上次的仪表"
        }
        mutableState.update { it.copy(output = message) }
        record("CarLife 自动输出 · " + message)
        if (target != null && canReconnect && !state.value.connecting) p2p.connect(target, true)
    }

    internal fun stopCarLife() {
        source?.let { finishSource(it, "CarLife 已停止") }
    }

    private fun finishSource(session: CarLifeSession, message: String) {
        if (source !== session) return
        source = null
        autoOutput = false
        if (!state.value.testPattern) {
            stopOutput()
            mutableState.update { it.copy(output = "投屏已停止") }
        }
        session.close()
        // 会话结束就不再需要挂在仪表热点上（热点无外网，长期绑定会导致
        // 更新检查/下载全部失败，还额外耗电）。onDestroy 里还有一次兜底释放。
        releaseWifiLink()
        mutableState.update { it.copy(carLifeRunning = false, source = message) }
        record(message)
        releaseForegroundIfIdle()
    }

    /** 释放热点网络绑定。P2P 模式没有 wifiLink，调用是空转。 */
    private fun releaseWifiLink() {
        wifiLink?.release()
        wifiLink = null
    }

    internal fun startOutput(testPattern: Boolean) {
        // route 只活在内存里：冷启动、断流重连之后它都是空的。此时若记得上次的直连地址，
        // 就先接回来再继续——否则 UI 上「投送 CarLife」是禁用态，用户每次都得先连一次仪表。
        if (!testPattern && route == null) {
            val savedHost = savedDirectHost() ?: return
            connectDirect(savedHost)
        }
        val target = route ?: return
        if ((!testPattern && source == null) || output != null) return
        keepRunning()
        lateinit var session: InstrumentOutput
        val settings = state.value
        val model = settings.model
        val base = if (model == InstrumentModel.NINEBOT_FIVE) {
            StreamProfile(model.profile.width(), model.profile.height(), settings.fps,
                model.profile.bitrate(), 0, StreamProfile.Scale.FIT)
        } else model.profile
        // 「画面铺满」开关只换 scale 的副本，绝不动 StreamProfile 的静态预设；FIT 时原样返回。
        val profile = base.withScale(settings.fillMode.scale)
        if (profile !== base) record("画面铺满方式：" + settings.fillMode.title + "（" + profile.width() + "×" + profile.height() + "）")
        var failed: String? = null
        session = InstrumentOutput(
            this, target, profile, if (testPattern) null else preview,
            onStatus = { status ->
                main.post {
                    if (output === session) mutableState.update { it.copy(output = status) }
                }
            },
            onLog = { message ->
                main.post {
                    if (output === session) {
                        if (message.contains("失败")) failed = message
                        record(message)
                    }
                }
            },
            onFinished = {
                main.post {
                    if (output === session) stopOutput(failed ?: "仪表投屏会话已结束")
                }
            },
        )
        output = session
        if (!testPattern) source?.enableInstrument(true)
        mutableState.update { it.copy(
            outputRunning = true,
            testPattern = testPattern,
            output = if (testPattern) "正在发送动态测试图" else "等待 CarLife 画面",
        ) }
        sender.execute { session.run() }
    }

    internal fun pauseOutput() {
        autoOutput = false
        stopOutput()
    }

    private fun stopOutput(message: String = "投屏已停止") {
        val session = output ?: return
        output = null
        session.stop()
        source?.enableInstrument(false)
        mutableState.update { it.copy(outputRunning = false, testPattern = false, output = message) }
        releaseForegroundIfIdle()
    }

    internal fun attachPreview(surface: Surface) {
        previewSurface = surface
        source?.let { session ->
            session.attach(surface)
            receiver.execute { session.requestFrame() }
        }
    }

    internal fun detachPreview(surface: Surface) {
        if (previewSurface !== surface) return
        previewSurface = null
        source?.attach(null)
    }

    // ------------------------------------------------------------ 本机自测

    /** 自测线程是否在跑。连点两下会建两套编解码器抢同一个 Surface，必须挡住。 */
    private var selfTestRunning = false

    /**
     * 本机自测：量「解码 + 渲染」这一段占多少延迟，**不需要连车机**。
     *
     * 为什么需要它：现场反馈「点返回、切功能特别慢」，但慢在哪一段一直没数据。整条链是
     * 「对端画车机 UI → 编码 → 网络 → 我们解码 → 上屏」，再加上触摸反向回去，我们**只可能
     * 改到解码和渲染这一段**。这个自测把这一段单独闭环量出来：用本机编码器造一路和 CarLife
     * 同规格（1024×576@30fps）的流，喂给自己的解码器，压到你正在看的那个 SurfaceView 上。
     *
     * 判读：
     * - 平均、峰值都在一百多毫秒以内 → 我们这段没问题，用户说的「特别慢」在对端
     *   （CarWith 的车机 UI 渲染 + 输入派发）和触摸往返上，这里改了也白改；
     * - 几百毫秒以上，或者 积压 一直涨 → 是我们的问题，`drain()` 只在 `feed()` 里被调
     *   （有新帧到才释放上一帧输出，白等一个帧间隔）那处就值得改成独立输出线程。
     *
     * ⚠️ 这个数**系统性偏低**：真实链路里还有对端的编码、网络传输、以及它自己画 UI 的时间，
     * 自测里全省掉了。所以它只能用来**排除「我们慢」**，不能用来证明「整条链就这么快」。
     *
     * [out] 由调用方给（界面上那个自测用的 SurfaceView）。这里不去抢 `previewSurface`：
     * 没连车机时主页根本不挂 `PreviewView`（`MainActivity` 里 `carLifeRunning && showLiveSurface`
     * 才挂），那条路径永远是 null。
     *
     * [onResult] 在**主线程**回调，供 UI 弹结果；同时也会 `record` 一份进日志。
     */
    internal fun runDecodeSelfTest(out: Surface, onResult: (String) -> Unit) {
        DecodeSelfTest.run(
            out = out,
            sourceRunning = source != null,
            alreadyRunning = selfTestRunning,
            markRunning = { selfTestRunning = it },
            record = ::record,
            postMain = { block -> main.post(block) },
            onResult = onResult,
        )
    }


    /** CarLife 七通道是否已连通。UI 用它判断「宿主已经起来了，不用再跳设置页」。 */
    internal fun carLifeLinked(): Boolean = source?.link?.isLinked() ?: false

    /** UI 展示用：上次成功直连的仪表地址（车库优先，旧键兜底）。 */
    internal fun savedDirectHost(): String? =
        vehicle?.host?.takeIf { it.isNotBlank() } ?: settings.getString(KEY_DIRECT_HOST, null)

    /**
     * 一键连：把「连仪表 + 起 CarLife + 推流」压成一次点击。
     *
     * 返回 null 表示流程已经启动；返回非 null 是**给用户看的一句话**（流程没起来，UI 弹出来）。
     *
     * 能自动的：判断本机是否已在仪表网段、起 CarLife、直连保存的地址、开始投送。
     * 不能自动的：加入加密 Wi-Fi——Android 10 起第三方 App 无权静默入网，只能提示用户去连。
     */
    internal fun oneTapConnect(): String? {
        val saved = savedDirectHost()
        // 还没记录过地址（首次使用 / 升级到这版之前连的）不能直接拒绝，否则这个按钮
        // 在最需要它的第一次就是死的。退化成「扫当前 /24 找 10930」，仍然只要点一次。
        if (saved == null) return scanThenConnect()
        val remote = DirectProbe.parseIpv4(saved)
            ?: return "记录的仪表地址「" + saved + "」无效，请重新手动连一次。"
        val candidates = localIpv4Candidates()
        val local = DirectProbe.pickLocal(remote, candidates.map { it.second })
        if (local == null) {
            // 网段不匹配是「一键连」唯一走不通的原因，必须把两边的地址都摊开，
            // 否则现场只会看到「没反应」。
            val mine = candidates.joinToString("、") { DirectProbe.text(it.second) }.ifBlank { "没有 Wi-Fi 地址" }
            record("一键连：不在仪表网段（仪表 $saved，本机 $mine）")
            return "现在连的不是车机网络。\n\n记录的仪表：$saved\n本机 Wi-Fi：$mine\n\n请先连上车机热点，再点一次。"
        }
        record("一键连：本机 " + DirectProbe.text(local) + " 与仪表 " + saved + " 同网段，开始")
        if (output != null) {
            record("一键连：已经在投屏，无需重复")
            return null
        }
        if (source == null) {
            // startCarLife → prepareInstrument 会用记住的地址自动直连并投送。
            startCarLife(withInstrument = true, canReconnect = false)
        } else {
            // 会话还在但投送掉了（常见于锁屏断流之后）：直接重投，route 为空时 startOutput 会自己接回。
            startOutput(false)
        }
        return null
    }

    /**
     * 一键连的零输入分支：还没记录仪表地址时，扫本机 /24 的 10930 去找仪表。
     *
     * 为什么要先把 CarLife 起起来：扫描命中的 [connectDirect] 末尾会 `startOutput`，
     * 而它要求 source 非空——先有会话，才能「扫到即出画面」。
     */
    private fun scanThenConnect(): String? {
        val local = DirectProbe.parseIpv4(localWifiAddress().orEmpty())
            ?: return "没有拿到本机 Wi-Fi 地址。请先连上车机热点，再点一次。"
        if (source == null) startCarLife(withInstrument = false)
        record("一键连：还没有记录过仪表地址，扫描 " + DirectProbe.text(local) + "/24 的 " + DirectProbe.PORT)
        DirectProbe.scan(
            local,
            onFound = { found ->
                main.post {
                    record("一键连：找到仪表 " + found + "，开始直连")
                    connectDirect(found)
                }
            },
            onDone = {
                main.post {
                    if (output == null) record("一键连：本网段 " + DirectProbe.PORT + " 无应答，请确认仪表已进入投屏页面")
                }
            },
        )
        return null
    }

    internal fun touch(action: Int, x: Float, y: Float): Boolean {
        val session = source ?: return false
        val width = session.link.canvasWidth
        val height = session.link.canvasHeight
        if (!session.hasPicture || width <= 0 || height <= 0) return false
        // 按下时打点：下一帧上屏时就能算出「触摸→画面更新」的下界（见 onFrameShown）。
        if (action == android.view.MotionEvent.ACTION_DOWN) session.noteTouchDown()
        return session.link.touch(action, (x * width).toInt(), (y * height).toInt())
    }

    internal fun record(message: String) {
        if (message.isBlank()) return
        // 同一条 reason 常由两条路径各记一次：CarLifeLink 先 state("等待手机端监听超时")，
        // 紧接着 onClosed 带着同一句话进 finishSource。2 秒内的完全重复只保留第一条，
        // 否则日志区会被同一句占掉两行（连打两行看起来像「超时了两次」）。
        val now = SystemClock.elapsedRealtime()
        if (message == lastRecorded && now - lastRecordedAt < RECORD_DEDUPE_MS) return
        lastRecorded = message
        lastRecordedAt = now
        android.util.Log.i("CarWithin", message)
        // 同一份文案再进文件日志：协议栈经 CarLifeLink 的 sink 也走这条路，
        // 所以握手/断流的细节会自动落盘，UI 侧的 30 行缓冲只负责「当场看」。
        DiagLog.log("CARWITH", message)
        mutableState.update { it.copy(logs = (listOf(message) + it.logs).take(30)) }
    }

    private fun keepRunning() {
        if (foreground) return
        startService(Intent(this, ProjectionService::class.java))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0, Intent(this, ProjectionService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_slideshow)
            .setContentTitle("CarWithin")
            .setContentText("车联会话运行中")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // 显式声明类型：Android 14+ 依赖它判断媒体播放豁免；低版本忽略未知位，
            // 所以在 29–33 上只传 mediaPlayback。
            val types = if (Build.VERSION.SDK_INT >= 34) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
            ServiceCompat.startForeground(this, 1, notification, types)
        } else {
            startForeground(1, notification)
        }
        foreground = true
        // 前台服务只保住进程，不保证 CPU 不休眠：锁屏后主线程心跳会整段停摆，
        // 对端等不到回应就主动断开。所以会话存续期间必须再持两把锁。
        acquireLocks()
    }

    /**
     * 锁屏保活：PARTIAL_WAKE_LOCK 让 CPU 息屏后不休眠，Wi-Fi 高性能锁避免链路降速。
     *
     * 依据现场日志 diag-20261201-180208.log：18:07:51→18:08:12 心跳静默 20.7s、
     * 18:09:12→18:09:42 静默 30.2s，两次解冻后立刻 EOFException；链路是 wlan0 → 仪表。
     * 只在会话运行期间持有，[releaseLocks] 在会话结束与服务销毁时释放。
     */
    private fun acquireLocks() {
        if (wakeLock?.isHeld == true) return
        try {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CarWithin:projection")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
            record("已持有 CPU 唤醒锁：锁屏后不再休眠")
        } catch (e: Exception) {
            // 拿不到锁不致命，只是退回原来「锁屏可能断流」的行为，必须留痕而不是静默。
            record("CPU 唤醒锁申请失败：" + (e.message ?: e.javaClass.simpleName) + "，锁屏后可能仍会断流")
        }
        try {
            @Suppress("DEPRECATION")
            val lock = getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "CarWithin:wifi")
            lock.setReferenceCounted(false)
            lock.acquire()
            wifiLock = lock
            record("已持有 Wi-Fi 高性能锁：息屏不降速")
        } catch (e: Exception) {
            record("Wi-Fi 锁申请失败：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun releaseLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock?.let { if (it.isHeld) it.release() }
        wifiLock = null
    }

    private fun releaseForegroundIfIdle() {
        if (source == null && output == null && foreground) {
            foreground = false
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        destroyed = true
        output?.stop()
        output = null
        val session = source
        source = null
        session?.close()
        releaseWifiLink()
        p2p.close()
        releaseLocks()
        receiver.shutdownNow()
        sender.shutdown()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private inner class CarLifeSession(
        fps: Int,
        canvasWidth: Int,
        canvasHeight: Int,
    ) : CarLifeLink.Callback, H264Decoder.Listener {
        /** 请求画布 = 当前车型的输出尺寸；CarLife 接受后 canvasWidth/Height 会再被 onVideoInit 覆盖。 */
        val link = CarLifeLink(this, canvasWidth, canvasHeight, fps)
        /**
         * 车机没有喇叭：media 通道（9240）在手机上播。开关/扬声器每次都读偏好，
         * 设置页改动立即生效；首包格式声明由 [AudioFormatHint] 识别。
         */
        private val audio = AudioOut(
            this@ProjectionService,
            { DiagLog.log("AUDIO", it) },
            { audioEnabled() },
            { audioForceSpeaker() },
        )
        /** 协议栈日志节流：逐帧日志不节流会瞬间刷爆 30 行日志区。 */
        private val logFilter = CarLifeLogFilter()
        /** 交给 CarLifeLink 的静态日志出口；留引用是为了关闭时只清掉自己这一个。 */
        private val linkSink = java.util.function.Consumer<String> { message ->
            if (logFilter.accept(message)) record(message)
        }
        /**
         * 每秒一条视频心跳，直接进文件日志（不进 UI，避免挤掉 30 行的日志区）。
         *
         * 为什么不能只靠 [report]：`report()` 由 `onVideoFrame` 触发，零帧时一次都不会执行，
         * 而「零帧」正是现场最需要区分的情况。有心跳才能事后判断：
         * 接收帧一直 0 → 握手/端口/加密没通；有帧但预览渲染不涨 → 解码器没建起来；
         * 都正常但仪表黑屏 → 问题在投屏侧而不是 CarLife 侧。
         */
        private val heartbeat = object : Runnable {
            override fun run() {
                if (closed) return
                DiagLog.log("VIDEO", videoHeartbeat())
                main.postDelayed(this, 1000)
            }
        }
        private val surfaceDecoder = SurfaceAvcDecoder(main)
        private var instrumentDecoder: H264Decoder? = null
        private var instrumentWaitingForKey = false
        private var sps: ByteArray? = null
        private var pps: ByteArray? = null
        /** 心跳线程也会读它，标 @Volatile 只为避免读到撕裂的长整型（不影响协议）。 */
        @Volatile private var received = 0L
        private var lastReceived = 0L
        private var lastRendered = 0L
        private var lastRequested = 0L
        // 初值取请求画布（不是写死的 848×480），否则第一帧到手前的心跳会报错尺寸。
        private var width = canvasWidth
        private var height = canvasHeight
        private var lastPts = 0L
        private var lastReport = 0L
        private var closed = false
        @Volatile var hasPicture = false
            private set

        init {
            // CarLifeLink.setSink 是静态出口：接上之后协议栈里的 d(...) 才会进入日志区
            // （在此之前 SINK 为 null，24 处诊断日志全部被丢弃，出问题时日志区一片空白）。
            // 重连时后建的会话直接覆盖，属于允许行为；关闭时各自只清自己的引用。
            CarLifeLink.setSink(linkSink)
            surfaceDecoder.onFrameShown = { onFrameShown() }
            main.postDelayed(heartbeat, 1000)
        }

        /** 记下触摸时刻，等下一次上屏时算「触摸→画面更新」的耗时（只在 DOWN 时调）。 */
        fun noteTouchDown() {
            surfaceDecoder.touchAt = SystemClock.elapsedRealtime()
        }

        /**
         * 一帧上屏时检查有没有待算的触摸。
         *
         * 这个数**是下界不是总量**：它只告诉我们「触摸之后最快多久能看到新画面」，
         * 里面不含对端把车机 UI 画完的时间。所以判读方式要分清两种结果——
         * ① 数字很小（100ms 内）但对端反应还是慢 → 慢在对端（CarWith 的车机 UI / 输入派发），
         *    我们这边再怎么优化也没用；
         * ② 数字本身就几百毫秒 → 是我们的解码/渲染在积压，可以改。
         */
        private fun onFrameShown() {
            val at = surfaceDecoder.touchAt
            if (at == 0L) return
            surfaceDecoder.touchAt = 0L
            val ms = SystemClock.elapsedRealtime() - at
            dispatch { record("触摸→上屏 " + ms + " ms") }
        }

        override fun onState(message: String) = dispatch {
            mutableState.update { it.copy(source = message) }
            record(message)
        }

        @Synchronized
        override fun onVideoInit(width: Int, height: Int, fps: Int) {
            if (width !in 16..3840 || height !in 16..2160) {
                dispatch { finishSource(this, "收到不支持的 CarLife 画布 " + width + "×" + height) }
                return
            }
            this.width = width
            this.height = height
            dispatch { mutableState.update { it.copy(width = width, height = height) } }
            onState("CarLife 已协商 " + width + "×" + height + " · " + fps + " FPS，等待画面")
        }

        @Synchronized
        override fun onVideoFrame(data: ByteArray, timestampSec: Long) {
            if (closed) return
            try {
                var bytes = Avc.annexB(data)
                lastPts = maxOf(lastPts + 1, SystemClock.elapsedRealtimeNanos() / 1000)
                received++
                val key = Avc.hasNal(bytes, 5)
                sps = Avc.parameterSet(bytes, 7) ?: sps
                pps = Avc.parameterSet(bytes, 8) ?: pps
                // CarLife 2.0 的 IDR 不一定自带 SPS/PPS（小米 CarWith 的百度组件就有此现象），
                // 送解码器前用缓存补齐；带齐参数集的帧原样通过，OPPO 已验证路径不受影响。
                bytes = Avc.withParameterSets(bytes, sps, pps)
                if (key && sps != null && pps != null && !hasPicture) {
                    hasPicture = true
                    dispatch { record("CarLife 已接收首个完整关键帧") }
                }
                surfaceDecoder.feed(bytes, key, sps, pps, lastPts, width, height)
                feedInstrument(bytes, key)
                report()
            } catch (error: Exception) {
                dispatch { finishSource(this, "CarLife 视频格式异常 · " + error.message) }
            }
        }

        override fun onMediaData(data: ByteArray, timestampSec: Long) {
            // 媒体读线程上直接喂播放器；失败由 AudioOut 自己兜底（置 failed 后不再接管）。
            audio.feed(data)
        }

        override fun onClosed(reason: String) = dispatch { finishSource(this, reason) }
        override fun onDecoderReady(width: Int, height: Int) = Unit
        override fun onDecoderError(message: String) = dispatch {
            stopOutput("仪表转码失败 · " + message)
            record(message)
        }

        override fun onBitmap(bitmap: Bitmap) = preview.update(bitmap)
        override fun onFrameRendered(totalFrames: Long, luminance: Int) = Unit

        @Synchronized
        fun attach(surface: Surface?) {
            if (!closed) surfaceDecoder.attach(surface)
        }

        fun requestFrame() {
            if (!link.isClosed) link.requestKeyframe()
        }

        @Synchronized
        fun enableInstrument(enabled: Boolean) {
            instrumentDecoder?.release()
            instrumentDecoder = if (enabled) H264Decoder(this) else null
            instrumentWaitingForKey = enabled
            preview.clear()
            if (enabled) receiver.execute { requestFrame() }
        }

        private fun feedInstrument(bytes: ByteArray, key: Boolean) {
            val decoder = instrumentDecoder ?: return
            var frame = bytes
            if (instrumentWaitingForKey) {
                if (!key) return
                // 用缓存补参数集（不重复前置），补齐后 H264Decoder 才能建解码器。
                frame = Avc.withParameterSets(bytes, sps, pps)
                if (!Avc.hasNal(frame, 7) || !Avc.hasNal(frame, 8)) return
                instrumentWaitingForKey = false
            }
            decoder.feed(frame, 0, frame.size, lastPts, width, height)
        }

        private fun report() {
            val now = SystemClock.elapsedRealtime()
            if (lastReport == 0L) {
                lastReport = now
                return
            }
            val duration = now - lastReport
            if (duration < 1000) return
            val rendered = surfaceDecoder.framesRendered
            val actualWidth = surfaceDecoder.width.takeIf { it > 0 } ?: width
            val actualHeight = surfaceDecoder.height.takeIf { it > 0 } ?: height
            val description = String.format(
                java.util.Locale.ROOT,
                "CarLife %d×%d · 接收 %.1f / 预览 %.1f FPS",
                actualWidth, actualHeight,
                (received - lastReceived) * 1000.0 / duration,
                (rendered - lastRendered) * 1000.0 / duration,
            )
            lastReport = now
            lastReceived = received
            lastRendered = rendered
            android.util.Log.i("CarWithinPreview", description + " · 解码输入丢帧 " + surfaceDecoder.dropped)
            dispatch { mutableState.update { it.copy(source = description, width = actualWidth, height = actualHeight) } }
            if (surfaceDecoder.needsKeyFrame && now - lastRequested >= 3000) {
                lastRequested = now
                receiver.execute { requestFrame() }
            }
        }

        private fun dispatch(block: () -> Unit) {
            main.post { if (source === this) block() }
        }

        /**
         * 视频心跳的一行文案。
         *
         * `received` 是**帧**计数（不是字节），这里照样打「接收帧」，看数字涨不涨就够判断了。
         * 「已推流」= 仪表解码器存在且投屏会话在跑；「需关键帧」= 预览解码器丢了参数集在等 IDR。
         */
        private fun videoHeartbeat(): String {
            val rendered = surfaceDecoder.framesRendered
            val actualWidth = surfaceDecoder.width.takeIf { it > 0 } ?: width
            val actualHeight = surfaceDecoder.height.takeIf { it > 0 } ?: height
            return "接收帧=" + received +
                " 预览渲染=" + rendered +
                " 解码丢弃=" + surfaceDecoder.dropped +
                " 画布=" + actualWidth + "x" + actualHeight +
                " 首帧=" + hasPicture +
                " 已推流=" + (output != null && instrumentDecoder != null) +
                " 需关键帧=" + surfaceDecoder.needsKeyFrame +
                // 解码渲染延迟：帧「到达」到「上屏」的时间，峰值清零后重新累计。
                " 解码延迟=" + surfaceDecoder.lastLatencyMs + "/" + surfaceDecoder.takePeakLatencyMs() + "ms" +
                // 积压：收到但还没上屏的帧数。持续上涨说明我们这边跟不上，画面会越看越旧。
                " 积压=" + (received - rendered)
        }

        @Synchronized
        fun close() {
            closed = true
            main.removeCallbacks(heartbeat)
            // 先 stop 让协议栈的收尾日志（「会话结束：原因」）落进日志区，再摘掉出口避免串台。
            link.stop()
            CarLifeLink.clearSink(linkSink)
            audio.release()
            surfaceDecoder.closeCodec()
            instrumentDecoder?.release()
            instrumentDecoder = null
            preview.clear()
        }
    }

    companion object {
        private const val CHANNEL = "projection"
        private const val STOP = "com.example.carwithin.STOP_PROJECTION"

        /** 上次成功直连的仪表地址。`route` 只活在内存里，冷启动靠这个键自动接回去。 */
        internal const val KEY_DIRECT_HOST = "direct_host"

        /** 本服务与 UI 共用的偏好文件名（UI 要读 [KEY_DIRECT_HOST] 做输入框默认值）。 */
        internal const val PREFS_NAME = "projection"

        /** 日志去重窗口：同一句话在这个时间内重复出现只记第一条。 */
        private const val RECORD_DEDUPE_MS = 2_000L

        /**
         * 直连用的合成 Target：只为满足 `P2pController.Route` 的类型要求。
         * 春风不校验 HUName（`TailingConnection` 只要求 HUID 非空），这个 MAC 也匹配不到任何真实
         * P2P 设备，所以它永远不会被 P2P 侧的 `matches/matchesOwner` 命中。
         */
        private const val DIRECT_TARGET_NAME = "CFMOTO-DIRECT"
        private const val DIRECT_TARGET_MAC = "02:00:00:00:00:01"
    }
}
