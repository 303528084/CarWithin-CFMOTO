<p align="center">
  <img src="./assets/readme/hero.svg" width="100%" alt="CarWithin：把红米手机上的 CarLife 画面投到春风 CFMOTO 6.2 寸仪表，并用仪表上的触摸操作手机">
</p>

<p align="center">
  <a href="https://github.com/303528084/CarWithin-CFMOTO62/releases/download/android-v1.1.1/CarWithin-android-1.1.1.apk"><b>下载 1.1.1 APK</b></a>
  ·
  <a href="https://github.com/303528084/CarWithin-CFMOTO62/releases/tag/android-v1.1.1">发布说明</a>
  ·
  <a href="https://github.com/xmz28/CarWithin">上游项目</a>
</p>

## 这是什么

[xmz28/CarWithin](https://github.com/xmz28/CarWithin) 的**个人 Android 分支**，只服务一种配置：

**红米手机 + 小米 CarWith（百度 CarLife 组件）→ 春风 CFMOTO 6.2 寸仪表。**

手机充当车机：CarWithin 从本机 CarLife 取画面，重编码成 H.264 推给仪表；仪表上的触摸原路回传给 CarLife。上游是 iOS（iPhone + CarPlay）项目，**本分支只做安卓侧**，改动全部落在 `android/`。

## 先判断能不能用

| 你的情况 | 结论 |
| --- | --- |
| 红米 + 春风 6.2 寸 | ✅ 实车验证过：出图 + 触摸 |
| 其他 Android 手机 | ⚠️ 代码通用，小米三项放行与 CarWith 版本需自验 |
| 九号 / 台铃 / 极核等车型 | ⚠️ 沿用上游 Profile，本机无硬件，未验证 |
| 已装上游官方版 | ⚠️ 签名不同，**不能互相覆盖**，切换要先卸载 |
| iOS / CarPlay | ❌ 请用上游 |

> 实车环境：Redmi 23113RKC6C（HyperOS）· 春风 CFMOTO 6.2 寸（原生 1025×515）· 小米 CarWith `com.miui.carlink` + 百度 CarLife `com.baidu.carlife.xiaomi`。

## 手机端界面

<p align="center">
  <img src="./assets/readme/showcase.png" width="100%" alt="CarWithin 手机端三张实机截图：首页、设置、诊断与实验">
</p>

首页负责启动与选输出，设置里选车型和帧率，诊断与实验可自测解码延迟、导出日志。三张都是实机截图。

## 装完先做四步

1. **装 APK** — 下载 [CarWithin-android-1.1.1.apk](https://github.com/303528084/CarWithin-CFMOTO62/releases/download/android-v1.1.1/CarWithin-android-1.1.1.apk)（debug 签名，自用包）。从上游官方版切过来必须先卸载。
2. **小米放行三项** — 设置 → 应用管理 → CarWithin：权限管理里的 **后台弹出界面**、**省电策略 → 无限制**、**允许自启动**。只靠唤醒锁挡不住 MIUI 的后台冻结，adb 也改不了。
3. **选输出、找仪表** — 仪表先进投屏 / 互联页面；CarWithin → 设置 → **当前输出 → 春风 6.2 寸** → **自动查找仪表**。

   > 仪表热点没有默认网关，显示 `0.0.0.0` 是正常的，**不要手填网关**。

4. **启动** — 回首页点 **「启动本机 CarLife」**；之后启动会自动接回上次的仪表。

连接方式优先 **WLAN 直连**（与仪表做 Wi-Fi Direct 组网），实测延迟明显低于仪表热点。只有走「仪表热点」时才需要在系统里手动连接，并选**保持连接**。

## 链路

<p align="center">
  <img src="./assets/readme/chain.svg" width="100%" alt="链路示意：CarLife 七条本地通道经 CarWithin 预览解码、重编码、推流到仪表 10920，仪表触摸回传到 CarLife 9340">
</p>

画面走 10920、触摸走 9340；10930 用于探测，10921 / 10922 是控制面。`EasyConn` 只是 Wi-Fi Direct 设备名的匹配前缀，不是第二套协议。

## 当前状态

| 能力 | 状态 |
| --- | --- |
| 春风 6.2 寸出图（H.264 1024×516，原生 1025×515 补偶数行） | ✅ 实车确认 |
| 仪表触摸回传 | ✅ 实机确认 |
| 锁屏不断流（进程不被冻结） | ✅ 实机确认 |
| 记住上次仪表地址，启动自动接回并投送 | ✅ 实机确认 |
| 拉起本机 CarWith（6 秒宽限期，未通则跳设置页、就绪后自动切回） | ✅ 实机确认 |
| 断线重连 | ⚠️ 断开后手点「启动本机 CarLife」即恢复；不做自动重连是设计取舍 |
| 长时间稳定性 | ✅ 12-02 实车单进程存续 57 分钟、16 次会话，无崩溃 / 无 ANR / 无冻结 |
| 界面裁切（卡片态，左右各 81 px） | ⚠️ 实车确认不影响使用，客观仍偶发（12.9 s ~ 171 s 自愈，未修） |

> ✅ 指**用户实车确认可用**；括号与 ⚠️ 写的是仍然存在、但已验证不影响使用的现象。

## 已知限制

- **接入方式优先 WLAN 直连**：Android 10+ 不允许第三方应用静默加入加密 Wi-Fi。走「仪表热点」时必须手动连接并选**保持连接**，否则系统过一会儿就断。
- **小米必须手动放行三项**：见「装完先做四步」第 2 步，adb 改不了。
- **帧率可选 20 / 30**：协商 30 只是放开上限，实际出帧仍约 20.7 fps；实车体感 30 并不更好，默认已回到 20。
- **投屏界面里键盘不会顶起窗口**：导航不需要打字，这项决定不处理。
- **不要手填网关**：走「仪表热点」时该热点没有默认网关（显示 `0.0.0.0` 是正常的），一律用「自动查找仪表」。

## 从源码构建

环境：JDK 21、Gradle 9.4.1、Android SDK（compileSdk 37，需已安装 `android-37.0`）。**Gradle 工程根是 `android/`，不是仓库根。**

```powershell
$env:JAVA_HOME='D:\tools\jdk-21'
cd android
gradle :app:testDebugUnitTest :app:assembleDebug --offline `
  '-Porg.gradle.java.installations.paths=D:/tools/jdk-21' '-Pandroid.overridePathCheck=true'
```

> `-P` 参数必须整段加引号：PowerShell 会剥掉裸写的 `-P` 前缀，Gradle 随后把它当成任务名。

产物在 `android/app/build/outputs/apk/debug/app-debug.apk`，单元测试 172 条。CI 跑同一道门禁（[android-ci.yml](.github/workflows/android-ci.yml)）。

## 版本

| 版本 | 状态 |
| --- | --- |
| [`v1.1.1`](https://github.com/303528084/CarWithin-CFMOTO62/releases/tag/android-v1.1.1) | ✅ 已发布（versionCode 4）：触摸合并 MOVE、解码延迟自测、心跳三数、`【D1】` 逐帧请求日志 |
| 1.1.2（HEAD） | ⏳ 未发版（versionCode 5）：相对 1.1.1 只换了图标 —— 自研「环形仪表」，CFMOTO 绿松石 + 近黑，含 Android 13 单色层 |

## 与上游的关系

- 上游：[xmz28/CarWithin](https://github.com/xmz28/CarWithin)（iOS 应用 + 官方 Android 版）；本分支从不修改上游文件。
- `App/`、`Sources/`、`Tools/`、`Tests/` 是上游 iOS 代码，不参与 Android 构建，保留只为跟进上游。
- 定期 `git merge origin/main` 跟进上游 iOS 改动，合并后 Android 构建产物字节不变，互不干扰。
- 仓库里的 `README.en.md`、`README.zh-CN.md`、`android/README.md` 都是上游说明，对本分支不适用；**本文件是唯一权威描述**。
- 许可：[AGPL-3.0](LICENSE)，上游与各位贡献者的署名保留。

## 文档

| 想知道什么 | 先读 |
| --- | --- |
| 有哪些车型 Profile、编号空间、真机验收矩阵 | [docs/车型适配索引.md](docs/车型适配索引.md) |
| 从 PCAP 到结论的完整证据链 | [docs/凯越450RR曼岛II-协议分析与实现.md](docs/凯越450RR曼岛II-协议分析与实现.md) |
| 改代码前该先定位在哪一段 | [AGENTS.md](AGENTS.md) |
| 版本号递增与发布规则 | [UPDATE-PROTOCOL.md](UPDATE-PROTOCOL.md) |
