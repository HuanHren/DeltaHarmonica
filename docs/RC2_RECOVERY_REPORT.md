# rc.2 Root 会话恢复

## 故障、修复与复测

rc.1 的释放证明已核查旧 Helper、队列与触点。API 36、37 的实机格式还分别报告 `DispatchEnabled` 和 `DispatchFrozen`。新增 JVM 用例模拟 Dispatcher 队列为空但被禁用。旧逻辑返回 `CONFIRMED`，测试失败。修复要求活体快照包含且只有一组 `DispatchEnabled: true` 与 `DispatchFrozen: false`。冻结、禁用、缺失、矛盾或仍有活动触点时保留恢复锁。

| 测试样本 | 预期 | 证据 |
| --- | --- | --- |
| 禁用、冻结、缺项、矛盾的 Dispatcher | 无法确认恢复 | **PASS**。新增用例在修复前失败、修复后通过。原始失败日志为 `recovery-red.log`。 |
| 固定种子 10,000 次离线故障 | STOP、传输中断、DOWN 或 UP 回执丢失、CANCEL 未确认时隔离旧会话，根据独立证据允许替代会话 | **PASS**。生产时间线和恢复探针接入虚拟输入和进程观测。种子 2425555，五类分别执行 2,053 / 2,029 / 2,008 / 1,959 / 1,951 次。 |
| 小米隔离窗口 | 长音活动时关闭测试 Helper 的通信输入，接收实际释放后再建立新 Helper | **PASS**。持有音符 17 ms 时收到提前 UP，旧 Helper 报 TRANSPORT_LOST，替代 Helper 完成下一音。设备启动会话未变。 |
| 空闲隔离 Helper 真实硬退出 | 仅结束本次测试进程，后继执行器可就绪 | **PASS**。核对 PID、启动时钟、类名和唯一 Session 后终止自己的隔离 Helper。没有收到旧会话的清理回执。两次活体系统快照证实 Dispatcher 已启用、未冻结且无触点和排队。新 Helper 返回 PONG 与 CLOSED，设备启动会话未变。该场景未发送触点。 |
| 游戏内用户 STOP 再启动 | 播放未结束时停止，清空触点，可开始新演奏 | 小米 1×《老男孩》首次在 14/463 处用户停止，结果 STOP_CONFIRMED，清理 ACKNOWLEDGED，随后在同次开机建立另一 Session。 |
| 隔离宿主进程重建 | 结束隔离 APK 进程后在同次开机执行新的 Root 会话 | **PASS**。强制停止隔离宿主后重建，互斥拒绝和活动 DOWN 时断开通信两项通过。 |
| 正式应用在活动 DOWN 时硬退出、系统服务挂起 | 持续阻断直至取得证据 | **NOT TESTED**。持续忙碌、回执不明和系统超时由 JVM 故障注入覆盖。 |

正常 STOP 排空活动触点。关闭后旧 Session 的回执保持隔离。复测分开记录正常 EOF、持有 DOWN 时 EOF、进程崩溃模拟和 Android 原生服务状态。测试未修改系统 Dispatcher。原始日志和虚拟样本位于 `exports/rc2-evidence`。
