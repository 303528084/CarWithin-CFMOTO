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

一个**把手机当车机**的 Android 应用。

红米手机上跑着小米 CarWith（百度 CarLife 组件），画面本该显示在中控屏上；但春风 CFMOTO 6.2 寸仪表只认自己的投屏协议。CarWithin 夹在中间：从本机 CarLife 取画面 → 重编码成 H.264 → 推给仪表；仪表上点一下，触摸事件再原路送回 CarLife。

一台手机、一根线都不用，画面和触摸都在 Wi-Fi 上跑完。

## 先判断能不能用

| 你的情况 | 结论 |
| --- | --- |
| 红米 + 春风 6.2 寸 | ✅ 实车验证过：出图、触摸都能用 |
| 其他 Android 手机 | ⚠️ 代码通用，但小米三项放行和 CarWith 版本要自己试 |
| 九号 / 台铃 / 极核等车型 | ⚠️ 沿用历史车型配置，未验证 |
| 已装 1.1.0 / 1.1.1 | ⚠️ 签名不同，不能覆盖安装，要先卸载 |
| iOS / CarPlay | ❌ 本项目只有 Android 端 |

> 实车环境：Redmi 23113RKC6C（HyperOS）、春风 CFMOTO 6.2 寸（原生面板 1025×515）。车联组件是小米 CarWith（`com.miui.carlink`）和百度 CarLife（`com.baidu.carlife.xiaomi`）。

## 界面

<p align="center">
  <img src="./assets/readme/showcase.png" width="100%" alt="CarWithin 手机端三张截图：首页待机、设置、诊断与实验">
</p>

浅色「晨雾」主题：首页是一块**仪表屏**，中央状态环讲清「待机 / 投屏中」，屏角标分辨率与状态，屏底一行读数；整屏只留一颗主按钮。设置页用白卡分组，带音频、车辆、外观三组。首页样式有三种排版可切换（合并版 / 大环 / 读数移到页面底部），在设置 → 外观里改。

## 装完先做四步

