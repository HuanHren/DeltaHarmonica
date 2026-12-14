# DeltaHarmonica

Android 游戏口琴演奏助手。可搜索和下载公开曲谱，也可导入 MIDI、RMID、JSON 演奏脚本、DFHS1 或包含单首 MIDI 的 ZIP。曲目保存在本地，使用已校准的 12 个目标通过 Root 或 Android 无障碍演奏。应用界面使用 Jetpack Compose 和 Miuix，支持在游戏悬浮窗内选曲、试听和演奏。

## 下载

[正式版下载](https://github.com/HuanHren/DeltaHarmonica/releases/latest) · [更新日志](CHANGELOG.md) · [2.5.1 发布验收](docs/RELEASE_2_5_1_REPORT.md)

> **从 GitHub v2.5.0 升级需要先备份，再卸载旧版、安装新版。** 该版本与 v2.5.1 的签名不同，无法直接覆盖。请先导出要保留的曲谱，确认备份可用，并记录校准和偏好设置。卸载会清除应用本地数据。使用新签名的同包名版本可直接覆盖升级，无需卸载。

## 使用

1. 在「设置 → 播放与演奏」选择演奏后端。在「输入与权限」检查 Root 授权、无障碍服务、悬浮窗及实际输入状态。
2. 从首页进入导入页并选择文件。MIDI 可选择旋律轨道、单音化策略和移调。符合格式的 JSON 演奏脚本可直接加入曲库。
3. 从「设置 → 校准与布局」打开游戏内校准，再进入横屏口琴界面。点开悬浮胶囊，对准 8 个音键、3 个音区控制点和半音控制点后保存。
4. 从曲库进入「演奏」，或打开游戏悬浮窗后直接选曲。选择 8 音、16 音或整曲，以及 1× 或 2×。确认游戏音区、半音和校准后开始演奏。
5. 演奏时可使用屏幕上的停止按钮。「播放与演奏」中可以管理音量减停止和无障碍音量加暂停。

[设置与游戏内校准指南](docs/settings-and-calibration.md)

## 在线曲库

从「曲库 → 在线曲库」进入，可以按曲名、作者、上传者或标签搜索。打开详情后，可以调整单音化策略和附加移调，选择「下载」保存曲谱，或选择「下载并演奏」保存并进入现有播放器。演奏沿用游戏校准、音区与半音同步和开始确认流程。详情页收藏的曲谱会在应用和游戏内音乐中心同步。

在线曲谱使用 DFHS1，下载后即加入本地曲库，可在断网时从本地列表或游戏悬浮窗选曲。清除在线缓存只清理目录和详情缓存。遇到音域或布局不适配的曲谱，播放器仍会显示转换警告，并按原有规则阻止存在未映射音符的演奏。

曲库来自 Dr-hydra 的公开 CloudBase 目录。可用曲目以该目录为准。接口、格式和验收范围见 [在线曲库技术文档](docs/ONLINE_LIBRARY.md)。

## 游戏内音乐中心与正式版更新

打开游戏悬浮窗后，进入「音乐中心」即可搜索公开曲谱、查看详情、下载、收藏和打开最近播放。演奏时，在校准布局留出空间的情况下可以直接浏览曲库。授权状态和版本更新分别在「输入与权限」和「版本更新」中查看。

[游戏内音乐中心与验收说明](docs/IN_GAME_MUSIC_CENTER.md)

本地曲目的操作菜单支持收藏与取消收藏，「筛选与排序」可以仅显示收藏。已下载在线曲目的收藏也会在在线曲库和游戏内音乐中心显示。

## 构建

使用 JDK 21、Android SDK Platform 37.2 和 Build Tools 37.0.0。在 `local.properties` 配置 SDK 路径，或设置 `ANDROID_HOME`。Gradle Wrapper 固定在 9.9.1，项目使用 AGP 9.5.1、Kotlin 2.5.0、Compose 1.13.0 和 Miuix 0.9.5-rc06。隔离测试脚本还会用 Build Tools 35.0.0 核验 APK。

当前 Gradle 配置在初始化时读取 Gradle 用户目录的 `gradle.properties`。签名配置项为 `DH_RELEASE_STORE_FILE`、`DH_RELEASE_STORE_PASSWORD`、`DH_RELEASE_KEY_ALIAS` 和 `DH_RELEASE_KEY_PASSWORD`。配置和值应保存在仓库外。正式应用的覆盖更新需要沿用原签名证书。

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug
.\gradlew.bat assembleRelease testReleaseUnitTest lintRelease
.\gradlew.bat assembleInstrumented assembleInstrumentedAndroidTest
```

Debug APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。配置签名后，Release APK 位于 `app/build/outputs/apk/release/app-release.apk`。

## 测试与数据

正式应用包名为 `com.huanhren.deltaharmonica`。设备自动化使用独立的 `.instrumented` 宿主和 `.instrumented.test` 测试包。两者均无桌面入口，使用隔离目录及无特权输入环境。Gradle 设备任务受保护，指定真机的隔离测试由 `scripts/safe-device-runner.ps1` 执行。

校准坐标以当前方向完整默认显示屏为参考系，坐标范围为 `[0,1]`。草稿必须显式保存才会写入校准布局。演奏使用现有导入事务、曲库、规划器与执行器。应用内进度来自输入派发和回调。

历史验收记录见 [Miuix 界面改造](docs/miuix-ui-overhaul-final-report.md)、[F1 输入验收](docs/f1-root-acceptance.md) 和 [F2–F4 验收](docs/f2-f4-final-acceptance.md)。

2.4.0 的验证和分支来源见 [验收报告](docs/RELEASE_2_4_0_REPORT.md) 和 [分支整合记录](docs/BRANCH_INTEGRATION_2_4_0.md)。
