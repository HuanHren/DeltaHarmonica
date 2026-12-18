# Root 连续触控调度器

## 调度契约

现有 MIDI 和曲谱格式保留。`PlaybackPlanner` 生成带来源索引、音键槽位和控制切换的演奏计划。`RootSequencePlanner` 将计划绑定到本次校准坐标，生成音符、音区、半音三类触点和显式释放依赖。应用端编排和 Helper 上传分别校验触点生命周期。

动作时间使用单调时钟和整数毫秒。Helper 以一个时间原点运行演奏，根据实际 DOWN 确认时间计算最短按压时间，根据实际 UP 确认时间计算控制稳定间隔。音符与控制的独立触点可以重叠，依赖控制结果的音符等到释放和稳定后才开始。

```mermaid
flowchart TD
    MIDI[MIDI 解析和单音化] --> Plan[演奏规划]
    Plan --> Compile[音键、控制和释放依赖]
    Compile --> Validate[校验与分块上传]
    Validate --> Helper[Helper 提交并独占执行]
    Helper --> Timeline[按单调时钟选择 UP 或可执行的 DOWN]
    Timeline --> Ledger[登记触点责任和结果]
    Ledger --> Backend[按目标 UID 派发]
    Backend --> Ledger
    Ledger --> Ack[回执、停止和清理]
```

## 时间线与协议

协议 5 在会话、Dispatcher 和操作三层标识下，以每块最多 32 步提交曲谱。每步含原曲谱行、音符目标时刻、与前步间隔和最多三个有类型的触点。触点记录相对 DOWN 时间、最短按住时长、物理槽位和可选前置 UP。「跳过半音」只调整无法用普通键直接演奏的音高，保留每个源索引，并按实际按键重新计算同键间隔和最短按压。Helper 验证整个分块，只有按序收齐并提交才开始执行。

独立的 `PLAY` 命令仅接受一个触点，多触点演奏使用有约束的序列。播放启动要求预检与实际输入后端匹配，后端变化会触发重新预检。App 的逐步回执期限覆盖该步最后一个触点的释放。

生产执行按计划时刻和已确认依赖筛选可派发事件。迟到的 DOWN 受预算限制。小幅偏移可从后续休止中回收，长时间停顿会提前结束。活动音符的 UP 基于其 DOWN 确认后计算，曲尾遵守相同规则。总锁、通信工作线程、Helper 工作线程和监督线程按会话复用。

## 触点证据与控制

Helper 的触点登记表将 Android 指针槽位绑定到 Session、操作和递增事件 ID。动作开始后进入 `DOWN_PENDING` 或 `UP_PENDING`，由输入结果变成 `DOWN_CONFIRMED`、`UP_CONFIRMED`、明确拒绝或 `UNKNOWN`。槽位只有收到可证明的释放结果才能进入下一次生命周期。应用另持久化释放守卫，供进程退出后的检查使用。

STOP 与传输中断进入监督器控制路径。监督器拒绝后续 DOWN，当前触点按证据尝试 UP 或整段 CANCEL。已经尝试过但回执不明的 UP 保留责任。PAUSE 在安全的音符边界生效，保留位置和已执行的控制状态。RESUME 检查触点已释放后，平移后续时钟原点并继续未完成的音符。

连接租约覆盖空闲、上传和执行阶段。命令写入端定期续租，Helper 独立监督到期。已退出或隔离的旧 Helper 仍需释放证据及 Dispatcher 空闲证据。明确的释放回执允许关锁，矛盾回执、忙碌、不可读或不确定证据使播放保持阻断。

## 实现与验证顺序

1. 为上传规则、允许重叠和延迟确认建立回归，接入类型、依赖和边界校验。
2. 用模拟时钟调用生产执行循环，导出计划、派发和确认时间，运行样本和固定种子压力用例。
3. 在 Helper、通道和释放日志的边界验证 STOP、PAUSE、RESUME 与 CLEANUP 的失败路径。
4. 运行 JVM、隔离模拟器、Lint、依赖解析与 Debug、Release 构建，核对正式签名证书。

## rc.2 诊断和恢复补充

独立恢复快照要求 Dispatcher 已启用、未冻结、队列空闲且无相关触点。若服务不可用或状态字段缺失，释放守卫保留。探针还会在相邻样本重新核对旧 Helper 的 PID 和启动时刻。

Helper 在启用 Android `DeltaRootTouch` DEBUG 日志时记录触点尝试。BEGIN 和结果记录以 Session、Dispatcher、操作和事件 ID 关联，并区分计划、事件和返回时刻。原生调用结果不明时保留 UNKNOWN；Dispatcher 受理可与窗口消费记录、游戏发声分别对照。[恢复](RC2_RECOVERY_REPORT.md) · [Root 输入](RC2_ROOT_INPUT_REPORT.md)

## 实现入口与验收样本

`MidiParser` 与 `ScriptConverter` 生成带绝对起止、音区和半音状态的 `ScriptEvent`。`PlaybackPlanner` 负责时间与指法，`PlaybackRunner` 协调播放生命周期。`RootSequencePlanner`、`RootInputConstraints` 和 `RootSequenceProtocol` 连接应用与 Helper。`RootHelperSession` 的执行线程运行两层时间线，`RootDispatcherWatchdog` 监督输入和租约，`RootPointerLedger` 保存指针责任。应用端的 `RootBackend`、`RootGestureConnection`、`RootReleaseGuard` 和 `RootRecoveryProbe` 管理连接、清理证明与恢复。

Android 17 小米的隔离活动覆盖独立执行器、允许的双指、禁止的双指，以及持有音符时传输中断。关闭输入后收到实际 UP，再建立不同的 Helper。Android 16 模拟器复跑设置、曲库与校准回归。旧实现接受了冻结 Dispatcher 的空队列快照，rc.2 新增状态字段检查，原用例失败及复测位于 [恢复报告](RC2_RECOVERY_REPORT.md)。使用 `exports/rc2-evidence` 下的设备日志与 A–M 触点 CSV 复查计划和实际执行。
