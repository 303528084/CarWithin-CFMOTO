package com.example.carwithin.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carwithin.ProjectionState

/** 首页三种排版，用来对比「仪表屏合并」的三种取舍。 */
enum class HomeLayout(val title: String) {
    MERGED("合并版（当前）"),
    BIG_RING("大环 + 只留状态"),
    READOUT_BELOW("读数移回页面底部"),
}

/**
 * 首页：一块「仪表屏」讲清现在是什么状态、下一步点哪里。
 *
 * 预览与状态环合并成同一块屏（屏角标分辨率与状态、屏底一行读数），页面只剩屏、按钮、
 * 说明三段。投屏中时屏上直接铺实时画面，环让位，避免挡住画面。
 */
@Composable
internal fun HomeScreen(
    state: ProjectionState,
    hostLabel: String,
    audioOn: Boolean,
    onStartStop: () -> Unit,
    onFullScreen: () -> Unit,
    onOutput: () -> Unit,
    showLiveSurface: Boolean,
    preview: @Composable () -> Unit,
    layout: HomeLayout = HomeLayout.MERGED,
) {
    val live = state.carLifeRunning
    val width = if (state.width > 0) state.width else 1024
    val height = if (state.height > 0) state.height else 516
    val bigRing = layout == HomeLayout.BIG_RING
    val readoutBelow = layout == HomeLayout.READOUT_BELOW

    val hud: @Composable () -> Unit = {
        if (live) {
            HudItem("帧率", "${state.fps} FPS", accent = true)
            HudItem("音频", "手机播放")
        } else {
            HudItem("输出", state.model.title, onClick = onOutput)
            HudItem("音频", if (audioOn) "开" else "关")
        }
    }

    Column(Modifier.fillMaxSize()) {
        MonitorPanel(
            live = live,
            resolution = "$width × $height",
            mode = if (live) "LIVE" else "STANDBY",
            showResolution = !bigRing,
            hud = if (readoutBelow) null else hud,
            modifier = Modifier.weight(1f),
        ) {
            if (live) {
                if (showLiveSurface) {
                    preview()
                } else {
                    Text(
                        "实时画面 · $width × $height",
                        modifier = Modifier.align(Alignment.Center),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF5E6B63),
                    )
                }
            } else {
                IdleHero(
                    hostLabel = hostLabel,
                    connected = state.connected,
                    ringSize = if (bigRing) 244.dp else 206.dp,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 20.dp),
                )
            }
        }

        if (readoutBelow) {
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp, start = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(26.dp),
            ) { hud() }
        }

        Spacer(Modifier.height(16.dp))

        if (live) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostAction("全屏预览", onFullScreen, Modifier.weight(1f))
                GhostAction("停止投屏", onStartStop, Modifier.weight(1f), danger = true)
            }
        } else {
            PrimaryAction("启动本机 CarLife", onStartStop)
        }

        Spacer(Modifier.height(10.dp))
        Text(
            if (live) "仪表热点 · 无外网" else "本机回环 · 不经外网",
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
            color = Color(0xFF6B7A72),
        )
    }
}

/** 待机环 + 标题 + 说明 + 两个状态点。 */
@Composable
private fun IdleHero(
    hostLabel: String,
    connected: Boolean,
    ringSize: Dp,
    modifier: Modifier = Modifier,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        GaugeRing(live = false, label = "待机", caption = "STANDBY", ringSize = ringSize)
        Spacer(Modifier.height(4.dp))
        Text("本机 CarLife", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "$hostLabel\n点下方按钮开始接管画面",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            StatusPill("发送端就绪", PillTone.OK)
            if (connected) StatusPill("仪表已连接", PillTone.OK)
            else StatusPill("仪表未连接", PillTone.WARN)
        }
    }
}

/**
 * 仪表屏：浅色屏面 + 细网格 + 屏角标签 + 可选屏底读数。
 * [content] 画在屏中央（待机环或实时画面），[hud] 为 null 时不留读数条。
 */
@Composable
private fun MonitorPanel(
    live: Boolean,
    resolution: String,
    mode: String,
    showResolution: Boolean,
    hud: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier.fillMaxWidth().clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFFEAF0EB), Color(0xFFE1E9E4))))
            .border(1.dp, Color(0x0F12211C), shape),
    ) {
        ScreenGrid()
        content()

        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showResolution) ScreenTag(resolution, live = live) else Spacer(Modifier.size(1.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(color = Color.White.copy(alpha = if (live) .9f else .6f), shape = CircleShape) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Canvas(Modifier.size(6.dp)) { drawCircle(Color(0xFF0B7A5C)) }
                        Text(
                            mode,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, letterSpacing = 1.sp),
                            color = Color(0xFF0B7A5C),
                        )
                    }
                }
            }
        }

        if (hud != null) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(if (live) Color.White.copy(alpha = .92f) else Color.Transparent)
                    .padding(horizontal = 18.dp, vertical = 13.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x1212211C)))
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { hud() }
            }
        }
    }
}

@Composable
private fun ScreenTag(text: String, live: Boolean) {
    Surface(color = Color.White.copy(alpha = if (live) .9f else .55f), shape = CircleShape) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, letterSpacing = 0.6.sp),
            color = Color(0xFF5E6B63),
        )
    }
}

/** 屏面细网格：极淡，只提供「这是一块屏」的暗示。 */
@Composable
private fun ScreenGrid() {
    Canvas(Modifier.fillMaxSize()) {
        val step = 30.dp.toPx()
        val paint = Color(0x0C12211C)
        var x = 0f
        while (x <= size.width) {
            drawLine(paint, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
            x += step
        }
        var y = 0f
        while (y <= size.height) {
            drawLine(paint, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            y += step
        }
    }
}

/** 屏底读数：灰色标签 + 深色数值，可点的一项带箭头。 */
@Composable
private fun HudItem(label: String, value: String, accent: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
            color = Color(0xFF63706A),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
            color = if (accent) Color(0xFF0B7A5C) else MaterialTheme.colorScheme.onSurface,
        )
        if (onClick != null) {
            Text("›", style = MaterialTheme.typography.bodySmall, color = Color(0xFFBFCAC2))
        }
    }
}