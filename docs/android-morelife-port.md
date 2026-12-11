# Android 移植 MoreLife 外围能力（2026-12）

> 状态：**A–E 已实现（2026-12-03），待实车验证**。基线 `1.1.2 (5)`，分支 `main`。
> 事实来源：本次对 MoreLife（MIT，`Lw-erpang/MoreLife`，克隆于 `D:\tools\android-tmp\MoreLife`）与
> 本仓库 `android/` 的只读探索。对比结论见第 0 节，实施按第 1–5 阶段执行。

## 0. 为什么只搬外围能力

两个项目同目标（小米 CarWith → 春风 PXC 仪表）但路线不同：

| | MoreLife | 本分支 |
| --- | --- | --- |
| CarLife 协议 | 3.0 明文、主动关加密；只读 cmd/video/media/tts 四路 | 1.4 + 身份挑战 + RSA/AES，七通道全读 |
| 仪表侧 | 仅春风 PXC，10920/21/22 + 10930 | PXC + UDP/KCP/JPEG/台铃，6 个车型 Profile + Wi-Fi Direct |
| 外围 | 音频、扫码、自动入网、多车、诊断报告、应用内更新、截图、直通/转码 | 检查更新（跳浏览器）、单文件日志分享、全屏预览 |

结论：**搬外围产品能力，不搬 CarLife/PXC 协议栈**（其协议栈是退化的：明文、VR/DATA 连而不读）。
直通模式（源尺寸 ≈ 仪表画布时不解码不重编码）只作独立分支 spike，不进本期。

## 1. 阶段划分

| 阶段 | 内容 | 工作量 | 风险 | 外部可见变化 |
| --- | --- | --- | --- | --- |
| A | 结构整备 + 音频准入实验 + 依赖预热 | 0.5–1 天 | 低 | 无 |
| B | 音频回手机 | 1.5–2 天 | 中 | 投屏时手机出声；设置页「音频」组 |
| C | 车辆数据模型 + 旧配置迁移 | 1–1.5 天 | 中 | 无 |
| D | 扫码 + 自动入网 + 车辆切换 UI | 2–2.5 天 | 中 | 扫码连车；连接方式可选；车辆列表 |
| E | 诊断报告 + 应用内更新 | 1–1.5 天 | 低 | 一键诊断报告；应用内下载安装 |

既定决策：

1. 顺序 A→B→C→D→E，音频先。
2. 引入 CameraX/ML Kit 后 `abiFilters` = `arm64-v8a` + `armeabi-v7a`（保留 32 位用户，去掉 x86 系列）。
3. 音频焦点：`AUDIOFOCUS_GAIN`，失焦只降音量不 `pause()`。
4. 本文件即规格，后续阶段按此派发与回溯。

## 2. 阶段 A：结构整备 + 准入实验

- 结构整备（纯搬家、零行为变化）：把 `MainActivity.kt` 的 `Group/Rule/Setting` 与配色常量移到
  `ui/SettingsUi.kt`；`PreviewView` 移到 `ui/PreviewView.kt`。`MainActivity.kt` 1277 → 约 1120 行。
- 音频准入实验（**不改线上字节行为**）：在 `CarLifeLink` 的 `MEDIA` 分支做三种打点——包计数/长度、
  12 字节头时间戳、解密成功/失败与首包 hex。实车跑一次，回答：
  ① 有没有媒体包；② 是否加密；③ 包大小/频率。判定表：
  - 有包且可解密 → 进入阶段 B；
  - 有包但解密失败 → 先核对是否与 VIDEO 同密钥，再决定；
  - 没包 → 在 `FEATURES` 里对照试 `MEDIA_LYRIC_SUPPORT=1` / `CONNECT_TYPE=5`，仍无包则 B 暂停并回报。
- 依赖预热：`android/gradle/libs.versions.toml` 加 CameraX 1.4.2、ML Kit barcode 17.3.0；
  并加 `abiFilters = arm64-v8a + armeabi-v7a`（保留 32 位用户）。
- **实验结论尚未回填**：需要在实车跑一次后，把「有没有媒体包/是否加密」写进本节，再决定是否调整。

验收：`MainActivity.kt` 行数下降、行为不变；172 条测试 + `assembleDebug` 绿；实验日志能回答三问。

## 3. 阶段 B：音频回手机

外部变化：投屏时手机出声（外放或蓝牙），Android 10+；设置页新增「音频」组（开关/强制扬声器/
试听 2 秒）；诊断日志有音频统计。默认开、跟随系统路由（Android 10 以下强制关，见验收）。

改动：

- 新增 `audio/AudioFormatHint.kt`（纯函数）、`audio/AudioOut.kt`（PCM/AAC 调度、AudioTrack、闭锁）、
  `audio/AudioRoute.kt`（设备/焦点/真实出口）、`audio/AudioDecoder.kt`（AAC/ADTS），文件头保留
  `Portions derived from MoreLife (c) 2026, MIT`。
- `CarLifeLink.Callback` 加 `onMediaData(byte[], long)`；`MEDIA` 分支解密后回调；其它通道与字节行为不动。
- `ProjectionService`：会话内持 `AudioOut`；`onMediaData` 独立无锁入口；写入阻塞超过 3s 即判定失败并
  停止接管；`startForeground` 显式带 `specialUse|mediaPlayback`（29–33 只带 mediaPlayback）。
- 新增 `CarWithinApp`（Application）：进程级 `setAllowedCapturePolicy(ALLOW_CAPTURE_BY_NONE)`（API 29+ 守卫）。
- 日志走 `CarLifeLogGate` 节流。
- 测试：`AudioFormatHintTest`（10 例）。

