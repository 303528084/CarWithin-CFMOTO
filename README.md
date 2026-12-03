# CarWithin · 春风 CFMOTO 6.2 寸 · Android 端

[CarWithin](https://github.com/xmz28/CarWithin) 的**个人 Android 分支**，只为一件事：

> 让一台红米手机，把本机 CarLife 的画面投到我车上的**春风 CFMOTO 6.2 寸仪表**，并且能用仪表触摸操作。

上游是 iOS 项目（iPhone + CarPlay）。本仓库里的 `App/`、`Sources/`、`Tools/`、`Tests/` 都是上游的 iOS 代码，
**不参与 Android 构建**，保留它们只是为了跟进上游更新。真正的实现在 `android/`。

## 我的实车环境

| 项 | 配置 |
|---|---|
| 手机 | Redmi 23113RKC6C（小米，HyperOS） |
| 车机 | 春风 CFMOTO 6.2 寸仪表（原生 1025×515） |
| 车联组件 | 小米 CarWith（`com.miui.carlink`）+ 百度 CarLife+ 组件（`com.baidu.carlife.xiaomi`） |
| 连接方式 | CarWith 里走「**WLAN 直连**」（与仪表做 Wi-Fi Direct 组网）——实测比仪表热点延迟低很多；仪表开热点当备选 |

## 链路

```
小米 CarWith / CarLife 组件        （本机 127.0.0.1，七端口）
        │  视频 1024×576（上限 20/30fps，实测出帧约 20）、触摸回传
        ▼
CarWithin（Android 前台服务 + CPU/Wi-Fi 高性能锁）
        │  PXC / EasyConn：10930 探测 → 10920/10921/10922 推流
        ▼
春风 CFMOTO 6.2 寸仪表
```

## 当前状态

| 能力 | 状态 |
|---|---|
| 春风 6.2 寸出图（H.264 1024×516，原生 1025×515 补偶数行） | ✅ 实车确认 |
| 仪表触摸回传 | ✅ 实机确认 |
| 锁屏不断流（进程不被冻结） | ✅ 实机确认 |
| 记住上次仪表地址，启动自动接回并投送 | ✅ 实机确认 |
| 拉起本机 CarWith（6 秒宽限期，不打断；未通则跳设置页、就绪后自动切回） | ✅ 实机确认 |
| 断线重连 | ✅ 断开后手点「启动本机 CarLife」即恢复；不做自动重连，是设计取舍 |
| 长时间稳定性 | ✅ 12-02 实车单进程存续 57 分钟、16 次会话，无崩溃 / 无 ANR / 无冻结 |
| 界面裁切（卡片态，左右各 81px） | ✅ 实车确认不影响使用；客观仍偶发（最短 12.9s、最长 171s 自愈，未修） |

> 表内 ✅ 指**用户实车确认可用**；括号里写的是仍然存在、但已验证不影响使用的现象。

## 已知限制（平台限制，不是 bug）

- **接入方式优先 WLAN 直连**：Android 10+ 不允许第三方应用静默加入加密 Wi-Fi，走「仪表热点」时必须手动连接并选**保持连接**；走 WLAN 直连不需要这一步，且实测延迟明显更低。
- **小米需要手动放行三项**：后台弹出界面、省电策略 → 无限制、允许自启动。只靠唤醒锁挡不住 MIUI 的后台冻结。
- **帧率可选 20 / 30**：30 更跟手（触摸→上屏 中位 37ms vs 46ms），但实际出帧仍约 20.7fps，协商 30 只是放开上限。
- **投屏界面里键盘不会顶起窗口**。导航不需要打字，这项决定不处理。
- **仪表 IP 不要手填网关**：走「仪表热点」时该热点没有默认网关（显示 0.0.0.0 是正常的），一律用「自动查找仪表」。

## 构建

环境：JDK 21、Gradle 9.4.1、Android SDK（compileSdk 37，需已安装 `android-37.0`）。

```powershell
$env:JAVA_HOME='D:\tools\jdk-21'
cd android      # 注意：Gradle 工程根是 android/，不是仓库根
# -P 参数必须整段加引号：PowerShell 会剥掉裸写的 -P 前缀，gradle 会把它当任务名
gradle :app:testDebugUnitTest :app:assembleDebug --offline `
  '-Porg.gradle.java.installations.paths=D:/tools/jdk-21' '-Pandroid.overridePathCheck=true'
```

产物：`android/app/build/outputs/apk/debug/app-debug.apk`。单元测试 172 条。

当前源码版本 `1.1.2（versionCode 5）`，**尚未发版**；最近一次发布仍是 [android-v1.1.1](https://github.com/303528084/CarWithin-CFMOTO62/releases/tag/android-v1.1.1)。
1.1.2 相对 1.1.1 只改图标：换成自研的「环形仪表」图标（CFMOTO 绿松石 + 近黑），含 Android 13 单色层。
（含触摸合并 MOVE、解码延迟自测、心跳三数、几何日志、`【D1】` 逐帧请求日志）。

## 与上游的关系

- 上游：[xmz28/CarWithin](https://github.com/xmz28/CarWithin)（iOS 应用 + 官方 Android 版）。
- 本分支的改动**全部集中在 `android/`**，从不修改上游文件。
- 定期 `git merge origin/main` 跟进上游 iOS 改动；合并后 Android 构建产物字节不变，互不干扰。
- 许可：[AGPL-3.0](LICENSE)，上游与各位贡献者署名保留。

## 适用范围

- **只有春风 6.2 寸经过实车验证**。代码里还有九号、台铃、极核等路径（沿用上游），在本机没有硬件验证过，不保证可用。
- 不提供 iOS 打包与签名；iOS 端请用上游。
- 这是个人自用适配，不是官方分支。上游 README 请见 [xmz28/CarWithin](https://github.com/xmz28/CarWithin)；
  仓库内的 `README.en.md`、`README.zh-CN.md` 是上游 iOS 项目的说明，对本分支不适用。
