# 浅色界面重构（v4 晨雾）落地记录

这一提交把 `_out/design/v4` 的方案 B「晨雾」实现进 `android/`，并把上一提交（`ae0134b`）里的
界面代码按最终设计重排。规格与截图见 `_out/design/v4`（design-notes.md / android-implementation.md）。

## 改了什么

- `ui/theme/Theme.kt`、`ui/theme/Type.kt`：换成浅色 lightColorScheme（晨雾绿 + 浅灰底），
  补 surfaceContainer* 去掉菜单/弹窗的紫色默认底；字阶放宽。
- 新增 `ui/Cockpit.kt`：品牌线稿 BrandGlyph、分组标题 SectionHeader、圆点状态 StatusPill、
  仪表环 GaugeRing、主/次按钮 PrimaryAction / GhostAction。
- 新增 `ui/HomeScreen.kt`：预览与状态环合并成一块「仪表屏」，屏角标分辨率/状态、
  屏底一行读数；支持三种排版（HomeLayout）。
- 新增 `ui/OutputScreen.kt`：连接方式改成细下划线页签，分组/行沿用新样式。
- `ui/SettingsUi.kt`：从旧座舱样式改成 iOS 内嵌白卡（圆角 12、阴影 5dp，行高 64、图标 22
  不再套底板），新增 RowNote。
- 新增 `ui/VehicleUi.kt`：车辆分组（当前车辆、扫码、手动热点、连接方式、切换/改名/删除）。
  这是上一提交里「车库能力」的界面部分，随界面重构一并迁入。
- `MainActivity.kt`：顶栏 56dp（品牌符号 / 居中标题 / 设置），首页不再整体滚动，
  按 HomeScreen / OutputScreen 拆分；设置页补「音频」「车辆」两组与「外观」页样式开关。
- 资源：`res/drawable/ic_carwithin_mark.xml`、`ic_launcher_bg.xml`、`drawable-nodpi/*.png`、
  `mipmap-anydpi-*` 换成晨雾绿图标（自适应图标 = 渐变底 + 白色前景）。

## 为什么 VehicleUi 落在 2/2

1/2 把车库能力（Vehicles.kt / ProjectionService API / ScanActivity）先落了地，但没有接界面：
那一步编译能过。`VehicleUi.kt` 本身就是 Compose，又依赖 `Group/Setting/Rule`——而它俩在
1/2 里还是旧样式、在这个提交里才换新，所以放到这里一次写对，不在中间态重写一遍。

## 顺带修掉的接线问题

- `ScanActivity` 里 CameraX 的 `androidx.camera.view.PreviewView` 与项目自己的
  `ui.PreviewView` 同名，从 `MainActivity` 移出后不再靠「private 可见性」躲过冲突，改为
  `import androidx.camera.view.PreviewView as CameraPreviewView`。

## 合并比例的三种排版（设置 → 外观（实验）→ 首页样式）

| 变体 | 环 | 屏角 | 读数行 |
| --- | --- | --- | --- |
| 合并版（默认） | 206dp，待机整环 | 左上分辨率 + 右上状态 | 屏内底部一行 |
| 大环 + 只留状态 | 244dp | 只留右上状态，不显示分辨率 | 屏内底部 |
| 读数移回页面底部 | 206dp | 分辨率 + 状态 | 移出屏外，摆在屏下方 |

选择存在 SharedPreferences `projection` / `home_layout`（0/1/2），重进不丢。

## 验证到哪一步

- `:app:testDebugUnitTest :app:assembleDebug`（离线、JDK 21）通过。
- 模拟器（Pixel 6 / API 34）逐页看过：首页待机（三种排版都切过）、设置、仪表投屏、
  诊断与实验、关于、扫码页（含粘贴面板）。
- **未验证**：真实投屏（没有车机）、投屏中画面、全屏预览、扫码识别成功路径、
  真机（尤其屏高≠2400 的机型）。扫码页相机在模拟器上是黑屏（CameraX 开后摄有日志但无画面），
  属模拟器限制，真机需实测。