验收：实车有声；锁屏/后台不断声；来电话/音乐只压低不中断；试听能响；关开关回现状；门禁绿。
回退：音频开关默认关即完全回退（Android 10 以下强制关）。

## 4. 阶段 C：车辆数据模型 + 迁移

外部可见变化：无。

- 新增 `Vehicles.kt`：`Vehicle{id,name,model,ssid,password,host,targetName,targetMac,fps,audioEnabled,
  speakerOnly,bindToBike}`，JSON 存 SharedPreferences，另存 active id。
- 迁移：`projection` 的 `model/fill_mode/fps/direct_host/target_name_<model>/target_mac_<model>`
  收进第一辆车；**旧键保留只读回退**，写入走新结构；`direct_host` 按当前车型归属。
- 密码备份排除：`data_extraction_rules.xml` / `backup_rules.xml` 排除车辆 prefs。
- 纯函数抽出：JSON 编解码、迁移、扫码落车决策，供 JVM 测试。
- 测试：六种车型各一条迁移用例。

验收：升级安装后旧配置不丢、仍能直连；切车参数正确；门禁绿。

## 5. 阶段 D：扫码 + 自动入网 + 车辆切换

外部变化：首页/输出页出现「扫码连接车辆（实验）」；扫仪表二维码自动填 SSID/密码/IP 并自动入热点、
直连出图；同 SSID 复用已有车；设置页车辆列表（新增/切换/删除/改名）；连接方式可选
「WLAN 直连 / 仪表热点」，春风 6.2 默认热点模式，其它车型默认直连。

- 新增 `QrVehicle.kt`（标准 `WIFI:`、春风老式 `?Wifi=SSID#密码#MAC`、JSON、query、Base64、裸
  `SSID,密码`；认不出返回 null，不猜）、`ScanActivity`（CameraX + ML Kit，相册/粘贴兜底）、
  `WifiBikeLink`（WifiNetworkSpecifier，复用已连、扫描不到不 request、1/2/4/8/15s 退避，最多 15 次，
  `release()` 后重试立即失效）、`HotspotConnector`（加入热点 → 直连/扫 10930）。
- `ProjectionService`：`Route` 携带 `WifiBikeLink.network`，仪表 socket 走 `network.bindSocket`；
  热点失败**回退**原路径（上次直连地址 → P2P 重连）；会话结束/切 P2P 释放热点绑定。
- 权限/清单：`CAMERA`、`<uses-feature camera required=false>`、`ScanActivity` 声明；Android 13+
  SSID 读不到时允许弹一次系统配网框。
- 测试：`QrVehicleTest` 13 例（含真实春风码格式）。

验收：实车扫码→自动入热点→直连出图；无效码不猜；非法 SSID/密码给提示不崩；P2P 路径不回归；门禁绿。
回退：连接方式默认直连（春风 6.2 除外），热点模式关闭即回现状。

## 6. 阶段 E：诊断报告 + 应用内更新

外部变化：设置页「生成诊断报告（实验）」→ 9 段文本（设备/车辆/配置/音频/权限/网络/自检/链路/
日志尾部），可复制；检查更新改「下载并安装」（仅当清单带 sha256）。

- 新增 `DiagReport.kt`：复用 `DirectProbe`、`CarLifeAddresses`；运行中（含 connecting）跳过端口探测。
- `AndroidUpdates` 指向本分支发布仓库（`303528084/CarWithin-CFMOTO62`），标签兼容 `android-vX.Y.Z`，
  清单支持 `update.json` / `android-update.json`；`sha256` 改为可选：有值才应用内下载，无值退化
  「打开发布页」。
- 新增 `ApkDownload.kt`：DownloadManager + 主线程回调 + 单任务 + 10 分钟超时 + sha256 校验 + 安装器；
  Manifest 加 `REQUEST_INSTALL_PACKAGES`。
- 无外网（热点模式）时提示先切到可上网网络再检查。
- 发布侧：用 `docs/tools/make_android_update.py` 从已签名 APK 生成 `update.json`，与 APK 一起
  上传到同一个 `android-vX.Y.Z` Release。**没有清单的发布不会出现在应用内更新里**（检查更新会显示
  「尚无 Android 发布」）；有清单但缺 sha256 时只提供「打开发布页」，不应用内安装。

验收：报告可定位链路；应用内下载安装成功；sha 不符拒绝；清单缺 sha256 时只打开发布页；门禁绿。

## 7. 可选（另开分支）

- 截图：用现有每帧 Bitmap 保存/分享。
- 直通模式 spike：显式开关 + 失败回退转码；实车验证仪表能否直接吃 CarWith 的 H.264。
  因改动 `TailingConnection`/`MirrorSession`（高风险目录），单独分支 + 深审。

## 8. 共性约束

- 禁改 `App/`、`Sources/`、`Tools/`、`Tests/`（上游 iOS）；只动 `android/` 与 `docs/`。
- 每次改完跑：`gradle :app:testDebugUnitTest :app:assembleDebug --offline
  '-Porg.gradle.java.installations.paths=D:/tools/jdk-21' '-Pandroid.overridePathCheck=true'`。
- 高风险目录（`vendor/carlife/`、`TailingConnection`、`TailingProtocol`、`MirrorSession`、
  `DeviceCatalog`、`ProjectionService`）的改动完成后走 `oil-code-review` 深审。
- 新代码文件 < 400 行；`MainActivity.kt` 等存量文件不因新功能继续膨胀（阶段 A 先腾空间）。
- 版本号：阶段 B 完成可发 `1.2.0 (6)`；此后构建号全局递增（登记在 `android/version-history.json`，`checkVersionBump` 会拦截重复），不覆盖已公开版本。
