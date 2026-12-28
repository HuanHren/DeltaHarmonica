# DeltaHarmonica

[![Android CI](https://github.com/HuanHren/DeltaHarmonica/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/HuanHren/DeltaHarmonica/actions/workflows/android.yml)
[![最新版](https://img.shields.io/github/v/release/HuanHren/DeltaHarmonica)](https://github.com/HuanHren/DeltaHarmonica/releases/latest)
[![Apache License 2.0](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

《三角洲行动》Android 口琴演奏助手。支持在线搜谱、MIDI 导入、可视化试听、游戏内悬浮窗校准与自动演奏，可备份和迁移个人曲库。

**[下载 v2.9.0 正式版 APK](https://github.com/HuanHren/DeltaHarmonica/releases/download/v2.9.0/DeltaHarmonica-v2.9.0-release.apk)** · [文件校验值](https://github.com/HuanHren/DeltaHarmonica/releases/download/v2.9.0/SHA256SUMS.txt) · [更新日志](CHANGELOG.md)

## 安装与升级

支持 Android 8.0 及以上版本。最新版也可从 [GitHub Releases](https://github.com/HuanHren/DeltaHarmonica/releases/latest) 下载，请选择以 `-release.apk` 结尾的文件。

- **已安装同签名的 v2.5.1 至 v2.8.4**　直接打开新 APK，确认更新即可。保留原应用和数据。
- **仍在使用 v2.5.0**　旧版签名不同。先导出曲谱、确认文件可用并记录校准和偏好，再卸载旧版、安装新版。卸载会删除应用私有数据。
- **提示签名冲突**　先停止安装并核对来源。不要为绕过提示清除数据。

## v2.9.0 连音优化与实奏模拟

- 在「可视化试听」打开「实奏模拟」，可按当前演奏范围、速度、音区和半音切换试听。若只听到前 8 音或 16 音，请把演奏范围改为全曲。关闭模拟即可按原谱时值试听全曲。
- 模拟只在本机发声，不发送触控。输入后端不可用时按 Root 估算，游戏状态未确认时从自然音区、半音关闭开始。实际延迟和游戏发声可能与模拟不同。
- 「Root 连音优化」默认开启。连续切换时优先保留短音，附近音符最多提前 64 毫秒。若听到漏音或切区异常，可在「可视化试听」关闭此项，再重新预检。

## 在线曲库缓存

Dr-hydra 会保存已浏览的目录页。再次打开时直接读取本机记录，最新发布、日榜和周榜均需手动下拉刷新才能看到更新。浏览详情不会预下载曲谱。连接失败时可点「重新连接」，也可在右上角菜单查看最近的网络请求耗时。

## 界面与手势

在「设置 → 外观与主题」选择「浮动底栏」，打开「液态玻璃」和「实时背景模糊」。实时玻璃需要 Android 13 或以上版本、非低内存设备且系统动画已开启。勾选「简化效果」可关闭动效。宽度至少 840dp 且高度至少 480dp 的窗口会自动使用侧栏。

按住浮动底栏并左右拖动，可看到透镜放大并折射图标和文字。长按曲目或最近播放卡片，操作菜单会从手指附近展开。也可以点曲目右侧的「更多」打开菜单。

在在线曲库顶部下拉可刷新当前目录。上滑迷你播放器展开演奏页，下滑收起。

## 第一次使用

1. **选曲**　在「曲库 → 在线曲库」下载曲谱，或在「导入」选择 MIDI、RMID、JSON 演奏脚本、DFHS1 或仅含一首 MIDI 的 ZIP。
2. **试听**　打开曲目，展开「可视化试听」并点播放。本地试听无需进入游戏、校准或授权输入权限。
3. **校准**　在「设置 → 播放与演奏」选择 Root 或 Android 无障碍输入，在「输入与权限」核对授权。打开「校准与布局 → 游戏内校准」，切到横屏口琴界面，对齐 8 个音键、3 个音区控制点和半音开关后保存。
4. **演奏**　在演奏页或游戏悬浮窗选曲。先用 8 音或 16 音核对音区、半音和节奏，再尝试整曲。随时可点「停止」。

试听和演奏共用「跳过半音」与「等价八度」。前者优先用普通键奏出原音，无法映射时使用低半音的相邻普通音。后者把超出音域的音符移到最近的可用同名音。可在演奏页关闭这些选项。

## 在线曲库

应用中的「切换曲库」和游戏内「音乐中心 → 在线 → 曲库源」共用同一选择。首次打开默认显示光遇琴谱。已下载的曲谱支持离线播放。

| 曲库 | 浏览和搜索 |
| --- | --- |
| Dr-hydra · 最新发布 | 每页最多 50 首，滑到底部或点加载按钮继续。支持全库搜索 |
| Dr-hydra · 日榜、周榜 | 各显示前 50 首，搜索在当前榜单内进行 |
| 三角洲口琴 · TDHP、光遇琴谱 | 分段读取，每批最多 50 首。搜索覆盖已加载曲目 |
| MIDI CN · 游戏音乐、英美民谣、古典音乐 | 选择分类后按需读取，每批最多 50 首。搜索覆盖已加载曲目 |
| Precision MIDI · 三角洲行动 | 保留原有目录读取方式 |

静态曲库中找不到曲目时，可以先加载下一批。若某个来源暂时不可用，可直接切换曲库。Dr-hydra 首次连接时会为本机创建匿名安装身份，无需桌面版凭据。[曲库来源与请求规则](docs/ONLINE_LIBRARY.md)

## 下载目录与备份

打开「设置 → 曲库与导入」。

| 要做的事 | 操作 |
| --- | --- |
| 查看或更改目录 | 打开「下载目录」，查看默认路径或点「选择下载目录」 |
| 迁移已有下载 | 更换目录时勾选「同时转移已有下载」，也可稍后点「将已有下载移到当前目录」 |
| 换机或备份 | 在「完整备份与恢复」导出 `.dhbackup`，在目标设备选择「恢复备份」 |

迁移下载目录只处理在线下载的 `.dfhs` 原谱。要同时保留本地导入、收藏、布局、校准和偏好，请使用完整备份。**备份文件未加密**，请保存到可信位置，恢复前先备份目标设备上的数据。

[设置与校准](docs/settings-and-calibration.md) · [备份内容和恢复规则](docs/LIBRARY_BACKUP.md) · [曲库性能基准](docs/SONG_INDEX_BENCHMARK.md)

## 开发与测试

使用 JDK 21、Android SDK Platform 37.2 和 Build Tools 37.0.0。在 `local.properties` 配置 SDK 路径，或设置 `ANDROID_HOME`。Windows 真机隔离测试脚本还使用 Build Tools 35.0.0。

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug
.\gradlew.bat assembleRelease testReleaseUnitTest lintRelease
.\gradlew.bat assembleInstrumented assembleInstrumentedAndroidTest
```

Debug APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。未配置发布签名时，Release 构建输出 `app-release-unsigned.apk`。正式应用包名为 `com.huanhren.deltaharmonica`。设备测试使用独立的 `.instrumented` 宿主及 `.instrumented.test` 测试包。

[GitHub Actions](.github/workflows/android.yml) 执行 Debug 构建、单元测试、Lint、公开正式包证书校验和 Android 15 模拟器测试。测试报告、Lint 报告、Debug APK 摘要及模拟器输出可在对应运行记录中下载。签名凭据只在本机使用。

[签名与恢复](docs/SIGNING_RECOVERY.md) · [触控规则](docs/TOUCH_INPUT_RULES.md) · [Root 调度器](docs/ROOT_SCHEDULER_ARCHITECTURE.md)

## 许可证

自 v2.9.0 起，本项目原创源代码采用 [Apache License 2.0](LICENSE)（`Apache-2.0`）。[版权声明](NOTICE)和许可证全文也可在应用的「设置 → 关于与诊断」中离线查看。历史版本请参阅相应标签下的许可证。第三方依赖、Gradle Wrapper、游戏标识、外部曲库和曲谱的权利归各自权利人所有，请遵守相应许可及使用规则。
