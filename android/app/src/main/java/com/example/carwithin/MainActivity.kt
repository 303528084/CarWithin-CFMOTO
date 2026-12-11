package com.example.carwithin

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.remember
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.carwithin.audio.AudioOut
import com.example.carwithin.ui.Blue
import com.example.carwithin.ui.Group
import com.example.carwithin.ui.Indigo
import com.example.carwithin.ui.Orange
import com.example.carwithin.ui.Red
import com.example.carwithin.ui.Rule
import com.example.carwithin.ui.Setting
import com.example.carwithin.ui.theme.CarWithinTheme
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 画布尺寸异常（为 0）时的兜底宽高比。
 *
 * 正常情况下用不到：`ProjectionState.width/height` 默认就是 848×480，`ProjectionService.onCreate`
 * 又会立刻改成当前车型的画布（春风 6.2 寸 = 1024×516）。这里只防除零。
 */
private const val DEFAULT_CANVAS_RATIO = 1024f / 516f

/** 启动 CarLife 后先给宿主多久自己起来（端口通了就不跳设置页）。 */
private const val HOST_WAIT_MS = 6_000L
/** 跳转后多久查一次七通道。 */
private const val HOST_POLL_MS = 2_000L
/** 跳转后最多等多久，超时就不再自动切回（用户可能正需要停在 CarWith 页里）。 */
private const val HOST_WATCH_MAX_MS = 40_000

/**
 * 主页是否显示「一键连」按钮。
 *
 * 2026-12-01 用户要求：按钮从主页隐掉，主页恢复成「状态 + 启动」两段式，
 * 但**功能不取消** —— `ProjectionService.oneTapConnect()` / `scanThenConnect()` 一行没删，
 * 仍可被调用，只是不再占首屏。要重新露出来，把这个常量改 `true` 即可，不用改别处。
 */
private const val SHOW_ONE_TAP_BUTTON = false

