<p align="center">
  <img src="./assets/readme/hero.svg" width="100%" alt="CarWithin：把红米手机上的 CarLife 画面投到春风 CFMOTO 6.2 寸仪表，并用仪表上的触摸操作手机">
</p>

<p align="center">
  <a href="https://github.com/303528084/CarWithin-CFMOTO62/releases/download/android-v1.1.3/CarWithin-android-1.1.3.apk"><b>下载 1.1.3 APK</b></a>
  ·
  <a href="https://github.com/303528084/CarWithin-CFMOTO62/releases/tag/android-v1.1.3">发布说明</a>
  ·
  <a href="https://github.com/303528084/CarWithin-CFMOTO62">项目仓库</a>
</p>

## 这是什么

CarWithin CFMOTO62 是一个**独立的 Android 投屏应用**，只服务一种配置：

**红米手机 + 小米 CarWith（百度 CarLife 组件）→ 春风 CFMOTO 6.2 寸仪表。**

手机在这个组合里当车机用：CarWithin 从本机 CarLife 取画面，重编码成 H.264 推给仪表；仪表上的触摸事件再原路送回 CarLife。

> 历史说明：本项目源自 `xmz28/CarWithin` 的 Android 部分。自本项目起已**不再同步上游**，`App/`、`Sources/`、`Tools/`、`Tests/` 等 iOS 代码已于 2026-12 移除，仓库只保留 Android 端实现（`android/`）与文档（`docs/`）。历史提交仍保留在 git 记录中。

## 先判断能不能用

| 你的情况 | 结论 |
| --- | --- |
| 红米 + 春风 6.2 寸 | ✅ 实车验证过：出图、触摸都能用 |
| 其他 Android 手机 | ⚠️ 代码是通用的，但小米那三项放行和 CarWith 版本要自己试 |
| 九号 / 台铃 / 极核等车型 | ⚠️ 沿用历史车型配置，未验证 |
| 已装 1.1.0 / 1.1.1 | ⚠️ 签名不同，不能覆盖安装，要先卸载 |
| iOS / CarPlay | ❌ 本项目只有 Android 端 |

> 实车环境：Redmi 23113RKC6C（HyperOS）、春风 CFMOTO 6.2 寸（原生 1025×515）。车联组件是小米 CarWith（`com.miui.carlink`）和百度 CarLife（`com.baidu.carlife.xiaomi`）。

## 手机端界面

<p align="center">
  <img src="./assets/readme/showcase.png" width="100%" alt="CarWithin 手机端三张实机截图：首页、设置、诊断与实验">
</p>

首页负责启动和选输出；设置里选车型与帧率、音频、车辆与扫码；诊断与实验能自测解码延迟、生成诊断报告（可复制）、导出日志。

界面是深色「座舱」风格：以春风仪表的石墨底 + 青绿色仪表环为视觉主线，首页用一枚状态环讲清「待机 / 投屏中」，主操作只保留一颗按钮；列表页靠留白分组、弱化线框。深色是唯一主题（强光/夜间都更稳），不跟随系统切换。

## 装完先做四步

