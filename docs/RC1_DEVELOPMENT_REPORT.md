# DeltaHarmonica 2.5.0-rc.1 开发验收

基线 `6d91d2347af354e61a739a086f8ae3c6616818f9` 同时对应 `origin/main` 与正式 `v2.4.0` 标签。正式 APK 的签名与公示 SHA-256 已复核。候选分支为 `feature/root-scheduler-2.5.0`，版本码由 7 升至 8，包名 `com.huanhren.deltaharmonica`。[正式 2.4.0](https://github.com/HuanHren/DeltaHarmonica/releases/tag/v2.4.0)

## 审计与实现

| 模块 | 2.4.0 审计结果 | 候选变更 |
| --- | --- | --- |
| 编排与协议 | STEP 主要靠坐标与列表顺序还原，无法判断触点并发是否合法。 | 协议 5 加入目标类型、来源和释放依赖，应用编排与 Helper 上传共同校验。 |
| 时间线 | 连续曲谱统一等前一个触点释放，控制、音符的可并发性无独立模型。 | 区分互斥通道与状态依赖，按实际释放确认选择可运行的 DOWN。按住、间隔和迟到预算分别建模。 |
| 触点证据 | 监督器结束操作时会丢失部分仍可能活动的指针记录。 | 独立触点登记表保留未知责任。矛盾的结束与释放回执继续阻断。 |
| 连接与生命周期 | 空闲和单次手势阶段无法依赖曲谱心跳检测 App 退出。 | 租约覆盖整个 Helper 连接，独立监督器在过期后走停止和清理，再允许按证据重建。 |
| MIDI | 同刻同音高的声部可能按 Note Off 排序。半音跳过后的前置控制可能重复消耗谱面休止。 | 使用稳定的 Note On 顺序和绝对时钟起止，控制优先利用现有休止。解析缓存版本更新，以便重建旧缓存。 |

## 验收

`PASS` 表示该行描述的测试或工程出口已通过。`PARTIAL` 表示覆盖了部分验收路径。`FAIL` 表示已执行且失败。`NOT TESTED` 表示缺少执行证据。`DEFERRED` 表示按本轮范围移交后续验收。

| 范围 | 状态 | 证据 |
| --- | --- | --- |
| 触控规则和离线执行 | PASS | A–M 全部完成，通过 112 个有序触点组合的规则检查。正常路径零活动触点。 |
| 触点清理与恢复 | PASS | 真实 Helper 循环接假后端，另有进程、管道、会话锁、软件 Dispatcher 证据链回归。 |
| 密集曲谱与时序 | PASS | B-full-360 两档均保留 360 音，C-dense-32 保留 32 音并报告物理下限造成的延迟。 |
| 压力 | PASS | 正常及故障会话各 1,000 次，30,000 触控动作和约 34 分钟虚拟时间线。 |
| Debug JVM | PASS | 完整套件 452 项通过，0 失败、0 跳过。 |
| API 36 模拟器 Instrumentation | PARTIAL | 33 项中 32 项通过，设置分类导航用例超时。 |
| Debug、候选 Release、隔离测试 APK | PASS | 三种 APK 构建及隔离测试 APK 生成成功。 |
| Lint | PASS | 0 错误、77 警告、7 提示。通过 Release Vital Lint。 |
| 依赖解析 | PASS | `releaseRuntimeClasspath` 解析成功，仓库依赖版本沿用正式基线。构建使用本机已缓存的 Central 镜像元数据。 |
| 签名 | PASS | 候选 Release 与正式 2.4.0 的证书 SHA-256 一致。 |
| Android 真实 Root 输入与恢复 | NOT TESTED | 本轮离线模型保留未知释放时的阻断。实际系统故障后的恢复需要后续设备证据。 |
| MIDI 中利用控制与音符重叠 | PARTIAL | 引擎验证独立触点并行。控制会否改变已按住音符的音高需要游戏验收，MIDI 依赖控制结果的音符保持释放与稳定顺序。 |
| 游戏实音 | DEFERRED | 1×、2×、实际半音发声和游戏打断行为留待下一阶段。 |

## 模拟器验证方法

使用独立 Android API 36 AVD、回环 ADB 及固定模拟器序列号。测试前核验 APK 包名、签名、版本和 SHA-256，安装后复核设备端 APK 摘要。测试宿主为 `com.huanhren.deltaharmonica.instrumented`，测试包为 `com.huanhren.deltaharmonica.instrumented.test`。33 项选定用例覆盖隔离存储、文档和 MIDI 导入、工作区恢复、校准、产品和 Studio 界面、无障碍状态与在线曲库。

首次合跑出现模拟器 System UI 无响应。后续使用宿主 GPU、4 个虚拟 CPU，等待开机稳定后逐项补测。去重合计 32 项通过。`StudioUiDeviceTest#settingsCategoriesOpenDedicatedPagesAndReturnToSettings` 单独运行仍超过 120 秒。线程栈停在 `openSettingsCategory` 的 `performScrollTo` 调用，由 Compose 测试框架等待 Espresso 空闲。正式 2.4.0 基线（`6d91d23`）的隔离 APK 在同一模拟器上复现相同调用栈。候选版该用例记为超时，整体 Instrumentation 验收为 **PARTIAL**。

| 模拟器制品 | APK SHA-256 |
| --- | --- |
| `app-instrumented.apk` | `ac7b1fbb91f4eead7d8be3b9f11a8f8b414ad38c5cb81eb0007848abbc052c1e` |
| `app-instrumented-androidTest.apk` | `b35e1112af750388c5a3cb28b5ca8675d4a07c10a35def3e3bda26d8a6a45875` |

## APK 校验

| 文件 | APK SHA-256 |
| --- | --- |
| `DeltaHarmonica-2.5.0-rc.1.apk` | `65458cfcfc3cc194b23ea4a9246a0f45ed4be21a4abb168daef96a87640b1aa4` |
| `DeltaHarmonica-2.5.0-rc.1-debug.apk` | `5ba153b5e4c98a1e0e018229d5d015e36e0a08fb3ad025c1be62b08e8622c6e8` |

正式 2.4.0 与候选 Release 证书 SHA-256 为 `25a5a0a57bae88831d3849721d5f9ce69cd438196b82d704999eac2908739154`。

构建入口为 `:app:assembleDebug :app:assembleRelease`，隔离测试制品入口为 `:app:assembleInstrumented :app:assembleInstrumentedAndroidTest`。完整 JVM 与 Lint 分别使用 `:app:testDebugUnitTest` 和 `:app:lintDebug`。

- [触控规则](TOUCH_INPUT_RULES.md)
- [调度器架构](ROOT_SCHEDULER_ARCHITECTURE.md)
- [离线模拟测试报告](ROOT_OFFLINE_SIMULATION_REPORT.md)
- [故障恢复测试报告](ROOT_RECOVERY_TEST_REPORT.md)
