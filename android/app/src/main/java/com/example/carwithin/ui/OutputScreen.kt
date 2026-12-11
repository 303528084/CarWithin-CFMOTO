package com.example.carwithin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carwithin.FillMode
import com.example.carwithin.InstrumentModel
import com.example.carwithin.ProjectionState
import com.example.carwithin.R
import android.net.wifi.p2p.WifiP2pDevice

/**
 * 仪表投屏页：先选「怎么连」，再给手动兜底和投屏动作。
 *
 * 连接方式做成页签（细下划线），其余沿用设置页的白卡分组与发丝分隔线，
 * 保证两页是同一套手感。
 */
@Composable
internal fun OutputScreen(
    state: ProjectionState,
    scanning: Boolean,
    gateway: String,
    connectMode: String,
    onSelectMode: (String) -> Unit,
    onSelectModel: (InstrumentModel) -> Unit,
    onSelectFill: (FillMode) -> Unit,
    onAskDirect: () -> Unit,
    onFindDirect: () -> Unit,
    onScan: () -> Unit,
    onConnect: (WifiP2pDevice) -> Unit,
    onDisconnect: () -> Unit,
    onStartOutput: () -> Unit,
    onTestPattern: () -> Unit,
) {
    var showModels by remember { mutableStateOf(false) }
    var showFill by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(30.dp)) {
        ModeTabs(connectMode, onSelectMode)

        Group("连接与画面") {
            Box {
                Setting(
                    ImageVector.vectorResource(R.drawable.ic_output_screen), Blue, "当前输出",
                    state.model.title + " · " + state.width + " × " + state.height,
                    enabled = !state.connected && !state.connecting,
                ) { showModels = true }
                DropdownMenu(showModels, { showModels = false }) {
                    InstrumentModel.entries.forEach { model ->
                        DropdownMenuItem(text = { Text(model.title) }, onClick = {
                            onSelectModel(model)
                            showModels = false
                        })
                    }
                }
            }
            Rule()
            Box {
                Setting(
                    ImageVector.vectorResource(R.drawable.ic_frame_speed), Indigo, "画面铺满",
                    "等比留边 / 拉伸铺满", enabled = !state.outputRunning,
                ) { showFill = true }
                DropdownMenu(showFill, { showFill = false }) {
                    FillMode.entries.forEach { mode ->
                        DropdownMenuItem(text = { Text(mode.title) }, onClick = {
                            onSelectFill(mode)
                            showFill = false
                        })
                    }
                }
            }
            Rule()
            Setting(
                Icons.Outlined.CheckCircle,
                if (state.connected) Indigo else Orange,
                state.connection,
                if (state.connected) "链路已建立" else "先让仪表进入投屏页",
                trailing = {
                    if (state.connected) StatusPill("已连接", PillTone.OK)
                    else StatusPill("待连接", PillTone.WARN)
                },
            )
        }

        Group("手动连接") {
            Setting(
                Icons.Outlined.Share, Blue, "直接输入仪表 IP",
                if (gateway.isBlank()) "热点没有网关时手填" else "当前网段 $gateway",
            ) { onAskDirect() }
            Rule()
            Setting(
                Icons.Outlined.Search, Orange, "自动查找仪表",
                "扫描本机 /24 的 10930", enabled = !scanning,
            ) { onFindDirect() }
            Rule()
            Setting(Icons.Outlined.Search, Indigo, "扫描仪表", "Wi-Fi Direct 设备", onClick = onScan)
            if (!state.connected && !state.connecting) {
                state.peers.filter { state.model.matches(it.deviceName) }
                    .sortedBy { it.deviceName.orEmpty() }.forEach { device ->
                        Rule()
                        Setting(
                            ImageVector.vectorResource(R.drawable.ic_output_screen), Indigo,
                            device.deviceName.orEmpty(), device.deviceAddress.orEmpty(),
                        ) { onConnect(device) }
                    }
            }
            if (state.connected || state.connecting) {
                Rule()
                Setting(Icons.Outlined.Close, Red, "断开仪表") { onDisconnect() }
            }
        }

        Group("投屏") {
            Setting(
                ImageVector.vectorResource(R.drawable.ic_output_screen), Indigo, "投送 CarLife",
                "需要先启动本机 CarLife", enabled = !state.outputRunning,
            ) { onStartOutput() }
            Rule()
            Setting(
                ImageVector.vectorResource(R.drawable.ic_test_grid), Orange, "动态测试图",
                "验证仪表能否出图",
            ) { onTestPattern() }
        }
    }
}

/** 连接方式页签：选中项用一条渐变下划线，整行压一条发丝线收口。 */
@Composable
private fun ModeTabs(connectMode: String, onSelectMode: (String) -> Unit) {
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            ModeTab("仪表热点", connectMode == "HOTSPOT") { onSelectMode("HOTSPOT") }
            ModeTab("WLAN 直连", connectMode == "P2P") { onSelectMode("P2P") }
        }
        HorizontalDivider(
            modifier = Modifier.padding(top = 10.dp),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

@Composable
private fun ModeTab(text: String, selected: Boolean, onClick: () -> Unit) {
    var textWidth by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    Column(Modifier.clickable(onClick = onClick).padding(top = 4.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.5.sp),
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.onGloballyPositioned {
                textWidth = with(density) { it.size.width.toDp() }
            },
        )
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.width(textWidth).height(2.dp).background(
                if (selected) Brush.horizontalGradient(listOf(Color(0xFF34D9A8), Color(0xFF0FA8C8)))
                else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)),
                RoundedCornerShape(2.dp),
            ),
        )
    }
}