class MainActivity : ComponentActivity() {
    private var projection by mutableStateOf<ProjectionService?>(null)
    private var bound = false
    private var resumed by mutableStateOf(false)
    /** 宿主（CarWith）兜底跳转用的延时任务，退出时要撤掉。 */
    private val ui = Handler(Looper.getMainLooper())
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            projection = (binder as ProjectionService.LocalBinder).service
        }

        override fun onServiceDisconnected(name: ComponentName) {
            projection = null
        }
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasWifiPermission()) projection?.scan()
        else projection?.record("请授予附近 Wi-Fi 设备或精确位置权限，然后重新扫描")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 进程最早的位置初始化日志落盘；幂等，服务里再调一次也没关系。
        // 用户在摩托车旁边调试时没有电脑，只有这份文件能把问题带回来。
        DiagLog.init(this)
        bound = bindService(Intent(this, ProjectionService::class.java), connection, Context.BIND_AUTO_CREATE)
        setContent { CarWithinTheme { Interface() } }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    private enum class Page { HOME, SETTINGS, OUTPUT, ABOUT, HISTORY, DIAGNOSTICS, FULLSCREEN }

    @Composable
    private fun Interface() {
        var page by rememberSaveable { mutableStateOf(Page.HOME) }
        var outputParent by rememberSaveable { mutableStateOf(Page.HOME) }
        fun showOutput(parent: Page) {
            outputParent = parent
            page = Page.OUTPUT
        }
        fun depth(destination: Page) = when (destination) {
            Page.HOME -> 0
            Page.OUTPUT -> if (outputParent == Page.SETTINGS) 2 else 1
            Page.SETTINGS, Page.FULLSCREEN -> 1
            Page.ABOUT, Page.DIAGNOSTICS -> 2
            Page.HISTORY -> 3
        }
        var automatic by remember {
            mutableStateOf(getSharedPreferences("android_updates", MODE_PRIVATE).getBoolean("enabled", true))
        }

        var checking by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<UpdateResult?>(null) }
        // 直连仪表：输入框默认填热点网关，自动查找复用同一个 /24 探测。
        var directDialog by remember { mutableStateOf(false) }
        var directText by remember { mutableStateOf("") }
        var scanning by remember { mutableStateOf(false) }
        fun findDirectNow() = findDirect { scanning = it }
        val service = projection
        val state = service?.state?.collectAsState()?.value ?: ProjectionState()
        var scanTick by remember { mutableStateOf(0) }
        // 扫仪表二维码：解析成功后落车，并立刻按热点模式尝试连接。
        val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@rememberLauncherForActivityResult
            val qr = ScanActivity.read(result.data) ?: return@rememberLauncherForActivityResult
            val svc = projection ?: return@rememberLauncherForActivityResult
            val saved = svc.applyScannedVehicle(qr)
            scanTick++
            toast("已记录车辆：" + saved.displayName)
            svc.connectHotspotVehicle(saved) { message -> if (message != null) toast(message) }
        }
        val idle = service != null && !state.carLifeRunning && !state.outputRunning && !state.connecting
        fun check(manual: Boolean) {
            if (checking) return
            checking = true
            lifecycleScope.launch {
                try {
                    val update = AndroidUpdates.inspect()
                    AndroidUpdates.markChecked(this@MainActivity, true)
                    val current = projection?.state?.value
                    val stillIdle = current != null && !current.carLifeRunning && !current.outputRunning && !current.connecting
                    if (manual || (resumed && stillIdle && automatic && update != null &&
                            update.build > BuildConfig.VERSION_CODE && update.minSdk <= Build.VERSION.SDK_INT)) {
                        val title = when {
                            update == null -> "尚无 Android 发布"
                            update.build <= BuildConfig.VERSION_CODE -> "已是最新版本"
                            update.minSdk > Build.VERSION.SDK_INT -> "发现更新 · 系统版本不兼容"
                            else -> "发现 Android 更新"
                        }
                        result = UpdateResult(title, update?.notes.orEmpty().ifBlank {
                            if (update == null) "公开发布后，可在这里查看版本与下载入口。" else update.release.name
                        }, update)
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    AndroidUpdates.markChecked(this@MainActivity, false)
                    if (manual) result = UpdateResult("检查更新失败", failure.message ?: "请稍后重试")
                } finally {
                    checking = false
                }
            }
        }
        LaunchedEffect(resumed, idle, automatic, checking, page) {
            if (resumed && idle && automatic && !checking && page == Page.HOME && AndroidUpdates.isDue(this@MainActivity)) {
                delay(2_000)
                check(false)
            }
        }
        fun back() {
            page = when (page) {
                Page.ABOUT, Page.DIAGNOSTICS -> Page.SETTINGS
                Page.HISTORY -> Page.ABOUT
                Page.OUTPUT -> outputParent
                else -> Page.HOME
            }
        }
        BackHandler(page != Page.HOME) { back() }
        if (page == Page.FULLSCREEN && service != null) {
            // 投的是横屏画面：进全屏就锁横屏，退出时恢复。
            // 不锁的话竖屏下按 1024×516 的几何算，屏幕宽 411dp 只能换到 207dp 高，画面被压成一条。
            // manifest 给 MainActivity 配了 configChanges，锁方向不会重建 Activity：SurfaceView 不被销毁重建
            // （不会黑一下），也不会出现 onDispose 在重建时把方向改回去、再被 DisposableEffect 改回来的来回抖。
            DisposableEffect(Unit) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                onDispose {
                    if (!isChangingConfigurations) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
            }
            // 键盘是 CarLife 那个应用弹的，不一定属于我们的窗口，imePadding() 有可能拿到 0。
            // 所以尺寸一变就把「可用高 + 根窗口 IME 底」记一行：现场能区分「adjustResize 生效了」
            // 和「根本没缩」。只在变化时打，不逐帧刷日志。
            // 用普通数组记上次高度而不是 MutableState：这只是记日志，在布局阶段写 state 会白白多渲染一帧。
            val reportedHeight = remember { intArrayOf(-1) }
            BoxWithConstraints(
                Modifier.fillMaxSize().background(UiColor(0xFF030819)).imePadding()
                    .onSizeChanged { size ->
                        if (size.height != reportedHeight[0]) {
                            reportedHeight[0] = size.height
                            // 取根窗口（decorView）的 insets：ViewCompat 要的是 View，不是 Activity。
                            val ime = ViewCompat.getRootWindowInsets(window.decorView)
                                ?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: -1
                            DiagLog.log("UI", "全屏可用=${size.width}x${size.height}px 根窗口IME底=${ime}px")
                        }
                    },
            ) {
                // 等比缩放，但由受限方向决定：空间比画面更宽就压高度，更窄就压宽度。
                // 这样宽高两个约束不会同时硬塞（fillMaxWidth + aspectRatio 的写法在横屏会上下各切约 25dp）。
                val ratio = if (state.width > 0 && state.height > 0) {
                    state.width.toFloat() / state.height
                } else {
                    DEFAULT_CANVAS_RATIO
                }
                val availableWidth = maxWidth.value
                val availableHeight = maxHeight.value
                // 可用区域比画面「更扁」→ 高度是短板，此时按高度反算宽度。
                val heightLimited = availableHeight <= 0f || availableWidth / availableHeight > ratio
                val targetWidth = if (heightLimited) maxHeight * ratio else maxWidth
                val targetHeight = if (heightLimited) maxHeight else maxWidth / ratio
                AndroidView(
                    modifier = Modifier.align(Alignment.Center).size(targetWidth, targetHeight),
                    factory = { PreviewView(it, service, "全屏") },
                    // 画布协商结果变化时框尺寸可能不变，靠 update 再自检一次。
                    update = { it.reportGeometry() },
                )
                TextButton(onClick = { back() }, modifier = Modifier.align(Alignment.TopStart).statusBarsPadding()) {
                    Text("‹ 完成", color = UiColor.White)
                }
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
                        .statusBarsPadding().heightIn(min = 58.dp).padding(horizontal = 16.dp)) {
                        val title = when (page) {
                            Page.HOME -> "CarWithin"
                            Page.SETTINGS -> "设置"
                            Page.OUTPUT -> "仪表投屏"
                            Page.ABOUT -> "关于"
                            Page.HISTORY -> "版本记录"
                            Page.DIAGNOSTICS -> "诊断与实验"
                            Page.FULLSCREEN -> "CarLife"
                        }
                        Text(
                            title,
                            modifier = Modifier.align(if (page == Page.HOME) Alignment.CenterStart else Alignment.Center),
                            style = if (page == Page.HOME) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        if (page != Page.HOME && page != Page.ABOUT) {
                            IconButton(onClick = { back() }, modifier = Modifier.align(Alignment.CenterStart)) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        if (page == Page.ABOUT) {
                            TextButton(onClick = { back() }, modifier = Modifier.align(Alignment.CenterEnd)) { Text("完成") }
                        } else if (page == Page.HOME) {
                            IconButton(onClick = { page = Page.SETTINGS }, modifier = Modifier.align(Alignment.CenterEnd)) {
                                Icon(Icons.Outlined.Settings, "设置", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                },
            ) { padding ->
                AnimatedContent(
                    targetState = page,
                    modifier = Modifier.fillMaxSize().padding(padding).clipToBounds(),
                    transitionSpec = {
                        val direction = if (depth(targetState) >= depth(initialState)) 1 else -1
                        (slideInHorizontally(tween(250, easing = FastOutSlowInEasing)) { direction * it / 5 } +
                            fadeIn(tween(200))) togetherWith
                            (slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -direction * it / 7 } +
                                fadeOut(tween(140)))
                    },
                    label = "CarWithin page transition",
                ) { visiblePage ->
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        when (visiblePage) {
                            Page.HOME -> {
                                if (service == null) Text("正在启动投屏服务…")
                                else Home(service, state, { showOutput(Page.HOME) }, { page = Page.FULLSCREEN }, visiblePage == page)
                        }
                        Page.OUTPUT -> if (service != null) Output(
                            service, state,
                            askDirect = { directText = savedDirectHost() ?: gatewayIp(); directDialog = true },
                            findDirect = { findDirectNow() },
                            scanning = scanning,
                        )
                        Page.SETTINGS -> {
                            Group("连接与画面") {
                                Setting(Icons.Outlined.Share, Blue, "当前输出", state.model.title) { showOutput(Page.SETTINGS) }
                                Rule()
                                var expanded by remember { mutableStateOf(false) }
                                Box {
                                    Setting(ImageVector.vectorResource(R.drawable.ic_frame_speed), Indigo, "画面帧率", "${state.fps} FPS",
                                        enabled = idle) { expanded = true }
                                    DropdownMenu(expanded, { expanded = false }) {
                                        listOf(20, 25, 30).forEach { fps ->
                                            DropdownMenuItem(text = { Text("$fps FPS") }, onClick = {
                                                service?.selectFps(fps)
                                                expanded = false
                                            })
                                        }
                                    }
                                }
                                Text("用于本机 CarLife 与九号 5 寸。其他仪表使用各自的投屏预设。",
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Group("音频") {
                                val audioPrefs = getSharedPreferences("projection", MODE_PRIVATE)
                                var audioOn by remember {
                                    mutableStateOf(audioPrefs.getBoolean("audio_enabled", Build.VERSION.SDK_INT >= 29))
                                }
                                var speaker by remember { mutableStateOf(audioPrefs.getBoolean("audio_speaker", false)) }
                                Setting(Icons.Outlined.PlayArrow, Indigo, "音频回手机（实验）",
                                    if (Build.VERSION.SDK_INT >= 29) "CarLife 媒体声音" else "需 Android 10+",
                                    trailing = {
                                        Switch(audioOn, enabled = Build.VERSION.SDK_INT >= 29, onCheckedChange = {
                                            audioOn = it
                                            if (service != null) service.setAudioEnabled(it)
                                            else audioPrefs.edit().putBoolean("audio_enabled", it).apply()
                                        })
                                    })
                                Rule()
                                Setting(ImageVector.vectorResource(R.drawable.ic_output_screen), Blue, "强制扬声器",
                                    "忽略蓝牙，走手机外放", enabled = audioOn,
                                    trailing = {
                                        Switch(speaker, enabled = audioOn, onCheckedChange = {
                                            speaker = it
                                            if (service != null) service.setAudioSpeaker(it)
                                            else audioPrefs.edit().putBoolean("audio_speaker", it).apply()
                                        })
                                    })
                                Rule()
                                Setting(Icons.Outlined.PlayArrow, Orange, "试听 2 秒",
                                    "用投屏同一条输出通路", enabled = audioOn) {
                                    Thread { AudioOut.playTone(this@MainActivity, speaker) }.start()
                                }
                                Text("车机没有喇叭：CarLife 的媒体声音回到手机播放，已连蓝牙时走蓝牙。",
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }

                            Group("支持") {
                                Setting(Icons.Outlined.Build, Indigo, "诊断与实验") { page = Page.DIAGNOSTICS }
                                Rule()
                                Setting(Icons.Outlined.Info, Blue, "关于", BuildConfig.VERSION_NAME) { page = Page.ABOUT }
                            }
                            }
                            Page.ABOUT -> {
                                Group {
                                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        ) {
                                            Image(painterResource(R.drawable.carwithin_icon), null,
                                                Modifier.size(60.dp).clip(RoundedCornerShape(16.dp)))
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text("CarWithin", style = MaterialTheme.typography.titleLarge,
                                                    fontWeight = FontWeight.Bold)
                                                Text("Android ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    style = MaterialTheme.typography.bodyMedium)
                                            }
                                        }
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .65f))
                                        Text("在安卓手机上运行本机 CarLife，并把画面投送到兼容仪表。",
                                            style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                Group("项目") {
                                    Setting(Icons.Outlined.Share, Indigo, "GitHub 项目", external = true) { open(AndroidUpdates.REPO) }
                                    Rule()
                                    Setting(Icons.Outlined.Info, Indigo, "第三方许可") {
                                        val text = listOf(
                                            "CarNine-NOTICE.txt",
                                            "KCP-LICENSE.txt",
                                            "MoreLife-LICENSE.txt",
                                        ).joinToString("\n\n") { file ->
                                            assets.open("licenses/$file").bufferedReader().use { it.readText() }
                                        }
                                        result = UpdateResult("第三方许可", text)
                                    }
                                }
                                Group("更新") {
                                    // 合并「自动检查更新」与「检查更新」：点整行立即检查，右侧开关只管自动检查。
                                    Setting(Icons.Outlined.Refresh, Blue, "检查更新",
                                        when {
                                            checking -> "正在检查"
                                            automatic -> "自动：开"
                                            else -> "自动：关"
                                        },
                                        trailing = {
                                            Switch(automatic, onCheckedChange = {
                                                automatic = it
                                                getSharedPreferences("android_updates", MODE_PRIVATE).edit()
                                                    .putBoolean("enabled", it).apply()
                                            })
                                        },
                                        onClick = { if (!checking) check(true) })
                                    Rule()
                                    Setting(Icons.Outlined.DateRange, Indigo, "版本记录") { page = Page.HISTORY }
                                }
                                Text("Copyright © 2026 303528084", Modifier.padding(horizontal = 8.dp),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Page.HISTORY -> History { release ->
                                result = UpdateResult(release.name, release.notes.ifBlank { release.tag }, url = release.url)
                            }
                            Page.DIAGNOSTICS -> {
                                // 自测要往一个真的 SurfaceView 上出图。没连车机时主页**根本不挂**
                                // 预览（Home() 里 `carLifeRunning && showLiveSurface` 才挂），
                                // 所以自测自带一块：点了才出现，测完留在那儿可以再点一次。
                                var selfTestArmed by remember { mutableStateOf(false) }
                                val selfTestView = remember { mutableStateOf<SurfaceView?>(null) }
                                Group("CarLife") {
                                    Setting(Icons.AutoMirrored.Outlined.ArrowForward, Blue, "仅连接 CarLife", enabled = !state.carLifeRunning && service != null) {
                                        service?.startCarLife()
                                    }
                                    Rule()
                                    // 本机编码器造一路 1024×576@30fps 的流喂给自己的解码器，
                                    // 量「帧到达 → 上屏」。判读方法写在 runDecodeSelfTest 的注释里。
                                    Setting(Icons.Outlined.Build, Indigo, "本机自测：解码延迟",
                                        when {
                                            state.carLifeRunning -> "先停止 CarLife"
                                            selfTestView.value == null -> "无需连车机，约 6 秒"
                                            else -> "再测一次"
                                        },
                                        enabled = !state.carLifeRunning) {
                                        val surface = selfTestView.value?.holder?.surface
                                        if (surface != null && surface.isValid) {
                                            service?.runDecodeSelfTest(surface) { summary ->
                                                result = UpdateResult("本机自测：解码延迟", summary)
                                            }
                                        } else {
                                            // 第一下先把画面挂出来，surfaceCreated 里会自动开跑。
                                            selfTestArmed = true
                                        }
                                    }
                                    Rule()
                                    Setting(Icons.Outlined.Info, Indigo, "生成诊断报告（实验）",
                                        if (state.carLifeRunning || state.outputRunning || state.connecting) "运行中 · 跳过端口探测" else "权限 / 网络 / 端口自检") {
                                        val svc = service
                                        if (svc == null) {
                                            toast("服务还没就绪，稍后再试")
                                        } else {
                                            Thread {
                                                val text = DiagReport.build(
                                                    this@MainActivity,
                                                    svc.state.value,
                                                    svc.currentVehicle(),
                                                )
                                                runOnUiThread { result = UpdateResult("诊断报告", text) }
                                            }.start()
                                        }
                                    }
                                    Rule()
                                    // 进入本页时重新扫目录：文件在实时增长，记住旧列表会显示过期的大小。
                                    val diagFiles = remember { DiagLog.allFiles() }
                                    val diagCurrent = DiagLog.currentFile() ?: diagFiles.lastOrNull()
                                    Setting(Icons.Outlined.Share, Indigo, "导出诊断日志",
                                        diagSummary(diagFiles), enabled = diagCurrent != null) {
                                        diagCurrent?.let { shareDiagLog(it) }
                                    }
                                    Rule()
                                    Setting(Icons.Outlined.Info, Indigo, "日志文件位置") {
                                        result = UpdateResult("日志文件位置", diagLocation())
                                    }
                                }
                                if (selfTestArmed) {
                                    // 这块就是自测的出图目标：必须是真的 SurfaceView，
                                    // 解码器 configure 时把 Surface 交进去，帧才会上屏。
                                    // 建好就开跑，跑完弹结果；画面留着可以「再测一次」。
                                    AndroidView(
                                        modifier = Modifier.fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 6.dp)
                                            .aspectRatio(16f / 9f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(UiColor(0xFF080F24)),
                                        factory = { context ->
                                            SurfaceView(context).also { view ->
                                                selfTestView.value = view
                                                view.holder.addCallback(object : SurfaceHolder.Callback {
                                                    override fun surfaceCreated(holder: SurfaceHolder) {
                                                        service?.runDecodeSelfTest(holder.surface) { summary ->
                                                            result = UpdateResult("本机自测：解码延迟", summary)
                                                        }
                                                    }

                                                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                                                    override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
                                                })
                                            }
                                        },
                                    )
                                }
                                Group("连接日志") {
                                    if (state.logs.isEmpty()) Text("暂无日志", Modifier.padding(16.dp))
                                    else state.logs.forEach { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                                        style = MaterialTheme.typography.bodySmall) }
                                }
                            }
                            Page.FULLSCREEN -> Unit
                            else -> Unit
                            }
                        }
                    }
                }
            }
        if (directDialog) {
            AlertDialog(
                onDismissRequest = { directDialog = false },
                title = { Text("仪表 IP 直连") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "先让手机连上仪表自己的热点，再填仪表 IP。仪表做热点时它就是手机的默认网关，" +
                                "通常已经替你填好。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            directText,
                            { directText = it },
                            singleLine = true,
                            label = { Text("仪表 IP") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val ip = directText.trim()
                        directDialog = false
                        projection?.connectDirect(ip)
                    }) { Text("连接") }
                },
                dismissButton = { TextButton(onClick = { directDialog = false }) { Text("取消") } },
            )
        }
        result?.let { detail ->
            AlertDialog(
                onDismissRequest = { result = null },
                title = { Text(detail.title) },
                text = {
                    Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        detail.update?.let { Text("Android ${it.version}（${it.build}）", fontWeight = FontWeight.Bold) }
                        Text(detail.message)
                    }
                },
                confirmButton = {
                    val update = detail.update
                    when {
                        update != null && update.build > BuildConfig.VERSION_CODE && update.minSdk <= Build.VERSION.SDK_INT ->
                            TextButton(onClick = {
                                result = null
                                if (update.sha256 == null) {
                                    // 清单没有校验值：不装来路不明的包，退化成打开发布页。
                                    open(update.download)
                                } else {
                                    ApkDownload.start(applicationContext, update)
                                }
                            }) { Text(if (update.sha256 == null) "打开下载链接" else "下载并安装（实验）") }
                        update != null -> TextButton(onClick = { result = null; open(update.release.url) }) { Text("发布详情") }
                        detail.url != null -> TextButton(onClick = { result = null; open(detail.url) }) { Text("打开链接") }
                        else -> TextButton(onClick = { result = null }) { Text("完成") }
                    }
                },
                dismissButton = when {
                    detail.update == null && detail.url == null && detail.message.isNotBlank() -> {
                        { TextButton(onClick = { copyText(detail.title, detail.message); result = null }) { Text("复制") } }
                    }
                    detail.update != null || detail.url != null -> {
                        { TextButton(onClick = { result = null }) { Text("关闭") } }
                    }
                    else -> null
                },
            )
        }
    }

    /** 诊断报告等长文本一键复制：现场没有电脑，复制比截图更好转述。 */
    private fun copyText(label: String, text: String) {
        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
        val copied = runCatching {
            clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
        }.isSuccess
        toast(if (copied) "已复制到剪贴板" else "复制失败")
    }

    private data class UpdateResult(
        val title: String,
        val message: String,
        val update: AndroidUpdates.Update? = null,
        val url: String? = null,
    )

    @Composable
    private fun History(show: (AndroidUpdates.Release) -> Unit) {
        var items by remember { mutableStateOf<List<AndroidUpdates.Release>?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try {
                items = AndroidUpdates.history()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            }
        }
        Group {
            when {
                failed -> Text("加载失败，请稍后重试", Modifier.padding(16.dp))
                items == null -> Text("正在读取 Android 发布…", Modifier.padding(16.dp))
                items.orEmpty().isEmpty() -> Text("暂无 Android 发布记录", Modifier.padding(16.dp))
                else -> items.orEmpty().forEachIndexed { index, release ->
                    if (index > 0) Rule()
                    Setting(Icons.Outlined.DateRange, Blue, release.name) { show(release) }
                }
            }
            Rule()
            Setting(Icons.Outlined.Share, Indigo, "在 GitHub 查看", external = true) { open(AndroidUpdates.REPO + "/releases") }
        }
    }

    /**
     * 仪表做热点时，手机的默认网关就是仪表自己。
     *
     * 取不到（例如 13+ 未授权附近设备、或压根没连 Wi-Fi）就返回空串，让输入框空着由用户手填；
     * `dhcpInfo` 里的地址是小端 int，转换交给 [DirectProbe.dhcpText] 以便单测。
     */
    /**
     * 上次成功直连的仪表地址。
     *
     * 存在的意义：`route` 只活在 [ProjectionService] 的内存里，冷启动后一定是空的，
     * 而「投送 CarLife」按钮在 `connected=false` 时是禁用的——没有这个记住的地址，
     * 用户每次重开都要重新填 IP、连一次、再点投送。填框默认值也用它，省掉手输。
     */
    private fun savedDirectHost(): String? =
        getSharedPreferences(ProjectionService.PREFS_NAME, MODE_PRIVATE).getString(ProjectionService.KEY_DIRECT_HOST, null)
    @Composable
    private fun Home(
        service: ProjectionService, state: ProjectionState, showOutput: () -> Unit, fullScreen: () -> Unit, showLiveSurface: Boolean,
    ) {
        Group {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("本机 CarLife", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        val hostLabel = remember { carLifeHostLabel() }
                        Text(hostLabel, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (state.carLifeRunning) TextButton(onClick = fullScreen) { Text("全屏") }
                }
                Box(
                    Modifier.fillMaxWidth().aspectRatio(state.width.toFloat() / state.height)
                        .clip(RoundedCornerShape(14.dp)).background(UiColor(0xFF080F24)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.carLifeRunning && showLiveSurface) {
                        AndroidView(modifier = Modifier.fillMaxSize(), factory = { PreviewView(it, service, "卡片") })
                    } else {
                        Image(painterResource(R.drawable.carwithin_icon), null,
                            Modifier.size(62.dp).clip(RoundedCornerShape(14.dp)))
                    }
                }
                Text(state.source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(
                    onClick = {
                        if (state.carLifeRunning) service.stopCarLife()
                        else {
                            service.startCarLife(withInstrument = true, canReconnect = hasWifiPermission())
                            // 不再一上来就跳 CarWith 设置页：先给它自己起来的窗口期，
                            // 端口通了就完全不跳（CarWith 常驻时是这样）；没通才兜底跳一次。
                            scheduleHostFallback(service)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text(if (state.carLifeRunning) "停止 CarLife" else "启动本机 CarLife") }
                // 一键连按钮默认隐藏（见 SHOW_ONE_TAP_BUTTON）：主页按用户要求恢复成
                // 「状态 + 启动」两段式。底层 oneTapConnect() 仍在，改常量即可重新露出。
                if (SHOW_ONE_TAP_BUTTON) OneTapButton(service, state)
            }
        }
        Group("输出") {
            Setting(Icons.Outlined.Share, Indigo, "当前输出", state.model.title) { showOutput() }
            if (state.carLifeRunning || state.connected || state.outputRunning) {
                Rule()
                val status = when {
                    state.outputRunning -> "仪表投屏中"
                    state.carLifeRunning -> state.output
                    else -> "仪表已连接"
                }
                Setting(ImageVector.vectorResource(R.drawable.ic_output_screen), Blue, status) { showOutput() }
            }
        }
    }

    /**
     * 「一键连」按钮（一次性测试入口）。
     *
     * 2026-12-01 用户把它从主页隐掉了（[SHOW_ONE_TAP_BUTTON] = false），但**功能不取消**：
     * 这里只是把 [ProjectionService.oneTapConnect] 包成一次点击，逻辑与它显形时一版一致。
     * 留着它的意义是——上车验「不手点投送」这条路时，把常量改 `true` 重新编译就回来了。
     *
     * 走不通的唯一原因是当前 Wi-Fi 不在仪表网段（Android 10 起第三方应用无权静默入网），
     * 所以失败时把两边地址摊开，并直接给一个去连 Wi-Fi 的入口。
     */
    @Composable
    private fun OneTapButton(service: ProjectionService, state: ProjectionState) {
        var oneTapProblem by remember { mutableStateOf<String?>(null) }
        // 连接状态一变就重读：首次连成功后这里要从「未记录」立刻变成实际地址。
        val savedTarget = remember(state.connected, state.outputRunning) { service.savedDirectHost() }
        Button(
            onClick = {
                val problem = service.oneTapConnect()
                oneTapProblem = problem
                // 流程起来了才兜底拉宿主；链路一通会自动切回本页。
                if (problem == null) scheduleHostFallback(service)
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text("一键连", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        Text(
            if (savedTarget != null) "上次仪表：$savedTarget · 点了就连它并推流"
            else "上次仪表：未记录 · 会扫描本机网段自动找",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        oneTapProblem?.let { message ->
            AlertDialog(
                onDismissRequest = { oneTapProblem = null },
                title = { Text("一键连没走通") },
                text = { Text(message) },
                confirmButton = {
                    TextButton(onClick = { oneTapProblem = null; openWifiPanel() }) { Text("去连车机 Wi-Fi") }
                },
                dismissButton = { TextButton(onClick = { oneTapProblem = null }) { Text("知道了") } },
            )
        }
    }

    @Composable
    private fun Output(
        service: ProjectionService,
        state: ProjectionState,
        askDirect: () -> Unit,
        findDirect: () -> Unit,
        scanning: Boolean,
    ) {
        var showModels by remember { mutableStateOf(false) }
        var showFill by remember { mutableStateOf(false) }
        val gateway = remember { gatewayIp() }
        Group("输出设置") {
            Box {
                Setting(Icons.Outlined.Share, Indigo, "当前输出", state.model.title,
                    enabled = !state.connected && !state.connecting) { showModels = true }
                DropdownMenu(showModels, { showModels = false }) {
                    InstrumentModel.entries.forEach { model ->
                        DropdownMenuItem(text = { Text(model.title) }, onClick = {
                            service.selectModel(model)
                            showModels = false
                        })
                    }
                }
            }
            Rule()
            // 兜底开关：画布与仪表比例一时对不齐时，可以放弃等比改用拉伸铺满。
            Box {
                Setting(ImageVector.vectorResource(R.drawable.ic_frame_speed), Indigo, "画面铺满",
                    state.fillMode.title, enabled = !state.outputRunning) { showFill = true }
                DropdownMenu(showFill, { showFill = false }) {
                    FillMode.entries.forEach { mode ->
                        DropdownMenuItem(text = { Text(mode.title) }, onClick = {
                            service.selectFillMode(mode)
                            showFill = false
                        })
                    }
                }
            }
            Rule()
            Setting(Icons.Outlined.CheckCircle, Blue, state.connection)
            // 春风 6.2 寸走的是「仪表热点 + 普通 TCP」：CarWith 开热点时 P2P 必 BUSY，
            // 所以这里给一条绕开 Wi-Fi Direct 的直连入口，填 IP 或让 App 自己在 /24 里找。
            Rule()
            Setting(ImageVector.vectorResource(R.drawable.ic_output_screen), Indigo, "直接输入仪表 IP",
                gateway.ifBlank { null }) { askDirect() }
            Rule()
            Setting(Icons.Outlined.Search, Orange, "自动查找仪表",
                if (scanning) "正在扫描…" else null, enabled = !scanning) { findDirect() }
            if (!state.connected && !state.connecting) {
                Rule()
                Setting(Icons.Outlined.Search, Blue, "扫描仪表", onClick = ::scan)
                state.peers.filter { state.model.matches(it.deviceName) }
                    .sortedBy { it.deviceName.orEmpty() }.forEach { device ->
                        Rule()
                        Setting(ImageVector.vectorResource(R.drawable.ic_output_screen), Indigo, device.deviceName.orEmpty(), device.deviceAddress.orEmpty()) {
                            service.connect(device)
                        }
                    }
            }
            if (state.connected || state.connecting) {
                Rule()
                Setting(Icons.Outlined.Close, Red, "断开仪表", onClick = service::disconnect)
            }
        }
        Group("投屏") {
            Text(state.output, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            Rule()
            if (state.outputRunning) {
                Setting(ImageVector.vectorResource(R.drawable.ic_stop_screen), Red, "停止仪表投屏") { service.pauseOutput() }
            } else {
                // 记得上次直连地址时也允许点：startOutput 会先自动接回去再投送，
                // 免得「仪表未连接」把按钮灰掉、逼用户先手动连一次。
                Setting(Icons.Outlined.PlayArrow, Blue, "投送 CarLife",
                    enabled = state.carLifeRunning && (state.connected || savedDirectHost() != null)) {
                    service.startOutput(false)
                }
                Rule()
                Setting(ImageVector.vectorResource(R.drawable.ic_test_grid), Orange, "动态测试图", enabled = state.connected) { service.startOutput(true) }
            }
        }
        Text(state.fillMode.hint, Modifier.padding(horizontal = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Text("让仪表进入投屏模式，再扫描并选择对应设备。", Modifier.padding(horizontal = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }

    /** 打开系统 Wi-Fi 面板（不是 CarWith 设置页）。Android 10+ 用浮层 Panel，低版本退回 Wi-Fi 设置页。 */
    private fun openWifiPanel() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(android.provider.Settings.Panel.ACTION_WIFI)
        } else {
            Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
        }
        runCatching { startActivity(intent) }.onFailure {
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)) }
        }
    }

    private fun gatewayIp(): String {
        val info = runCatching { wifiManager()?.dhcpInfo }.getOrNull() ?: return ""
        return DirectProbe.dhcpText(info.gateway)
    }

    /** 本机 Wi-Fi 地址（热点场景下与仪表同在 /24），自动查找用它算网段。 */
    private fun localWifiIp(): String {
        val info = runCatching { wifiManager()?.dhcpInfo }.getOrNull() ?: return ""
        return DirectProbe.dhcpText(info.ipAddress)
    }

    private fun wifiManager(): android.net.wifi.WifiManager? =
        applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)

    /**
     * 自动查找仪表：在本机 Wi-Fi 所在 /24 上并发探 10930，命中就自动直连。
     *
     * 现场没有电脑，用户对着仪表屏也不知道 IP 是多少，所以必须有这条「零输入」的路径；
     * 找不到时明确回一句「无应答」，别让人干等。
     */
    private fun findDirect(update: (Boolean) -> Unit) {
        // dhcpInfo 在 Android 13+ 要附近设备权限，拿不到就回落到枚举网卡得到的 Wi-Fi 地址，
        // 否则现场这条「零输入」的路会直接失效。
        val text = localWifiIp().ifBlank { projection?.localWifiAddress().orEmpty() }
        val local = DirectProbe.parseIpv4(text)
        if (local == null) {
            toast("没有拿到本机 Wi-Fi 地址，请先连上仪表热点")
            return
        }
        update(true)
        toast("正在扫描 " + DirectProbe.text(local) + "/24 的 " + DirectProbe.PORT + " …")
        val hit = java.util.concurrent.atomic.AtomicBoolean(false)
        DirectProbe.scan(
            local,
            onFound = { found ->
                hit.set(true)
                runOnUiThread {
                    update(false)
                    toast("找到仪表 $found，正在直连")
                    projection?.connectDirect(found)
                }
            },
            onDone = {
                runOnUiThread {
                    update(false)
                    if (!hit.get()) toast("本网段 " + DirectProbe.PORT + " 无应答，请确认仪表已进入投屏页面")
                }
            },
        )
    }

    /** 「N 个文件 · X KB」副标题：现场同事一眼能看出日志到底有没有写出来。 */
    private fun diagSummary(files: List<java.io.File>): String {
        val bytes = files.sumOf { it.length() }
        val size = if (bytes < 1024L) "$bytes B"
        else String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0)
        return files.size.toString() + " 个文件 · " + size
    }

    /** 「日志文件位置」对话框正文：目录绝对路径 + 可直接复制的 adb 命令。 */
    private fun diagLocation(): String {
        val dir = DiagLog.directoryPath()
            ?: return "诊断日志尚未初始化。请先启动一次 App（或一次 CarLife 会话）后再查看。"
        val name = DiagLog.currentFile()?.name ?: "（当前进程还没有日志文件）"
        return buildString {
            append("日志目录：\n").append(dir).append("\n\n")
            append("本次文件：").append(name).append('\n')
            append("队列丢弃：").append(DiagLog.droppedLines()).append(" 行\n\n")
            append("插上 USB 后在电脑执行：\n")
            append("adb pull ").append(dir).append('/')
        }
    }

    /**
     * 分享当前日志文件（现场唯一能把日志带走的途径，用户手上没有电脑）。
     *
     * 走 FileProvider：日志在 App 私有外部目录里，直接给 `file://` 会被 FileUriExposedException
     * 拒绝，改公共目录又要存储权限——都不如把单个文件只读借给分享目标。
     */
    private fun shareDiagLog(file: java.io.File) {
        // 写盘是异步的，导出前强制刷一次，避免分享出去的是半截文件。
        DiagLog.flushNow()
        val uri = runCatching { FileProvider.getUriForFile(this, "$packageName.fileprovider", file) }
            .getOrElse { failure ->
                toast("日志文件不可分享：" + (failure.message ?: "未知原因"))
                return
            }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            // 部分系统只从 ClipData 继承读权限，两处都设最稳妥。
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(send, "导出诊断日志")) }
            .onFailure { toast("没有可用的分享应用") }
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun open(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
            .onFailure { android.widget.Toast.makeText(this, "找不到可打开此链接的应用", android.widget.Toast.LENGTH_SHORT).show() }
    }


    private fun hasWifiPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES
        else Manifest.permission.ACCESS_FINE_LOCATION
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun scan() {
        if (hasWifiPermission()) projection?.scan()
        else permissions.launch(
            if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        if (bound) unbindService(connection)
        super.onDestroy()
    }

    /**
     * 宿主兜底：先给 CarWith 6 秒自己起来的窗口期，七通道没通才跳它的设置页。
     *
     * 为什么不能做到「完全不跳」：实测 CarWith 不常驻（进程不在、7240/8240/9340 无人监听），
     * 而它唯一对我们导出的入口就是设置页——`CarlifeDialogActivity` 直接 start 会抛
     * SecurityException（未导出）。所以「不跳」只在 CarWith 已经被保活的情况下成立，
     * 这种情况下本函数根本不会触发跳转。
     *
     * 跳转之后不再把用户丢在设置页：每 2 秒查一次七通道，一旦连通就自动切回本 App
     * （最多等 40 秒）。没连通就不打扰——那时用户还需要在 CarWith 页里操作。
     */
    private fun scheduleHostFallback(service: ProjectionService) {
        ui.removeCallbacksAndMessages(null)
        ui.postDelayed({
            if (service.carLifeLinked()) return@postDelayed
            // 跳之前先说一声：没仪表时用户会被带到 CarWith 页，没有提示会像「App 乱跳」。
            toast("CarWith 还没起来，正在唤起它…")
            openCarPlus(this, service)
            watchHostReady(service, 0)
        }, HOST_WAIT_MS)
    }

    private fun watchHostReady(service: ProjectionService, waited: Int) {
        if (waited >= HOST_WATCH_MAX_MS) return
        ui.postDelayed({
            if (service.carLifeLinked()) bringSelfToFront()
            else watchHostReady(service, waited + HOST_POLL_MS.toInt())
        }, HOST_POLL_MS)
    }

    private fun bringSelfToFront() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
    }

    /**
     * 拉起本机 CarLife 宿主：按 [CarLifeHosts.candidates] 顺序探测，第一个能起来的就停。
     *
     * 每个候选的流程是「先试 action + 明确组件（如果声明了 action）→ 再试明确组件 →
     * 最后退回 getLaunchIntentForPackage」，每一步都写进诊断日志（包是否可见 / 用哪个入口 /
     * launch intent 是否存在 / startActivity 是否成功及其异常类型），全失败时给可操作提示。
     * OPPO Car+ 仍是第一优先级，原有行为不变。
     *
     * 为什么不能只靠 launch intent：小米机型上的 `com.baidu.carlife.xiaomi` 把入口 Activity 的
     * intent-filter action 写成了 `android.intent.action.fake.SEND`，`getLaunchIntentForPackage`
     * 必然返回 null，只有 ComponentName 直启才能拉起（2026-12-01 实机验证）。
     *
     * 为什么要带 action：小米 CarWith（`com.miui.carlink`）没有 launcher 入口，只导出设置页
     * `UCarScreenSettingsActivity`；带 `miui.intent.action.UCAR_APP_SETTINGS` 才能落在一级设置页，
     * 用户才能从那里进入「CarLife 连接 → 无线连接」。直接把百度 `CarlifeActivity` 拉起来
     * 只会停在欢迎页，虚拟屏/投屏 Surface 不会创建，握手过了也拿不到画面。
     */
    private fun openCarPlus(activity: Activity, service: ProjectionService) {
        // 现场只能靠文件日志复盘，而「拉起宿主」是失败率最高的一步：失败/异常额外打一条 HOST 行，
        // 事后 grep HOST 就能看出卡在哪个候选上（成功路径已由 record 写进文件，不重复打）。
        fun hostFailure(message: String) {
            service.record(message)
            DiagLog.log("HOST", message)
        }
        val present = ArrayList<CarLifeHost>()
        for (host in CarLifeHosts.candidates) {
            val visible = runCatching { packageManager.getPackageInfo(host.pkg, 0) }.isSuccess
            if (!visible) {
                hostFailure("CarLife 宿主：${host.pkg} 未安装或不可见（Android 11+ 需 <queries> 声明）")
                continue
            }
            present += host
            val component = host.activity
            if (component != null && host.action != null) {
                val intent = Intent(host.action).setComponent(ComponentName(host.pkg, component))
                val actionAttempt = runCatching { activity.startActivity(intent) }
                actionAttempt.exceptionOrNull()?.let { e ->
                    hostFailure("CarLife 宿主：${CarLifeHosts.describe(host)} action + 组件启动失败：" +
                        "${e.javaClass.simpleName}: ${e.message}")
                }
                service.record("CarLife 宿主：${CarLifeHosts.describe(host)} action + 组件 → " +
                    if (actionAttempt.isSuccess) "成功" else "失败")
                if (actionAttempt.isSuccess) {
                    service.record("已打开 ${host.label}，请在设置页进入「CarLife 连接 → 无线连接」")
                    return
                }
            }
            if (component != null) {
                val direct = runCatching {
                    activity.startActivity(Intent().setComponent(ComponentName(host.pkg, component)))
                }
                direct.exceptionOrNull()?.let { e ->
                    hostFailure("CarLife 宿主：${CarLifeHosts.describe(host)} 直接组件启动失败：" +
                        "${e.javaClass.simpleName}: ${e.message}")
                }
                service.record("CarLife 宿主：${CarLifeHosts.describe(host)} 直接组件 → " +
                    if (direct.isSuccess) "成功" else "失败")
                if (direct.isSuccess) {
                    service.record("已打开 ${host.label}（直接组件 $component），请在其界面等待连接")
                    return
                }
            } else {
                service.record("CarLife 宿主：${CarLifeHosts.describe(host)} 无入口组件声明，改用 launch intent")
            }
            val launch = runCatching { packageManager.getLaunchIntentForPackage(host.pkg) }.getOrNull()
            if (launch == null) {
                hostFailure("CarLife 宿主：${host.label} 取不到 launch intent（包不可见、被禁用或没有启动入口）")
                continue
            }
            val opened = runCatching { activity.startActivity(launch) }.isSuccess
            if (opened) service.record("CarLife 宿主：${host.label} launch intent → 成功")
            else hostFailure("CarLife 宿主：${host.label} launch intent → 失败")
            if (opened) {
                service.record("已打开 ${host.label}，请在其中进入 CarLife 连接界面")
                return
            }
        }
        hostFailure(CarLifeHosts.failureHint(present))
    }

    /** 首页副标题显示当前探测到的本机 CarLife 宿主；找不到时给出中性文案。 */
    private fun carLifeHostLabel(): String = CarLifeHosts.candidates
        .firstOrNull { runCatching { packageManager.getPackageInfo(it.pkg, 0) }.isSuccess }
        ?.label ?: "未找到车联组件"
}

private class PreviewView(
    context: Context,
    private val service: ProjectionService,
    /** 「全屏」/「卡片」：同一个 View 类被两处布局复用，日志里不带这个就分不清是谁在裁切。 */
    private val mode: String,
) : SurfaceView(context), SurfaceHolder.Callback {
    private var surface: android.view.Surface? = null
    private var dragging = false
    private var lastX = 0f
    private var lastY = 0f
    /** 上次记录过的「框/可见/画布」三元组，避免每次布局都刷一行日志。 */
    private var loggedGeometry: String? = null

    init {
        holder.addCallback(this)
        contentDescription = "CarLife 画面与触控区域"
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surface = holder.surface
        service.attachPreview(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        cancelTouch()
        surface?.let(service::detachPreview)
        surface = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        reportGeometry()
    }

    /**
     * 自检并记录「预览框尺寸 / 实际可见尺寸 / 协商画布」三者的关系。
     *
     * 为什么要这条日志：`send()` 用**本 View 的宽高**做归一化，`ProjectionService.touch()`
     * 再用**协商画布**乘回去，所以框比例一旦和画布比例不一致，触摸落点就整体偏移；
     * 框一旦比父容器大（旧版 `fillMaxWidth()+aspectRatio` 在横屏就是 460dp 塞进 411dp），
     * 上下会被裁掉而不是被缩放——这两种错都很难靠肉眼看出来，只能靠日志。
     *
     * 只在「框/可见/画布」任一项变化时打一行，不随每次布局刷屏。
     */
    internal fun reportGeometry() {
        val frameWidth = width
        val frameHeight = height
        if (frameWidth <= 0 || frameHeight <= 0) return
        val canvas = service.state.value
        if (canvas.width <= 0 || canvas.height <= 0) return
        val visible = android.graphics.Rect()
        getGlobalVisibleRect(visible)
        // 窗口尺寸用来区分「框比窗口大」（布局 bug）和「框没超窗口、只是被滚动容器裁掉」。
        val windowView = rootView as? android.view.View
        val windowWidth = windowView?.width ?: 0
        val windowHeight = windowView?.height ?: 0
        val key = frameWidth.toString() + "x" + frameHeight + "|" + visible.width() + "x" +
            visible.height() + "|" + canvas.width + "x" + canvas.height + "|" +
            windowWidth + "x" + windowHeight
        if (key == loggedGeometry) return
        loggedGeometry = key
        val frameRatio = frameWidth.toFloat() / frameHeight
        val canvasRatio = canvas.width.toFloat() / canvas.height
        val drift = Math.round((frameRatio / canvasRatio - 1f) * 100f)
        val clipped = visible.height() < frameHeight || visible.width() < frameWidth
        DiagLog.log(
            "UI",
            "预览框=" + frameWidth + "x" + frameHeight +
                " 可见=" + visible.width() + "x" + visible.height() +
                " 画布=" + canvas.width + "x" + canvas.height +
                " 比例差=" + drift + "%" +
                " 模式=" + mode +
                " 窗口=" + windowWidth + "x" + windowHeight +
                if (clipped) " 被裁切：触摸落点与肉眼位置会不一致" else "",
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = send(event, MotionEvent.ACTION_DOWN)
                if (dragging) parent.requestDisallowInterceptTouchEvent(true)
                return dragging
            }
            MotionEvent.ACTION_MOVE -> if (dragging) send(event, MotionEvent.ACTION_MOVE)
            MotionEvent.ACTION_UP -> {
                if (!dragging) return false
                send(event, MotionEvent.ACTION_UP)
                dragging = false
                parent.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelTouch()
                return true
            }
        }
        return dragging
    }

    override fun performClick(): Boolean = super.performClick()

    private fun send(event: MotionEvent, action: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        lastX = (event.x / width).coerceIn(0f, 1f)
        lastY = (event.y / height).coerceIn(0f, 1f)
        return service.touch(action, lastX, lastY)
    }

    private fun cancelTouch() {
        if (dragging) {
            service.touch(MotionEvent.ACTION_UP, lastX, lastY)
            parent?.requestDisallowInterceptTouchEvent(false)
            dragging = false
        }
    }
}
