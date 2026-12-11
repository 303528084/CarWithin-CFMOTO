# AGENTS.md

> 本仓库是 [xmz28/CarWithin](https://github.com/xmz28/CarWithin) 的**个人 Android 分支**，只做一件事：
> 把本机 CarLife 画面投到车上仪表，并回传仪表触摸。
>
> 本文件是**任务路由入口**，不是规范全文。按下面的表找到该读的那一篇，不要在这里重复抄写细则。
> 本文件由本分支新增；`UPDATE-PROTOCOL.md:3` 早已引用它。上游若新增同名文件，合并时以本分支为准并人工并档。

## 1. 目录与构建归属

| 路径 | 是什么 | 参与 Android 构建 |
| --- | --- | --- |
| `android/` | **本分支唯一的实现**；Gradle 工程根就在这一层 | ✅ |
| `android/app/src/main/java/com/example/carwithin/` | 主源码（Kotlin + Java 混编） | ✅ |
| `android/app/src/main/java/com/example/carwithin/vendor/carlife/` | CarLife 七通道协议收发 | ✅ |
| `android/app/src/test/java/com/example/carwithin/` | JVM 单元测试，21 个类 / 206 条 | ✅ |
| `App/`、`Sources/`、`Tools/`、`Tests/` | 上游 iOS 代码，只为跟进上游而保留 | ❌ |
| `docs/` | 车型协议适配记录（中文，本分支产出） | ❌ |
| `README.md` | 本分支现状的唯一权威描述 | — |

## 2. 按任务找文档

| 你要做的事 | 先读 |
| --- | --- |
| 接入新车型、改协议行为 | `docs/车型适配索引.md`（PR 编号 / 验收矩阵 / 编号空间）+ `docs/ns125la-adaptation.md`（全仓最好的「车机侧事实表」范例） |
| 查某个 PR 或某轮改动当时怎么做的 | `docs/archive/车型适配整合.md`（过程流水，42 KB，按需再翻） |
| 搞清 PXC 线格式与帧封装 | `docs/凯越450RR曼岛II-协议分析与实现.md`（唯一从 PCAP 到结论的完整证据链） |
| 实车验收怎么测 | `docs/凯越450RR曼岛II-测试与交付.md` 的 6 步复测清单 |
| 版本号递增与发布规则 | `UPDATE-PROTOCOL.md` |
| 从源码构建 | `SOURCE-BUILD.md`（注意其中版本号已过期，见第 5 节） |
| 触摸 / 视频时间线问题 | 本文件第 4 节的链路速查，再进代码 |

## 3. 红线

1. **绝不修改 `App/`、`Sources/`、`Tools/`、`Tests/`。** 它们是上游 iOS 代码、不参与构建；改了会在 `git merge origin/main` 时制造冲突。确需改动时先在提交信息里写明理由。
2. **两个远端分工明确**：`origin` = 上游 `xmz28/CarWithin`，**不推**；`mine` = 自己的 fork `303528084/CarWithin-CFMOTO62`，是发布远端。日常直接在 `main` 提交，靠 `git push mine main` 发布。
3. **已公开的版本不覆盖、不回退、不归零。** 构建号全局递增；同一轮发布重打包或重试上传不重复递增。
4. **新车型一律「新增独立 Profile + 独立连接类」，绝不改动旧编号的字节行为。** 旧实现用快照哈希守护（`Tools/verify_legacy62.py` 是范例）。
5. **未实车验证的能力，菜单文案必须带「（实验）」后缀**，验证通过后才去掉。
6. **只读设备**：不写 BMS 配置。**不复制他人身份材料**（phoneUUID / 公钥 / 签名 / 图片字体），一律用本机生成的 RSA 身份。
7. **不要把「菜单能渲染」当成「兼容性已验证」。** 未实车跑过就不写「已支持」。
8. **gitignore 的本地配置不当垃圾删。** `android/local.properties`（`sdk.dir`）不进 git，删了工作区 `git status` 照样干净，但构建会失去 SDK 路径。清理临时 worktree / 批量删文件前，先确认路径不是仓库工作树本身（见第 6 节的「临时 worktree 纪律」）。

## 4. 链路速查（改代码前先定位在这条链的哪一段）

```
本机 CarLife（7 端口）→ CarLifeLink → SurfaceAvcDecoder(预览)
      → MirrorSession(MediaCodec 重编码) → TailingConnection.sendAvc
      → 仪表 10920；控制面 10930 / 10922 / 10921
触摸：仪表 → MainActivity.onTouchEvent → ProjectionService.touch → CarLifeLink(9340)
```

| 关注点 | 文件 |
| --- | --- |
| 七通道端口、握手消息号、触摸队列 | `vendor/carlife/CarLifeLink.java` |
| 前台服务、锁、状态下发、会话编排 | `ProjectionService.kt` |
| 重编码、CSD 拼装、SPS/PPS 补齐 | `MirrorSession.java` |
| 端口 bind、10930 握手、命令分发、逐帧应答 | `TailingConnection.java` |
| 线格式编解码 | `TailingProtocol.java` |
| 车型设备名匹配与分派 | `DeviceCatalog.java`、`StreamProfile.java` |

## 5. 已知漂移（别照着过期描述做）

| 位置 | 文档写的 | 实际 |
| --- | --- | --- |
| `README.md:56` | compileSdk **36** | 构建脚本是 **37**（`android/app/build.gradle.kts:9`）；`android-37.0` 已装 |
| `README.md:61-63` 的构建命令 | 可直接复制粘贴 | **在 PowerShell 里会失败**：`-Pxxx=yyy` 未加引号时 `-P` 前缀被 PowerShell 剥离，gradle 会把它当成任务名。必须整段加引号，见第 6 节 |
| `SOURCE-BUILD.md:28`、`android/README.md:9,45` | 公开版本 `1.0.7`、标签 `android-v1.0.7` | 该标签**不存在**；实际标签只有 `android-v1.0.0 / v1.1.0 / v1.1.1` |
| `docs/yanyang-bms-experimental.md:37` | 跑 `Tools/test_yanyang_bms.sh` | 该脚本**已删除**（同文档首行自己也说了） |
| `README.md`「PXC / EasyConn」 | 像两套协议 | `EasyConn` 只是 Wi-Fi Direct 设备名匹配前缀（`DeviceCatalog.java:16`），不是协议 |
| `DeviceCatalog.java:19` | — | 春风设备名用宽松正则匹配，注释自己标注「待实车确认后收紧」，**至今未收紧** |

以上除 `README.md` 属本分支外，其余均为上游文件，**不在本分支修改**；修 `README.md` 的 compileSdk 数字属于本分支范围内可做项。

## 6. 环境前置（换机器必看）

```powershell
$env:JAVA_HOME = 'D:\tools\jdk-21'          # 项目要求 JDK 21，注意本机默认 JAVA_HOME 是 jdk-25
$env:GRADLE_USER_HOME = 'D:\tools\caches\gradle'
$G = 'D:\tools\gradle-9.4.1\bin\gradle.bat' # gradle 不在 PATH，必须用全路径
Set-Location D:\AI\cfmotuo\CarWithin\android # 工程根是 android/，不是仓库根

# 关键：-P 开头的参数必须整段加引号，否则 PowerShell 会剥掉 -P 前缀
& $G ':app:testDebugUnitTest' '--tests' 'com.example.carwithin.FramePacingTest' '--offline' `
  '-Porg.gradle.java.installations.paths=D:/tools/jdk-21' '-Pandroid.overridePathCheck=true'
```

- `android/local.properties` 被 gitignore（`android/.gitignore:15`），新克隆必须先写 `sdk.dir=D:/tools/android-sdk`。**它同时也是「本地独有、删了不留痕迹」的典型**：误删后 `git status` 依旧干净，但下一次构建会报 `sdk.dir property in local.properties file. Problem: Directory does not exist`。核实是否被忽略用 `git check-ignore -v android/local.properties`（退出码 0 = 已忽略）。
- `--offline` 只在依赖已预热时可用；全新机器要先联网跑一次。
- 已开 `org.gradle.configuration-cache=true`；遇到诡异失败先加 `--no-configuration-cache` 复测。

### 临时 worktree 纪律（改写历史 / 隔离验证时）

本仓库有把改动放进临时 worktree 单独编译的习惯（拆提交、验证中间态）。踩过一次的坑，按这个来：

1. **临时 worktree 一律建在仓库外的独立目录**（如 `D:\AI\cfm_work`），路径里不要出现 `CarWithin\android`。曾经有一次把 worktree 建到 `CarWithin\android` 上，清理时删掉了整个 Gradle 工程目录连同 gitignore 的 `local.properties`。
2. **删除只对 worktree 根目录下手**：先 `git worktree remove <path> --force`，再确认 `git worktree list` 里已消失；**不要**对含仓库内容的路径做 `Remove-Item -Recurse`。
3. **动任何 `-Recurse` 删除前先打印解析后的绝对路径**并肉眼确认它等于预期目标。
4. **改写历史前先建备份分支**（`git branch backup/<描述> <旧tip>`），改写后核对 `git diff <旧tip> <新tip>` 为空，证明内容没变、只是历史重组。
5. 强制推送用 `--force-with-lease`；被拒时先 `git fetch` 刷新远端引用，**确认远端 tip 仍是你以为的那个**再推。

## 开发约定（oil-dev）

> `文件上限 1300` 是**棘轮**，不是目标。上限只约束 `android/`：现状最差的是 `vendor/carlife/CarLifeLink.java`（1232）、`ProjectionService.kt`（1166）、`MainActivity.kt`（1090），都在这条线之下，规则只负责拦住「继续膨胀」。**新建文件仍应控制在 400 行内**；存量巨型文件只在被大改时顺势拆分，不单独开拆分的活。`App/`、`Sources/`、`Tools/`、`Tests/` 属禁改区，其中存量超大文件（如 `App/ReceiverViewController.swift` 4173 行）**不计入**这条上限。

- 快测：`gradle :app:testDebugUnitTest --tests "com.example.carwithin.{target}" --offline -Porg.gradle.java.installations.paths=D:/tools/jdk-21 -Pandroid.overridePathCheck=true`
- 门禁：`gradle :app:testDebugUnitTest :app:assembleDebug --offline -Porg.gradle.java.installations.paths=D:/tools/jdk-21 -Pandroid.overridePathCheck=true`
- 高风险：`android/app/src/main/java/com/example/carwithin/vendor/carlife/`、`android/app/src/main/java/com/example/carwithin/TailingConnection.java`、`android/app/src/main/java/com/example/carwithin/TailingProtocol.java`、`android/app/src/main/java/com/example/carwithin/MirrorSession.java`、`android/app/src/main/java/com/example/carwithin/DeviceCatalog.java`、`android/app/src/main/java/com/example/carwithin/ProjectionService.kt`
- 禁改：`App/`、`Sources/`、`Tools/`、`Tests/`
- 重构建：`android/**/build.gradle.kts`、`android/gradle/`、`android/gradle.properties`
- 文件上限：`1300`
- 耗时实测：快测 3.9s、门禁 2.8s（暖缓存）；冷构建另计