1. **装 APK** — 下载 [CarWithin-android-1.1.3.apk](https://github.com/303528084/CarWithin-CFMOTO62/releases/download/android-v1.1.3/CarWithin-android-1.1.3.apk)（debug 签名的自用包）。如果之前装的是 1.1.0 / 1.1.1，要先卸载再装（签名不同）。

2. **给小米放行三项** — 设置 → 应用管理 → CarWithin：打开 **后台弹出界面**，**省电策略** 改为 **无限制**，再打开 **允许自启动**。不做这三项，锁屏后进程会被冻结、拉起 CarWith 也会被静默拦掉，而且只能在系统设置里手动改。

3. **选输出、找仪表** — 先在仪表上进入投屏或互联页面。首次安装的默认输出就是 **春风 6.2 寸**；其他车型在设置 → **当前输出** 里改 → **自动查找仪表**。

   春风 6.2 的连接方式默认是「仪表热点」：设置 → **车辆 → 扫码连接车辆（实验）** 读仪表上的配对二维码，自动填热点名/密码/IP 并加入热点；没有二维码就手填。「九号」等 Wi-Fi Direct 车型保持「WLAN 直连」。

   > 仪表热点没有默认网关，显示 `0.0.0.0` 是正常的；仪表 IP 不要用网关地址去填，让「自动查找仪表」自己找。

4. **启动** — 回到首页点 **「启动本机 CarLife」**。以后启动 CarLife，CarWithin 会自动接回上次那台仪表。

连接方式按车型区分：**九号等 Wi-Fi Direct 车型优先「WLAN 直连」**（手机和仪表做 Wi-Fi Direct 组网，实测比热点延迟低）；**春风 6.2 默认「仪表热点」**，扫码后由 `WifiNetworkSpecifier` 自动加入（实验，系统可能弹一次配网框；失败会退回手动连热点 + 手填 IP 的原路径）。没扫码时仍可手动连接热点，再点「自动查找仪表」。

## 链路与端口

<p align="center">
  <img src="./assets/readme/chain.svg" width="100%" alt="链路示意：CarLife 七条本地通道经 CarWithin 预览解码、重编码、推流到仪表 10920，仪表触摸回传到 CarLife 9340">
</p>

画面走 10920：仪表每拉一帧就先发一次 114 请求，CarWithin 收到后再把这一帧写回去。触摸走 9340 回到 CarLife。10930 用来探测仪表，10921 和 10922 是控制面。代码里出现的 `EasyConn` 只是 Wi-Fi Direct 设备名的匹配前缀，不是另一套协议。

## 当前状态

| 能力 | 状态 |
| --- | --- |
| 春风 6.2 寸出图（H.264 1024×516，原生 1025×515 补偶数行） | ✅ 实车确认 |
| 仪表触摸回传 | ✅ 实机确认 |
| 锁屏不断流（进程不被冻结） | ✅ 实机确认 |
| 记住上次仪表地址，启动后自动接回并投送 | ✅ 实机确认 |
| 拉起本机 CarWith（给 6 秒宽限期，没起来就跳设置页，就绪后自动切回） | ✅ 实机确认 |
| 音频回手机（实验） | ⚠️ 代码完成、未实车验证：Android 10+，设置页可开关/强制扬声器/试听 2 秒 |
| 扫码连车 + 自动加入仪表热点（实验） | ⚠️ 代码完成、未实车验证：春风 6.2 默认热点模式，系统可能弹一次配网框 |
| 多车配置（实验） | ⚠️ 代码完成、未实车验证：车辆列表/切换/删除，旧配置自动迁移成第一辆车 |
| 诊断报告与应用内更新（实验） | ⚠️ 代码完成、未实车验证：九段报告含端口自检；应用内下载 + sha256 校验 + 拉起安装器 |
| 断线重连 | ⚠️ 断开后手点一次「启动本机 CarLife」就恢复；不做自动重连是有意的取舍 |
| 长时间稳定性 | ✅ 12-02 实车单进程跑了 57 分钟、16 次会话，没有崩溃、ANR 或冻结 |

> ✅ 指在实车或真机上确认过；⚠️ 是能用但有前提，前提写在同一行里。

## 已知限制

- **画面裁切还没修**：卡片态下左右各少约 81 px，实测不影响使用；偶尔出现，12.9 s 到 171 s 之间会自己恢复。
- **帧率默认 20**：协商 30 只是放开了上限，实际出帧仍在 20 fps 上下；实车上 30 帧的点击反馈反而更差。
- **投屏界面里键盘不会顶起窗口**：导航用不到打字，暂时不处理。
- **音频要 Android 10+**：更低版本没有 capture policy，声音可能被 CarWith 抓走；设置页会标注并默认关闭。
- **热点自动加入依赖系统能力**：`WifiNetworkSpecifier` 可能需要位置/附近设备权限，MIUI 上可能弹一次系统配网框；P2P 车型不受影响。
- **APK 体积变大**：扫码引入 CameraX + ML Kit（仅 arm64-v8a / armeabi-v7a），Debug 包约 24 MB。

## 从源码构建

构建需要 JDK 21、Gradle 9.4.1 和 Android SDK（compileSdk 37，要先装好 `android-37.0`）。注意 Gradle 工程的根目录是 `android/`，不是仓库根。

```powershell
$env:JAVA_HOME='D:\tools\jdk-21'
cd android
gradle :app:testDebugUnitTest :app:assembleDebug --offline `
  '-Porg.gradle.java.installations.paths=D:/tools/jdk-21' '-Pandroid.overridePathCheck=true'
```

> `-P` 开头的参数必须整段加引号：PowerShell 会把裸写的 `-P` 前缀吃掉，Gradle 随后把它当成任务名。

产物在 `android/app/build/outputs/apk/debug/app-debug.apk`。单元测试 172 条，CI 跑的是同一条门禁命令（[android-ci.yml](.github/workflows/android-ci.yml)）。

## 版本与发布

| 版本 | 状态 |
| --- | --- |
| [`v1.1.3`](https://github.com/303528084/CarWithin-CFMOTO62/releases/tag/android-v1.1.3) | ✅ 当前版本（versionCode 6）：浅色界面重构（v4「晨雾」）、音频回手机、扫码连车与热点自动加入、多车配置、诊断报告、应用内更新。相对 1.1.2 仅修正构建号（1.1.2 与 1.1.1 同为 5，导致更新提示失效） |
| [`v1.1.1`](https://github.com/303528084/CarWithin-CFMOTO62/releases/tag/android-v1.1.1) | ✅ 已发布（versionCode 4）：触摸滑动改为合并队列末尾的 MOVE、新增本机解码延迟自测、心跳里多了三个数、春风 `【D1】` 逐帧请求日志 |

## 项目边界

本项目已**独立维护，不再同步上游**：

- 仓库只包含 Android 端实现（`android/`）与文档（`docs/`）；上游的 iOS 代码（`App/`、`Sources/`、`Tools/`、`Tests/`、`Legacy62Original/` 等）已于 2026-12 移除，需要时可从 git 历史找回。

### 上游遗留文档（已删除）

原先保留的 5 份上游文档已删除，需要时从 git 历史找回（`571b230` 之前的提交）：

| 原文件 | 内容 | 删除理由 |
| --- | --- | --- |
| `README.en.md` | 上游项目首页（iOS 为主，含 1.0.7 旧 Android 下载） | 链接指向 `xmz28/CarWithin`，下载到的不是本项目版本；其中**许可证归属声明已迁入下方「许可与来源」** |
| `SOURCE-BUILD.md` | iOS / Android 1.0.7 源码构建说明 | 版本号过期、`App/Info.plist` 已不存在；构建步骤见 [android/README.md](android/README.md) 与 [AGENTS.md](AGENTS.md) 第 6 节 |
| `UPDATE-PROTOCOL.md` | **iOS** 更新协议（`ios-update.json`、`CFBundleVersion`） | 与 Android 应用内更新无关，本项目规则见 [AGENTS.md](AGENTS.md) 5.1 节 |
| `HTTPS-SETUP.md` | iPhone「HTTPS 设置」页说明 | 该设置项随 iOS 代码移除，Android 端无此功能 |
| `THIRD_PARTY_NOTICES.txt` | 上游 iOS 第三方声明（MFiSAP/Pairing/TailingConnection 等） | 对应 iOS 代码已移除、不再随本项目分发；Android 端声明见 [android/THIRD_PARTY_NOTICES.md](android/THIRD_PARTY_NOTICES.md) |
| `README.zh-CN.md` | 只有一行跳转（→ `README.md`） | 纯冗余，本项目 README 本身即为中文，无需跳转 |

- 发布与更新：本仓库的 Release（`android-vX.Y.Z` 标签 + `update.json`）是唯一发布渠道。
- 许可：[AGPL-3.0](LICENSE)。

## 许可与来源

本项目由 `xmz28/CarWithin` 的 Android 部分演化而来，独立维护：

- 整体按 **AGPL-3.0-only** 分发（见 [LICENSE](LICENSE)）。`xmz28/CarWithin` 本身基于 `tds-car-kit`，上游及其依赖的 GPL-3.0-or-later 代码保留各自的许可。
- **CarLife 实现**改编自 [OpenXPlay-Stream](https://github.com/OpenXPlay/OpenXPlay-Stream)（AGPL-3.0-only）。
- **协议研究**参考了 [PlayPort](https://github.com/youcci/playport)、[DiPlay](https://github.com/shihabal3amri/DiPlay)、[xcertplay](https://github.com/shilapi/xcertplay)。
- **Android 端第三方组件**（CarNine、KCP、MoreLife、AndroidX/Compose 等）见 [android/THIRD_PARTY_NOTICES.md](android/THIRD_PARTY_NOTICES.md)；打包进 APK 的许可文本在 `android/app/src/main/assets/licenses/`。
- 历史上的 `BigInt`（MIT）等 iOS 依赖已随 iOS 代码移除，不再随本项目分发。
- 本项目为独立项目，与 Apple 无官方关联。
- 原版权声明：Copyright © 2026 xmz28；本仓库的修改部分同样保留上游署名。

## 文档索引

| 想知道什么 | 先读 |
| --- | --- |
| 有哪些车型 Profile、编号空间、真机验收矩阵 | [docs/车型适配索引.md](docs/车型适配索引.md) |
| MoreLife 外围能力移植的来龙去脉（音频/扫码/多车/诊断/更新） | [docs/android-morelife-port.md](docs/android-morelife-port.md) |
| 从 PCAP 到结论的完整证据链 | [docs/凯越450RR曼岛II-协议分析与实现.md](docs/凯越450RR曼岛II-协议分析与实现.md) |
| 改代码前该先定位在哪一段 | [AGENTS.md](AGENTS.md) |
| 版本号递增与发布规则 | [AGENTS.md](AGENTS.md) 5.1 节 |
