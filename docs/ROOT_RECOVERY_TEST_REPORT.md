# Root 故障恢复测试报告

## 释放与重建

Helper 的 STOP 和监督器先阻止新 DOWN。已有触点继续由本次 Session 管理，使用确认过的 UP 或 CANCEL 解除责任。超时和丢失的结果归入 `UNKNOWN`。App 保存的旧会话、进程 PID 和启动时间仍用于识别恢复对象。独立恢复探查必须确认旧 Helper 退出或已经隔离、输入 Dispatcher 空闲和无相关触点，并且校验新 Helper 的工作线程回复。连续忙碌或证据不可判定时，释放守卫持续阻断。

| 场景 | 自动化证据 | 状态 |
| --- | --- | --- |
| DOWN 后未能取得结果 | 虚拟后端产生 DOWN 回执中断。调度器取消整个触控流，检查无后续 DOWN。 | PASS |
| UP 回执丢失、UP 和 CANCEL 均失败 | 单元回归检查 UP 不重复提交。真实 Helper 命令循环接假输入后端时，保留受影响触点与 `UNCONFIRMED`。 | PASS |
| 进程退出于 DOWN 或 UP 后 | 传输和会话测试模拟旧进程退出、遗留管道和无可信回执，验证新 Session 阻断后依证据复建。 | PASS |
| App 退出，命令 stdin 仍未关闭 | 实际 Helper 循环检测连接租约失效。分别测试空闲退出和持有 DOWN 后清理。 | PASS |
| STOP 与上传、DOWN、UP 竞争 | 优先命令抢占上传，监督器阻止新 DOWN 并监督期限，当前释放由本 Session 完成。 | PASS |
| PAUSE / RESUME | 已开始的复合音符完成到安全边界，恢复前核对释放状态。后续计时平移，完成计数不重放。 | PASS |
| Dispatcher 超时或持续忙碌 | 监督器冻结未知派发，应用用有限重试检查，忙碌期间拒绝新会话。 | PASS |
| 旧 Session、重复或延迟消息 | Session、Dispatcher、操作与事件进度共同隔离旧回报。旧操作不能提前解锁。 | PASS |
| 双重清理和应用生命周期取消 | 幂等关闭，共享关闭结果。故障压力检查通道线程终止和锁的所有权。 | PASS |
| 恢复期间再次取消 | 在探查 Dispatcher 时取消恢复，验证 `INTERRUPTED`、持久化守卫和新输入阻断。取得空闲证据后重新建立并执行新 Session。 | PASS |
| 同次启动内恢复 Root 输入 | JVM 验证旧会话可靠释放后重建，无证据时持续阻断。2.5 模型未向真机 Dispatcher 注入。 | PARTIAL |
| 真实系统通道和游戏音频 | 本轮范围留到下一阶段。 | DEFERRED |

`RootHelperSessionTest` 以真实命令读写、工作线程和监督器运行 Helper，替换 Android 注入出口和进程终止函数。`RootGestureConnectionTest` 覆盖 ACK/PONG、陈旧帧、管道中断和矛盾的 `END UNCONFIRMED → CLOSED`。`RootSessionRecoveryTest` 验证独立恢复、持久化证据和锁的所有权。

在不支持租约的旧 Helper 上，现有回收仍依赖可验证的进程退出和 Dispatcher 状态。系统输入通道持续不可用时，保留阻断。
