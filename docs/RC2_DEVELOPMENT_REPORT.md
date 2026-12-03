# DeltaHarmonica 2.5.0-rc.2 开发验收

## 基线和测试环境

PR #5 的 rc.1 Head 为 `e330ee8806e1e961b2492ccd3df00e9016179524`。本地开发工作树原先干净，沿用 `feature/root-scheduler-2.5.0`。远程 `main` 与正式 `v2.4.0` 解引用结果均为 `6d91d2347af354e61a739a086f8ae3c6616818f9`。仓库的两个既有 Tag 为 `v2.3.0` 和 `v2.4.0`。PR #5 起始状态为 Draft。

rc.1 在正式主线之上有六个提交，依次修改 MIDI 排序和选段时值、类型化触点和释放依赖、离线时间线回放、指针与租约恢复、候选版本和验收报告。此前记录有 452 项 Debug JVM、30,000 次模拟触控、A–M 样本和 API 36 的 32/33。小米实际系统为 Android 17 / API 37。API 36 回归运行于 Pixel 6a AVD。[rc.1 报告](RC1_DEVELOPMENT_REPORT.md)

## 测试步骤、预期和实测

1. 核对本地工作树、远程 Head、Tag 和正式版；保留主线及已有测试。
2. 用 rc.1 隔离 APK 单跑设置分类原用例并采集线程栈。原用例在本次运行约 41 秒通过。历史的 120 秒超时在这次单跑中未复现。
3. 线程栈显示 Espresso 等待 Compose IdlingResource，主线程正在推进测试时钟并执行 Navigation 动画的 Lookahead 测量。测试在返回时显式等待上一个详情页的语义树退出，在分类行可见时直接点击。保留分类详情、返回、二级页面及诊断展开收起断言。三轮 rc.2 API 36 合跑均为 33/33，其中一轮使用最终导出的 APK。
4. 为被禁用、冻结、缺字段或报告矛盾的 Dispatcher 编写恢复用例。旧逻辑将禁用状态认作可恢复。修复后，恢复必须见到活体快照中的启用与未冻结状态。
5. 增加可选的触点时间线日志、真实窗口的允许并发与禁止并发测试、持有 DOWN 时断开传输的测试，以及固定种子的 10,000 次离线故障与重建循环。
6. 完成 Debug、Release、Instrumented JVM 各 455 项，Lint 0 错误，保留 A–M、30,000 次模拟动作和基线失败记录。
7. 原签名 Release 候选覆盖安装，核对版本、摘要和权限，冷启动。安装保护和分环境结果见对应专项报告。

## 交付与证据

- [安装与设备](RC2_REAL_DEVICE_TEST_REPORT.md)
- [Root 输入](RC2_ROOT_INPUT_REPORT.md)
- [半音实音](RC2_SEMITONE_ACCEPTANCE_REPORT.md)
- [连续演奏](RC2_PLAYBACK_TIMING_REPORT.md)
- [恢复](RC2_RECOVERY_REPORT.md)
- [性能与自动化](RC2_PERFORMANCE_REPORT.md)

最终游戏证据覆盖 1× 半音完整、半音跳过和《老男孩》463 音，以及 2× 半音 8 音和《老男孩》16 音。2× 整曲触点齐全，录音确认 429 音，另有 34 音待复核。真机隔离 8 个用例均在分批复测通过，最后的系统快照显示无触点和 Helper 遗留。

原始日志、签名和 APK 摘要以及可复跑的半音样本保存在工作树的 `exports/rc2-evidence`。私人曲库文件名与摘要清单保留于本机验收目录。
