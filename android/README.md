# CarWithin Android

**简体中文** · [English](README.en.md) · [项目首页](../README.md)

CarWithin 在同一台 Android 手机上接收系统 CarLife 画面，支持手机预览、触控回传和仪表投屏。

> 本文只讲 Android 工程本身。项目现状、车型支持与验收边界以 [项目首页](../README.md) 为准。

## 下载与安装

当前公开版本为 **1.1.3（versionCode 6）**：

- [下载 APK](https://github.com/303528084/CarWithin-CFMOTO62/releases/download/android-v1.1.3/CarWithin-android-1.1.3.apk) · [发布说明](https://github.com/303528084/CarWithin-CFMOTO62/releases/tag/android-v1.1.3)

最低安装目标为 Android 8.0（API 26）。Debug 签名，安装时系统会提示未知来源，确认即可。

> **从 1.1.0 / 1.1.1 升级必须先卸载**：这两个版本用的是另一套签名证书，直接覆盖会报
> `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。卸载会清空本机配置（车辆列表、仪表 IP、音频开关）。
> 从 1.1.2 升级到 1.1.3 可以直接覆盖。

应用内更新：设置 → 关于 → 检查更新。清单（`update.json`）与本版本的 APK 一起发布在同一个 Release。

## 开始使用

1. 打开手机 Wi-Fi，让仪表进入其投屏或导航互联模式。
2. 首页「仪表屏」下方的「启动本机 CarLife」之前，先在设置里选好**当前输出**（默认春风 6.2 寸）。
   春风 6.2 的连接方式默认「仪表热点」：设置 → **车辆 → 扫码连接车辆（实验）** 读仪表二维码，
   自动填热点名/密码/IP 并加入；没有二维码就「手动填写热点」。
3. 回首页点「启动本机 CarLife」。进入 CarWith 后可在本应用查看画面或切换全屏预览。
4. 无画面时，先在「仪表投屏」页点「动态测试图」确认链路。使用结束后在首页停止。

「设置 → 连接与画面 → 画面帧率」可选 20、25 或 30 FPS。实际出帧约 20 fps，协商 30 只是放开上限。

## 功能一览（带「实验」的未实车验证）

| 功能 | 位置 | 状态 |
| --- | --- | --- |
| 春风 6.2 寸出图 + 触摸回传 | 首页 / 仪表投屏 | ✅ 实车验证 |
| 音频回手机 | 设置 → 音频 | ⚠️ 实验 |
| 扫码连车 + 热点自动加入 | 设置 → 车辆 | ⚠️ 实验 |
| 多车配置（新增/切换/改名/删除） | 设置 → 车辆 | ⚠️ 实验 |
| 诊断报告（九段，可复制） | 诊断与实验 | ⚠️ 实验 |
| 应用内更新 | 关于 → 检查更新 | ⚠️ 实验 |

## 从源码构建

需要 JDK 21、Gradle 9.4.1、Android SDK（compileSdk 37，需装 `android-37.0`）。

1. 首次克隆先写 `android/local.properties`（该文件被 gitignore）：

   ```
   sdk.dir=D:/tools/android-sdk
   ```

2. 在 `android/` 目录（**Gradle 工程根，不是仓库根**）执行：

   ```powershell
   $env:JAVA_HOME = 'D:\tools\jdk-21'
   .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
   ```

   Debug APK 产出在 `app/build/outputs/apk/debug/app-debug.apk`。

3. 打对外发布包：

   ```powershell
   .\gradlew.bat :app:assembleRelease -x lintVitalRelease
   # 产物 app-release-unsigned.apk 需用 apksigner 签名后再发布
   ```

应用的 `versionCode` / `versionName` 定义在 `app/build.gradle.kts`，已发布版本的构建号登记在
`version-history.json`；`checkVersionBump`（挂在 `preBuild`）会在构建号重复或未递增时直接失败。

代码按仓库的 [AGPL-3.0](../LICENSE) 发布。Android 端第三方声明见
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)；实际打包进 APK 的许可文本在
`app/src/main/assets/licenses/`。