1. **装 APK** — 下载 [CarWithin-android-1.1.3.apk](https://github.com/303528084/CarWithin-CFMOTO62/releases/download/android-v1.1.3/CarWithin-android-1.1.3.apk)（debug 签名的自用包，约 19.2 MB）。之前装的是 1.1.0 / 1.1.1 要先卸载（签名不同）。

2. **给小米放行三项** — 设置 → 应用管理 → CarWithin：打开 **后台弹出界面**，**省电策略** 改为 **无限制**，再打开 **允许自启动**。不做这三项，锁屏后进程会被冻结、拉起 CarWith 也会被静默拦掉。

3. **选输出、找仪表** — 先让仪表进入投屏或互联页面。首次安装默认输出就是 **春风 6.2 寸**；其他车型在设置 → **当前输出** 里改。

   春风 6.2 默认走「仪表热点」：设置 → **车辆 → 扫码连接车辆（实验）** 读仪表上的配对二维码，自动填热点名、密码、IP 并加入。没有二维码就「手动填写热点」。

   > 仪表热点没有默认网关，显示 `0.0.0.0` 是正常的；仪表 IP 别用网关地址去填，让「自动查找仪表」自己找。

4. **启动** — 回首页点「启动本机 CarLife」。以后启动会自动接回上次那台仪表。

## 功能

| 功能 | 说明 |
| --- | --- |
| **出图与触摸** | 春风 6.2 寸原生面板 1025×515，推流 H.264 1024×516（515 是奇数行，底边补一行凑偶数），实际出帧约 20 fps |
| **仪表触摸回传** | 仪表上的点击、滑动原路送回 CarLife，滑得快时合并队尾 MOVE，远端拿到最新位置 |
| **锁屏不断流** | 会话期间持 CPU + Wi-Fi 锁，进程不被冻结 |
| **自动接回上次仪表** | 记住上次成功直连的地址，冷启动直接接回来并投送 |
| **拉起本机 CarWith** | 先给 6 秒自起窗口，端口通了完全不跳；没通才跳设置页，链路一就绪自动切回 |
| 音频回手机（实验） | CarLife 媒体声音回到手机播放，可开关 / 强制扬声器 / 试听 2 秒，需 Android 10+ |
| 扫码连车（实验） | 读仪表二维码自动填热点与 IP，失败回退到上次直连地址 → P2P 重连 |
| 多车配置（实验） | 车辆列表新增 / 切换 / 改名 / 删除，旧配置自动迁移成第一辆车 |
| 诊断报告（实验） | 九段文本，含权限 / 网络 / 端口自检 / 链路，可一键复制 |
| 应用内更新（实验） | 检查 → 下载 → sha256 校验 → 拉起安装器 |

> 带「（实验）」的均**未实车验证**，界面文案保留后缀。

## 它是怎么工作的

<p align="center">
  <img src="./assets/readme/chain.svg" width="100%" alt="链路示意：CarLife 的七条本地通道经 CarWithin 预览解码、重编码、推流到仪表 10920，仪表触摸回传到 CarLife 9340">
</p>

- **CarLife 七通道**全在本机 `127.0.0.1`：指令 7240、视频 8240、媒体 9240、TTS 9241、VR 9242、触摸 9340、数据 9440。用到的只有视频（取画面）、媒体（音频回手机）和触摸（回传）。
- **重编码是必须的**：CarLife 给的是 1024×576 一路流，仪表要的是 1024×516 且走自己的时序。CarWithin 用 MediaCodec 解了再编，中间还负责补 SPS/PPS。
- **仪表侧走 10920 拉帧**：仪表每要一帧先发一次 114 请求，CarWithin 收到后才把这一帧写回去。10930 用于探测，10921 和 10922 是控制面。

> 代码里的 `EasyConn` 只是 Wi-Fi Direct 设备名的匹配前缀，不是另一套协议。

## 当前状态

| 能力 | 状态 |
| --- | --- |
| 春风 6.2 寸出图（H.264 1024×516） | ✅ 实车确认 |
| 仪表触摸回传 | ✅ 实机确认 |
| 锁屏不断流 | ✅ 实机确认 |
| 启动后自动接回上次仪表 | ✅ 实机确认 |
| 拉起本机 CarWith 并自动切回 | ✅ 实机确认 |
| 断线重连 | ⚠️ 断开后手点一次「启动本机 CarLife」就恢复；不自动重连是有意的取舍 |
| 长时间稳定性 | ✅ 12-02 实车单进程跑 57 分钟、16 次会话，无崩溃 / ANR / 冻结 |

## 常见问题

<details>
<summary><b>仪表黑屏，什么都没有</b></summary>

按这个顺序查：

1. 首页状态环是不是 **LIVE**？不是就先点「启动本机 CarLife」。
2. 仪表投屏页上有没有「等待逐帧反馈」的日志？没有说明三个端口没通，先解决网络。
3. 在「仪表投屏」页点 **动态测试图**。如果能出图，说明链路没问题，是 CarLife 没给画面。
</details>

<details>
<summary><b>提示找不到车联组件 / CarWith 拉不起来</b></summary>

先确认三项放行做了没有（后台弹出界面、无限制省电、允许自启动）。CarWith 多半只是被拉到**设置页**，需要手点「CarLife 连接 → 无线连接」——这是预期，不是 bug。
</details>

<details>
<summary><b>仪表 IP 填什么？热点显示 0.0.0.0</b></summary>

仪表开的热点**没有默认网关**，所以系统里路由器地址显示 `0.0.0.0` 是正常的。**不要拿网关当仪表 IP**。用「自动查找仪表」扫本网段 10930，或者扫仪表上的二维码。
</details>

<details>
<summary><b>扫码连车一直失败</b></summary>

- 仪表必须停在能看到二维码的页面上。
- 失败会自动回退到「上次直连地址 → P2P 重连」，不会卡在热点页。
- 若提示「热点密码长度不是 8–63 字节」或「热点名超过 32 字节」，说明扫到的不是 Wi-Fi 码。
- MIUI 上 `WifiNetworkSpecifier` 可能弹一次系统配网框，允许即可。
</details>

<details>
<summary><b>有声音 / 没声音 / 声音被 CarWith 抢走</b></summary>

音频回手机需要 **Android 10+**（更低版本没有 capture policy，默认关闭）。设置 → 音频 → 先点「试听 2 秒」确认通路，再看日志里有没有 `[AUD] 首包`——没有就是这版 CarWith 没发媒体通道（不影响画面）。
</details>

<details>
<summary><b>画面有点黏 / 跟手差</b></summary>

先看接入方式：12-02 同一台车实测 **WLAN 直连比仪表热点跟手**。新版本默认热点（为了扫码能自动加入），觉得黏就在设置 → 车辆 → 连接方式切成「WLAN 直连」。

帧率 20 / 30 都能协商，但实际出帧仍约 20 fps；实车上 30 帧的点击反馈反而更差。
</details>

<details>
<summary><b>画面左右各少一截</b></summary>

已知问题：卡片态下左右各少约 81 px，实测不影响使用；偶尔出现，12.9 s 到 171 s 之间会自己恢复。还没修。
</details>

<details>
<summary><b>检查更新显示「尚无 Android 发布」</b></summary>

两种可能：

- 手机挂在仪表热点上（无外网）。先切到能上网的 Wi-Fi 再点。
- 更新清单 `update.json` 缺失。它必须和 APK 发在**同一个** `android-vX.Y.Z` Release 里，缺了就不会出现在应用内更新中。
</details>

<details>
<summary><b>装不上，报 INSTALL_FAILED_UPDATE_INCOMPATIBLE</b></summary>

签名不一致。1.1.0 / 1.1.1 用的是另一套证书，必须先卸载旧版再装；卸载会清空本机配置（车辆列表、仪表 IP、音频开关）。从 1.1.2 起可以直接覆盖。
</details>

## 已知限制

- **画面裁切还没修**：见上面常见问题的同名条目。
- **帧率默认 20**：协商 30 只是放开上限，实际出帧仍约 20 fps。
- **投屏界面里键盘不会顶起窗口**：导航用不到打字，暂不处理。
- **热点自动加入依赖系统能力**：可能需要位置 / 附近设备权限；P2P 车型不受影响。
- **APK 约 19.2 MB**：扫码引入 CameraX + ML Kit，只打 arm64-v8a / armeabi-v7a。

## 从源码构建

需要 JDK 21、Gradle 9.4.1、Android SDK（compileSdk 37，先装好 `android-37.0`）。创建 `android/local.properties` 写 `sdk.dir`。Gradle 工程根是 `android/`，不是仓库根。

```powershell
$env:JAVA_HOME='<你的 JDK 21 路径>'
cd android
gradle :app:testDebugUnitTest :app:assembleDebug --offline `
  "-Porg.gradle.java.installations.paths=$env:JAVA_HOME" '-Pandroid.overridePathCheck=true'
```

> `-P` 开头的参数必须整段加引号：PowerShell 会把裸写的 `-P` 前缀吃掉，Gradle 随后把它当成任务名。

产物在 `android/app/build/outputs/apk/debug/app-debug.apk`。单元测试 **21 个类 / 206 条**，CI 跑的是同一条门禁命令（[android-ci.yml](.github/workflows/android-ci.yml)）。

## 版本

| 版本 | 构建号 | 内容 |
| --- | --- | --- |
| [`v1.1.3`](https://github.com/303528084/CarWithin-CFMOTO62/releases/tag/android-v1.1.3) | 6 | **当前版本**：浅色界面重构、音频回手机、扫码连车、多车配置、诊断报告、应用内更新。相对 1.1.2 只修了构建号（1.1.2 与 1.1.1 同为 5，导致更新提示失效） |
| [`v1.1.1`](https://github.com/303528084/CarWithin-CFMOTO62/releases/tag/android-v1.1.1) | 4 | 触摸滑动合并队尾 MOVE、本机解码延迟自测、心跳三个数、`【D1】` 逐帧请求日志 |

## 许可与来源

本项目由 `xmz28/CarWithin` 的 Android 部分演化而来，独立维护、不再同步上游：

- 整体按 **AGPL-3.0-only** 分发（见 [LICENSE](LICENSE)）。上游本身基于 `tds-car-kit`，其 GPL-3.0-or-later 部分保留各自许可。
- **CarLife 实现**改编自 [OpenXPlay-Stream](https://github.com/OpenXPlay/OpenXPlay-Stream)（AGPL-3.0-only）。
- **协议研究**参考了 [PlayPort](https://github.com/youcci/playport)、[DiPlay](https://github.com/shilabal3amri/DiPlay)、[xcertplay](https://github.com/shilapi/xcertplay)。
- **Android 第三方组件**（CarNine、KCP、MoreLife、AndroidX/Compose 等）见 [android/THIRD_PARTY_NOTICES.md](android/THIRD_PARTY_NOTICES.md)。
- 本项目为独立项目，与 Apple 无官方关联。原版权声明 Copyright © 2026 xmz28。

## 文档

| 想知道什么 | 先读 |
| --- | --- |
| 有哪些车型 Profile、编号空间、真机验收矩阵 | [docs/车型适配索引.md](docs/车型适配索引.md) |
| MoreLife 外围能力移植的来龙去脉 | [docs/android-morelife-port.md](docs/android-morelife-port.md) |
| 从 PCAP 到结论的完整证据链 | [docs/凯越450RR曼岛II-协议分析与实现.md](docs/凯越450RR曼岛II-协议分析与实现.md) |
| 改代码前该先定位在哪一段 | [AGENTS.md](AGENTS.md) |
| 版本号递增与发布流程 | [AGENTS.md](AGENTS.md) 5.1 节 |