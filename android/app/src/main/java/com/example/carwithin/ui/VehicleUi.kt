package com.example.carwithin.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.carwithin.ProjectionService
import com.example.carwithin.ScanActivity
import com.example.carwithin.Vehicle
import com.example.carwithin.VehicleStore
import com.example.carwithin.WifiBikeLink

/**
 * 设置页「车辆」分组：当前车辆、连接方式、扫码连车、车辆切换与删除。
 *
 * 车辆列表每次动作后 bump 一次 [refresh]，避免为了一个设置页引 Flow；
 * 服务侧只改 `vehicle` 字段，UI 通过这个方法主动重读。
 *
 * 扫码入口也在这里自己拉起 [ScanActivity]：二维码解析成车辆、落库、再按热点模式连接，
 * 全部是车库能力的一部分，宿主页面不需要知道任何细节。
 */
@Composable
internal fun VehicleSection(
    service: ProjectionService,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    var picker by remember { mutableStateOf(false) }
    var modeDialog by remember { mutableStateOf(false) }
    var manualDialog by remember { mutableStateOf(false) }
    var manualSsid by remember { mutableStateOf("") }
    var manualPassword by remember { mutableStateOf("") }
    var manualHost by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Vehicle?>(null) }
    var renameText by remember { mutableStateOf("") }
    val vehicle = remember(refresh) { service.currentVehicle() }
    val mode = remember(refresh) { service.connectMode() }
    val scanHost = LocalContext.current as? Activity
    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val qr = ScanActivity.read(result.data) ?: return@rememberLauncherForActivityResult
        val saved = service.applyScannedVehicle(qr)
        refresh++
        onMessage("已记录车辆：" + saved.displayName)
        service.connectHotspotVehicle(saved) { message -> if (message != null) onMessage(message) }
    }

    Group("车辆（实验）") {
        Setting(Icons.Outlined.Settings, Indigo, "当前车辆", vehicle?.displayName ?: "未创建", enabled = true) {
            picker = true
        }
        Rule()
        Setting(Icons.Outlined.Search, Blue, "扫码连接车辆（实验）", "读仪表二维码，自动填热点与 IP") {
            val host = scanHost
            if (host == null) {
                onMessage("当前页面拿不到 Activity，扫码不可用")
            } else {
                host.startActivity(android.content.Intent(host, ScanActivity::class.java))
            }
        }
        Rule()
        Setting(Icons.Outlined.Settings, Indigo, "手动填写热点", "二维码扫不出时用；填完即可连接") {
            manualDialog = true
        }
        Rule()
        Setting(Icons.Outlined.Settings, Orange, "连接方式（实验）",
            if (mode == "HOTSPOT") "仪表热点（自动加入）" else "WLAN 直连（P2P）") {
            modeDialog = true
        }
        vehicle?.let { current ->
            if (current.ssid.isNotBlank()) {
                Rule()
                Setting(Icons.Outlined.Settings, Indigo, "仪表热点", current.ssid)
            }
            if (current.host.isNotBlank()) {
                Rule()
                Setting(Icons.Outlined.Settings, Indigo, "仪表 IP", current.host)
            }
        }
        Text(
            "春风 6.2 寸走「仪表热点」：扫码后手机自动加入热点；九号等车型保持 WLAN 直连。",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (manualDialog) {
        AlertDialog(
            onDismissRequest = { manualDialog = false },
            title = { Text("手动填写热点") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = manualSsid,
                        onValueChange = { manualSsid = it },
                        label = { Text("热点名（SSID）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = manualPassword,
                        onValueChange = { manualPassword = it },
                        label = { Text("热点密码（可空）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = manualHost,
                        onValueChange = { manualHost = it },
                        label = { Text("仪表 IP（可空，自动发现）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "填完保存会立刻按热点模式尝试连接；地址留空则扫描本网段 10930。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (manualSsid.isBlank()) {
                        onMessage("热点名不能为空")
                        return@TextButton
                    }
                    val problem = WifiBikeLink.validate(manualSsid, manualPassword)
                    if (problem != null) {
                        onMessage(problem)
                        return@TextButton
                    }
                    val saved = service.applyManualHotspot(manualSsid, manualPassword, manualHost)
                    refresh++
                    manualDialog = false
                    service.connectHotspotVehicle(saved) { message -> if (message != null) onMessage(message) }
                }) { Text("保存并连接") }
            },
            dismissButton = { TextButton(onClick = { manualDialog = false }) { Text("取消") } },
        )
    }

    renaming?.let { target ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("车辆改名") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        label = { Text("名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "留空会显示热点地址或「我的车」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    service.renameVehicle(target.id, renameText)
                    refresh++
                    renaming = null
                    onMessage("已改名")
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } },
        )
    }

    if (picker) {
        val vehicles = remember(refresh) { VehicleStore.load(context) }
        AlertDialog(
            onDismissRequest = { picker = false },
            title = { Text("选择车辆") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    vehicles.forEach { item ->
                        val active = item.id == vehicle?.id
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    service.switchVehicle(item.id)
                                    refresh++
                                    picker = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(item.displayName, style = MaterialTheme.typography.bodyMedium)
                                Text(item.summary, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (active) Text("当前", style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary)
                            TextButton(onClick = {
                                renaming = item
                                renameText = item.name
                            }) { Text("改名") }
                            if (vehicles.size > 1 && !active) {
                                TextButton(onClick = {
                                    VehicleStore.delete(context, item.id)
                                    refresh++
                                    onMessage("已删除车辆：" + item.displayName)
                                }) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "删除")
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val created = VehicleStore.create(context, service.currentVehicle()?.model.orEmpty(), 20)
                    service.switchVehicle(created.id)
                    refresh++
                    picker = false
                }) { Text("新增车辆") }
            },
            dismissButton = { TextButton(onClick = { picker = false }) { Text("关闭") } },
        )
    }

    if (modeDialog) {
        val modes = listOf(
            "P2P" to "WLAN 直连（P2P）",
            "HOTSPOT" to "仪表热点（自动加入）",
        )
        AlertDialog(
            onDismissRequest = { modeDialog = false },
            title = { Text("连接方式") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    modes.forEach { (key, label) ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    service.selectConnectMode(key)
                                    refresh++
                                    modeDialog = false
                                }
                                .padding(vertical = 8.dp),
                        ) {
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            if (key == mode) Text("当前", style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Text(
                        "春风 6.2 的 Wi-Fi Direct 会被 CarWith 的热点占用，必须用热点模式；" +
                            "九号等 Wi-Fi Direct 车型用直连。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { modeDialog = false }) { Text("关闭") } },
        )
    }
}
