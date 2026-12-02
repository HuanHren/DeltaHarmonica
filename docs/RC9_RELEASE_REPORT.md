# DeltaHarmonica 2.4.0-rc.9 验收报告

## A. Miuix 与构建兼容性

- rc.8 基线为 `39f8786`，Miuix 为 `0.9.5-beta01`，Compose Multiplatform 为 `1.12.2`。
- 将 `miuix-ui`、`miuix-preference`、`miuix-blur`、`miuix-material`、`miuix-glass` 统一到 `0.9.5-rc03`，加入同版本 `miuix-icons-symbol`。旧 `miuix-icons`、`miuix-glass-icons` 和 `miuix-shader` 无直接依赖，玻璃材质继续使用 `miuix-material`。
- 根据 rc03 发布的 Android 制品依赖对齐 Compose 和 Android UI 测试库至 `1.13.0-rc01`。保留 Gradle 9.9.1、AGP 9.5.1、Kotlin 2.4.21、JDK 21、SDK 37.2 和 Build Tools 37.0.0。Material Color Utilities 由 Miuix 解析。
- 本机从 Maven Central 下载时收到 403。验证构建使用本地 Gradle 初始化脚本转向 Google 托管的 Maven Central 镜像，仓库中的依赖来源配置无须改动。[Miuix rc03 发布说明](https://github.com/compose-miuix-ui/miuix/releases/tag/v0.9.5-rc03)

## B. 界面与交互

- Compose 功能图标统一通过 `MiuixIcons.Symbol` 渲染。底部导航使用变量字重表达选中态，保留手势、标签开关和主题色。
- 设置详情页使用玻璃顶栏。渐进模糊采样详情的滚动内容，关闭玻璃或设备配置要求降级时使用主题色顶栏。保留设置分区、系统返回和既有偏好。
- 本地曲库默认打开。标题栏采用固定高度，列表滚动时保持位置。排序与搜索拆开，输入改用状态式 TextField。在线筛选切换时清除旧结果。在线曲库与游戏音乐中心共用收藏，下载曲目仍可从本地曲库离线打开。
- 在线曲库保留迷你播放器。完整播放器、迷你播放器与游戏内控制继续使用同一个播放状态。迷你播放器在可停止时提供独立停止操作。
- 游戏校准胶囊与面板拖动按帧合并窗口更新。同一显示环境下取消拖动会保留最后有效位置，旋转会废弃旧手势。校准点和 Root 触控映射沿用 rc.8。

## C. 性能

- 滚动隐藏底部导航使用合并信号。每次滚动事件无需使导航宿主重组。播放控件状态过滤逐音计数和时间帧，进度显示继续独立更新。
- 应用级 Baseline Profile 加入启动、主页导航、曲库、在线搜索界面、完整和迷你播放器、设置及玻璃导航的现有入口。Release APK 内含编译后的 `baseline.prof` 和 `baseline.profm`。规则由源码入口编写，实机基准跑分待测。[Android Baseline Profile 文档](https://developer.android.com/topic/performance/baselineprofiles/manually-create-measure)
- rc.8 历史冷启动记录为 194 ms。rc.9 的冷启动、首帧、切页、滚动 P50/P95、卡顿帧、内存及 Shader/Blur 恢复均待同机对照测量。

## D. 普通指法 1× 演奏

rc.8 的小米实机样本为《老男孩》1× 原调整曲。界面结束时为 463/463，录音首尾约 255 秒。第 5–463 音共 459 个音高与原谱一致。开头四音预期皆为 MIDI 55，混音使录音音高无法确认。末音 MIDI 60 长音已核对。确认片段的平均起音绝对偏差为 19.28 ms，P95 为 48.50 ms。[rc.8 录音验收](RC6_REAL_DEVICE_ACCEPTANCE_REPORT.md#rc8-用户曲谱整曲录音)

rc.9 新增普通节奏、长短音混合及同键重复的 1× 软件回归，贯通 MIDI、脚本、Root 编排与 helper 模拟。覆盖原谱时序、尾部长音释放及开头重复音。rc.9 真机 463 音、开头四音、新曲谱、STOP 和连续播放等待测试。开头复核应以仅采集游戏内声的短录音和原谱逐音核对。

## E. Root 会话与恢复

- 保留 helper、执行线程监督、STOP 控制通道、现有暂停和恢复、播放锁及释放待确认的阻断规则。当前变更保留既有 1×、2× 和半音调度实现。
- 增加了停止后重开会话时迟到的 EVENT/END 回报隔离回归。近似游戏触点回执的测试可用于定位会话错误，实际音高需要游戏音轨。
- 异常恢复的真机证据沿用历史验收。[Root 恢复文档](ROOT_RECOVERY_REPORT.md)

## F. 自动化与静态检查

- rc.8 基线 JVM 421 项通过。复跑 Lint 为 0 错误、81 警告、7 提示。
- 最终 Debug JVM 426 项通过。Release 和 Instrumented 的 Root、编排及浮窗专项分别通过 46 和 46 项，均无失败或跳过。
- Release、Debug、Instrumented 宿主和 Instrumented Android 测试 APK 构建通过。Release Vital Lint 通过，Debug Lint 为 0 错误、81 警告、7 提示。
- 运行时依赖报告中所有 Miuix 制品均为 0.9.5-rc03。Android Compose Runtime 解析为 1.13.0-rc01，Debug 重复类检查通过。
- 本轮按用户安排暂缓操作手机。隔离 Android 测试、实际渲染和游戏内测量需待设备测试窗口。

## G. 候选包与 GitHub

- 版本 `2.4.0-rc.9`，versionCode 6，正式包名 `com.huanhren.deltaharmonica`。
- 本地候选文件为 `exports/DeltaHarmonica-2.4.0-rc.9.apk`。SHA-256 为 `75D388EB329D0D091002F506AA23008BA914BAD54F1D84E995B534CD77E944EF`。
- `apksigner` 验证原 Release 证书，SHA-256 为 `25a5a0a57bae88831d3849721d5f9ce69cd438196b82d704999eac2908739154`。原 keystore 文件摘要与既有记录一致。
- 此前只读检查确认 Xiaomi 23127PN0CC 为 Android 16／API 36，1200 × 2670，480 dpi。正式包为 rc.8，版本码 5。本轮未执行覆盖安装，安装前后数据摘要复核留到实机窗口。
- 代码和报告交付到 `feature/root-continuous-timeline` 的 [草稿 PR #3](https://github.com/HuanHren/DeltaHarmonica/pull/3)。本轮以候选构建交付。[中文更新日志](../CHANGELOG.md)

## H. 暂缓真实游戏项目

| 项目 | 状态 |
| --- | --- |
| 2× 真实游戏演奏与录音 | DEFERRED |
| 半音真实演奏闭环 | DEFERRED |
| 半音真实跳过 | DEFERRED |
