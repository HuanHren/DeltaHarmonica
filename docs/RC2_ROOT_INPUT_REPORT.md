# rc.2 Root 真机输入

## 环境与步骤

小米 23127PN0CC / Android 17 / API 37，Magisk 31.0。先验证 Shell Root 和正式应用的 Magisk 授权记录。测试宿主为 `com.huanhren.deltaharmonica.instrumented`。测试专用 Helper 使用 Shell 已有授权，限定注入目标 UID 为前台隔离活动，触点由窗口尺寸动态生成。

| 样本 | 预期 | 结果来源 |
| --- | --- | --- |
| 8 / 16 音，1× / 2× | 逐音 DOWN 和 UP、同键间隔、短音和长音符合计划 | 隔离窗口实际 MotionEvent，并与逐音时间回执比较。 |
| HIGH、NATURAL、LOW、SEMITONE 与音符 | 每组均出现两个活动触点，控制与音符分别释放 | 用 `ACTION_POINTER_DOWN/UP`、触点 ID 和指针数量核对，按下期间窗口须保持焦点。 |
| 互斥控制、双音键 | Helper 拒绝整次上传，窗口收到零触点 | 使用隔离的合规目标点构造非法时间线。 |
| 暂停、继续、STOP | 暂停在释放边界，主动停止后不再接收下一音 | 对比窗口回调与终态。 |
| 正式应用内校准接收 | 授权后的正式 App 触摸测试应收到实际触点 | 与隔离结果分开登记。 |

首轮 8／16 音样本 **PASS**，触点回调数分别为 36、36、70、70。启用诊断的 8 项合跑 6 项通过，覆盖允许并发、禁止并发、暂停继续和 STOP、十次独立会话，以及 UP 后与活动 DOWN 时断开通信。短曲的重跑出现 1 次目标 UID 拒绝，事件 107 与系统悬浮层和手势监测窗口同时命中。360 音一轮在活动音符期间发生窗口焦点切换，UP 与 CANCEL 未确认。此次合跑标为 **PARTIAL**，结束后的现场快照显示 0 活动触点。第二轮合跑的短曲通过，长序列遇到系统手势监测窗口，后两项因焦点检查中止。随后从桌面分开复测。8 个不同用例均分别通过，保留两轮失败。最终相同开机周期内 Dispatcher 已启用、未冻结、无活动触点且无遗留 Delta Helper。逐触点诊断可在启动 Helper 前启用 Android 标签 `DeltaRootTouch` 的 DEBUG 级别。按 Session、Dispatcher、操作和事件 ID 关联计划时刻、MotionEvent 时刻、输入结果和返回时刻。主动 CANCEL 的计划时刻为空。Dispatcher 受理由 `DISPATCHER_ACCEPTED` 表示，窗口消费证据来自单独的 MotionEvent 回调。

原始证据见 `exports/rc2-evidence/api37-root-case-index.txt`、`api37-root.log`、`api37-root-retest.log`、`api37-root-long-single.log`、`api37-root-focus-retest.log` 及对应 Logcat。故障及复测见 [恢复报告](RC2_RECOVERY_REPORT.md)。
