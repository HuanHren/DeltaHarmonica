# DeltaHarmonica 优化与验收记录

2026-12-17 至 12-18 · 基线 `52eeefb` · 分支 `refactor/ui-ux-rebuild` · 2.6.2 工作区

**结论**　已修正「跳过半音」导致的漏音，同时修改停止与派发、双控制、曲库和校准。手机测试仅使用隔离宿主。真实游戏发声、跨应用触摸和生产升级仍需单独验证。

## 跳过半音的实际行为

开启后，能用普通键演奏原音时优先保留音高。当前乐器的半音开关会把基础键升高一个半音，遇到无法直接弹出的音时采用该键关闭半音后的音高。两侧等距时固定选择较低的普通音。举例来说，C4、C♯4、D4 会弹成 C4、C4、D4，相邻两次 C4 分开按下。关闭开关后恢复 C4、C♯4、D4。

- 只改当次演奏计划，保留原始曲谱、选段、每个源索引、谱面起音、时值和真实休止。卷帘分别显示原音和实际演奏音，预检与悬浮窗显示调整数量。无法映射的损坏脚本继续按现有规则阻止正式演奏。
- 实际触摸仍遵守按压、同键重触发和音区切换的时序约束。密集曲段可能延长或缩短按压，预检会显示警告。游戏半音状态需已关闭并同步。
- 2 倍速的 MIDI 样本 L 从索引 1 开始选 5 音。原音为 63、53、75、62、51，计划音为 62、53、74、62、50。53 改用同音高普通指法。谱面相对起音为 0、128、233、413、1964 ms。离线 Root 模拟完成 5 个音，结束触点为 0。历史发布报告中的休止行为仅适用当时版本。

## 范围和取舍

- 此次修改基于现有工作分支，保留包名、版本号、签名配置和发布设置。真机自动化仅针对无桌面入口的隔离测试包。
- 依据 README、2.6.2 变更、Gradle 和源码判断现状。历史设计与实机报告只用于对照。遵循 [触点互斥规则](../TOUCH_INPUT_RULES.md)、[Root 调度边界](../ROOT_SCHEDULER_ARCHITECTURE.md)、[校准约定](../settings-and-calibration.md) 和 [音频设计](../MELODICA_AUDIO.md)。保留 Kotlin、Compose 1.13.0、Miuix 0.9.5-rc06、现有数据格式和权限确认机制。
- 先审查、跑基线，随后分别改引擎、播放器和曲库。主代理负责预检、服务、持久化、设置、整合和验收。并发上限包括主代理共四个席位，初审三位子代理分担六项职责，开发后交换审查范围，另启视觉、安全、测试三位复核。
- [Android 边到边规则](https://developer.android.com/develop/ui/views/layout/edge-to-edge) 属于平台行为。项目 target 35，在 Android 15 及以上须处理系统栏覆盖。保留主界面安全边距与校准全屏物理坐标的区别。[48 dp 触控目标](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) 是无障碍设计规范，不能据此断言每个厂商控件的实际命中面积。手势遵循 [Compose 事件消费与取消](https://developer.android.com/develop/ui/compose/touch-input/pointer-input/understand-gestures)。结合 [Miuix rc06](https://github.com/compose-miuix-ui/miuix/releases/tag/v0.9.5-rc06) 与 [Slider 源码](https://github.com/compose-miuix-ui/miuix/blob/v0.9.5-rc06/miuix-ui/src/commonMain/kotlin/top/yukonga/miuix/kmp/basic/Slider.kt)，保留原生离散速度滑块。减卡片、将试听移到同步前、状态分行属于产品选择。

## 独立审查和返工

|职责|审查结论及处置|
|---|---|
|UI 规范|标准与交互代理发现卷帘只能触控、试听和演奏的停止语义相近。补可调进度和独立标签，保留系统返回层次。新增 Root 启用无障碍前的用途、撤销说明和确认。|
|视觉设计|设计代理指出元数据徽标过多、首页推荐不准确。独立复审实机深浅、网格及横屏，退回了横屏同步截断、重复入口、深色开关和两个停止按钮。前三项已有二轮图。隐藏闲置试听停止键后复测通过，终版三张原图经独立复核，横屏大字的范围选项仍需滚动查看。|
|UX 与触摸|交互代理验证播放器下拉、与纵滚冲突的横拖。复审又发现拖动转双指时丢失播放意图。仅允许前台、仍为同一暂停状态时继续，停止或换曲优先。悬浮速度取消和校准取消均补回归。|
|架构|初审发现 ViewModel 与服务持有不同版本布局、元数据反复扫描。复审要求在实际使用前再读持久化布局。采用事务内比较和主线程互斥，合并重复加载。AppViewModel 和服务仍然较大。|
|核心逻辑|引擎代理复现回调后继续派发和互斥控制同时按下。交叉审查追加过时计划、授权失效、忙碌拒绝、旧测试清理覆盖新测试防护。按用户补充说明调整半音处理，独立复核预检、试听、同键重触及输入约束。未改 Root 协议、MIDI 音高表、节拍换算或半音默认值。|
|性能与稳定性|审查指出警告匹配、诊断快照和大列表的主线程代价。独立测试复跑 124 项、用 256 MiB 堆做 10 万音符规划、检查安装保护，并发现八度错误提示叠层。该处已改为纵向排列。|

## 问题清单与验收依据

风险列指修改本身可能引发的副作用。代码推断、自动化复现和设备观察分别标注。

|级别|位置和发现依据|用户影响|措施及修改风险|验收|
|---|---|---|---|---|
|P0|OnlineLibraryScreen 的固定键与合法标签 all 同名|同屏重复键存在崩溃风险|固定项单独命名，低风险|带 all 的隔离目录可打开并搜索，原版未录得崩溃|
|P0|PlaybackRunner 回调可同步请求停止或令环境失效，原测试新增后失败|已停止仍可能多发一次输入|派发前复核取消、停止、环境和原 2 秒门限，风险为繁忙时提前停奏|PlaybackSafetyTest 覆盖控制、音符及连续入口|
|P0|LayoutRepository 原保存只验证 JSON 可解码，两个编辑端可能覆盖彼此|旧草稿覆盖较新校准，旧坐标误触|DataStore 同一写事务比较基线，存在冲突时保留数据并需重新打开编辑器|LayoutRepositoryTest 覆盖空基线及同时间不同内容，真实并发浮窗待验|
|P1|PlaybackPlanner 以音高集合筛掉必须使用半音键的音符|漏音，全半音选段变空|按原索引保留事件，重新选择普通指法。替代音与原音可能相差半音|VisualPreviewTest 先复现空选段，PlaybackPlanTest、EquivalentOctaveTest、PlaybackRunnerTest、ScorePreparationFixtureTest 覆盖同音指法、等价八度、重复按键及曲尾|
|P1|PlaybackPlanner 与组合手势模型允许音区、半音同时按下|控制互斥被破坏|正式预检双切换改为整段分离并提示，执行器拒绝不安全计划。切换密集时演奏会变慢|8 项引擎回归含冲突、停止、过时控制，Root 及单切换保留|
|P1|CalibrationOverlayService、AppViewModel 使用内存布局，倒计时和等待游戏留下状态变化窗口|使用旧坐标或卡在等待|派发前复核持久化布局，拒绝时清 pending。输入测试期间阻止重入，清理完成再解除。增加一次读取可能延迟启动|代码交叉复核、隔离保存与重建。真实授权和游戏待验|
|P1|PlayerScreen 在卷帘或滚动后看不到正式停止|误停试听，实际演奏继续|固定工具栏演奏停止，闲置试听停止在不可编辑时隐藏。窄屏需留出标题空间|内存等待会话只取消一次且保留试听位置。真机断言确认闲置试听停止按钮不存在|
|P1|PianoRoll、PlayerSheetDrag 方向判断和换指不完整|滚动误定位、取消后误恢复|系统 slop、主轴锁定、取消清理、卷帘逐层返回。边界手感仍需多机测试|PlayerInteractionTest、真机取消及定位、迷你播放器展开收起|
|P1|TargetMarker 拖动中直接改草稿，SeekBar 取消仍回调结束|中断后改变校准或速度|标记只预览，抬手提交，取消时回退。风险为手势中断丢弃本次位移|中间版真机取消断言失败，修复后拖动、取消、保存、重建及横竖屏速度取消通过|
|P1|OnlineLibraryScreen 请求按引用比对且标签初始空，LibraryScreen 进搜索即回顶|快速查询可能停在加载，返回丢上下文|请求独立状态、目录就绪后验证标签、浏览和搜索独立位置。恢复时机较复杂|隔离搜索、切换、重试、离线及取消通过，深滚动进程重建待验|
|P1|OnlineLibraryRepository 请求登记先调度 IO，缓存清除前后任务共键|并发重复请求、清理后仍复用旧内容|先登记再由共享 IO 工作，按缓存代数区分请求并约束写回。清理边界允许两批请求并存|本地 HTTP 真实并发，清理回归由超时转通过|
|P2|强制刷新会复用普通请求，已取消的响应仍可能写入|强制刷新拿到旧谱或丢失新缓存|按普通读取与刷新分别合并，刷新等待旧请求结束，写锁内复核取消。慢请求可能推迟刷新|旧实现返回旧值，另复现旧写覆盖和旧删除。修复后仓库与缓存测试连续 5 轮通过|
|P1|MusicCenterState 解码失败后以空表回写|原在线收藏可能被覆盖|损坏时拒绝写入并反馈，风险是损坏期间不可新增收藏|隔离损坏快照、恢复及应用和音乐中心同步|
|P1|PlaybackPreparation 每音复制最多 1024 条诊断记录，服务直接清表未刷新快照|额外分配、跨曲残留|版本变化驱动可见订阅者取快照，完整清空。打开诊断页仍有复制成本|GestureTimingTest 验证上限、初次订阅、旧快照及清空|
|P1|服务逐项线性搜旧警告，GamePlayerPanel 和播放器诊断遍历超大列表|等待游戏时卡顿、界面内存压力|后台集合匹配，浮窗每页 12 条，诊断每页 50 条，保留全部内容。翻页增加操作|十万项分页边界和规划压力测试，超长警告浮窗未实测|
|P2|SongLibraryRepository 扫描两遍，重命名重新验证全库|大库单项编辑慢|单次扫描，已加载曲目只改目标行，已知损坏状态保留到全量刷新。外部新损坏在刷新时发现|12 首测试中重命名读取 2 次，验证刷新仍发现损坏|
|P2|HomeScreen 无播放史时显示最近、损坏项可能被推荐，网格入口重复|首次操作难理解|区分首用、历史和当前，排除损坏候选，网格状态并入磁贴。布局高度改变|三布局、首用和双主题截图|
|P2|SettingsSearch 漏八度，概览似筛选按钮，设置页 Root 启用缺说明|难定位，误开服务|索引加入八度，概览指向优先操作，敏感入口增加确认。多一步仅用于授权|搜索单测和隔离设置，授权执行未测试|
|P3|横屏播放器同步行省略、深色开关低对比|半音状态难读|同步说明分行、开关使用主题强调色，窄屏可能需滚动|二轮与最终横屏实机截图|

## 真机截图

小米 23127PN0CC，API 37，隔离宿主、测试曲库和内存模拟的状态。下列为同设备同用例的原图。曲目 ID 由每次运行生成，封面配色会随 ID 改变。系统媒体音量为各轮读取值。空库样本仍可能带有隔离测试的已保存布局。未使用个人曲库、游戏截图或正式包数据。

|场景|基线|第二轮|
|---|---|---|
|工作台 · 浅色|[原图](before/home-workbench-light.png)|[原图](iteration2/home-workbench-light.png)|
|工作台 · 深色|[原图](before/home-workbench-dark.png)|[原图](iteration2/home-workbench-dark.png)|
|网格首页|[原图](before/home-grid-light.png)|[原图](iteration2/home-grid-light.png)|
|曲库 · 最近与列表|[原图](before/library-recent-light.png)|[原图](iteration2/library-recent-light.png)|
|本地空库|[原图](before/library-empty-light.png)|[原图](iteration2/library-empty-light.png)|
|播放器 · 浅色|[原图](before/player-light.png)|[原图](iteration2/player-light.png)|
|播放器 · 深色|[原图](before/player-dark.png)|[原图](iteration2/player-dark.png)|
|横屏大字号|[原图](before/player-large-font-landscape.png)|[原图](iteration2/player-large-font-landscape.png)|
|设置总览|[原图](before/settings-index.png)|[原图](iteration2/settings-index.png)|
|横屏悬浮播放器|[原图](before/overlay-landscape-expanded.png)|[原图](iteration2/overlay-landscape-expanded.png)|

|工作台首页|本地曲库|横屏大字播放器|
|---|---|---|
|![原首页](before/home-workbench-light.png)|![原曲库](before/library-recent-light.png)|![原横屏](before/player-large-font-landscape.png)|
|![新首页](iteration2/home-workbench-light.png)|![新曲库](iteration2/library-recent-light.png)|![新横屏](iteration2/player-large-font-landscape.png)|

第二轮另有 [空曲库首页](iteration2/home-first-use.png)、[在线标签](iteration2/online-catalog.png)、[卷帘定位](iteration2/visual-preview-idle.png)、[模拟等待时的停止入口](iteration2/player-live-stop.png)、[窄窗大字](iteration2/overlay-landscape-narrow-large.png)、[校准面板](iteration2/calibration-landscape-position.png)。12 月 18 日再次验证，等待演奏期间右上角保留可用的停止演奏按钮，试听区隐藏闲置的停止按钮。

|第二轮等待演奏|最终等待演奏|最终单个半音试听|
|---|---|---|
|![两个停止入口](iteration2/player-live-stop.png)|![保留演奏停止](final/player-live-stop.png)|![原音和实际音高](final/preview-semitone-retuned.png)|

单个半音的测试直接注入内存音符，页面标题沿用测试宿主先前的模拟曲名。该图用于核对 C♯4 → C4、262 Hz、MIDI 60 和 400 ms。

最终截图还包括 [大字横屏](final/player-large-font-landscape.png)、[卷帘定位](final/visual-preview-idle.png)、[播放器](final/player-light.png) 和 [窄窗浮层](final/overlay-landscape-narrow-large.png)。

## 验证与性能

|阶段|实测结果|
|---|---|
|改动前|Debug 和两种隔离 APK 构建通过。JVM 526 项，Lint 0 错误、112 警告、7 提示。隔离套件 35 项通过。|
|红灯复现|首次定向 14 项中 5 项失败，包括 4 个派发与控制问题和曲库读取。下一组 102 项中 3 项失败，分别为旧校准覆盖、诊断残留、八度不可检索。|
|第一轮|JVM 540 项通过。扩至 37 项真机隔离测试通过。Lint 报告阶段出现资源区间越界，发生在资源修改期间，未屏蔽检查。|
|取消回归|新加拖动取消断言，旧实现 37 项中 1 项失败，草稿坐标确实发生变化。修复后同例通过。|
|第二轮|37 项真机通过。含模拟演奏等待、55 首曲库、网络故障夹具、权限缺失、深浅色、横竖屏、返回、Activity 重建、速度取消及校准。Lint 正常。JVM 540 项中 1 项请求合并用例出现两次 HTTP 请求，随后新增清缓存并发用例，在旧逻辑上超时。|
|追加回归|[强制刷新](final/force-red2.txt) 返回了普通请求的旧值。[取消与半音](final/semitone-red.txt) 共 3 项在旧实现上失败，两项涉及缓存，一项为全半音试听变空。[定向回归](final/semi-check.txt) 通过。中间两次 Gradle 运行共用输出目录，其中一次报告文件缺失，未计为通过。最终构建单独执行。|
|最终电脑验收|[Gradle 构建日志](final/build.txt) 显示 assembleDebug、assembleInstrumented、assembleInstrumentedAndroidTest、testDebugUnitTest、lintDebug 全通过。JUnit XML 共 **546 项，0 失败、0 错误、0 跳过**。Lint **0 错误、113 警告、7 提示**，包括未使用资源、旧组件签名、RTL 和新增的 SeekBar 触控监听提示。该监听不消费事件，仍由原生控件处理点击。|
|独立复测|在线模块前期定向 43 项通过。[同曲请求与缓存](online-cache-repeated-junit.txt) 独立运行 5 轮，每轮 11 项。[新增取消防护后](final/online-refresh-after-cancel-junit.txt) 再运行 5 轮，每轮 14 项全部通过。另有 [124 项抽测](iteration1-standalone-junit.txt) 和 [10 项安装输入保护离线检查](iteration1-input-test.txt)。重复运行不重复计数。|
|最后真机验证|[最终隔离包与用例结果](final/device.txt) 和 [逐项记录](final/device-tests.tsv)。12 月 18 日恢复设备验收，半音调整前后各通过 37 项。最终版用例核对混合谱、单独半音、开关恢复和原音标签，模拟等待演奏时确认试听停止键不存在。保留 APK 摘要、签名和清单、设备身份、正式包及计数保护，追加两项无声试听用例并将预期数从 35 提到 37。|

- **计时快照**　JDK 21 的 [微基准](TimingBench.java) 在无观察者时连续写入 10,000 条，首轮预热后取 5 次中位数。[修改前](debug-bench.txt) 188.54 ms、累计分配 446.407 MiB，[第一轮](iteration1-bench.txt) 3.20 ms、0.899 MiB。指标是当前线程累计分配量，不能推导手机常驻内存、帧率或游戏延迟。
- **大谱规划**　[独立压力日志](iteration1-serial-soak.txt) 在 JVM 256 MiB 堆、合成 10 万音符、连续双切换下，3 次均保留全部音符，分别用时 356.31、295.26、186.23 ms。未实发触摸。虚拟时钟测试覆盖长时间规划，无法推断真实发声时刻。
- **设置滚动**　同机各取 384 帧。[基线](before/frames.txt) 卡顿标记 5 帧，P95 6 ms、P99 26 ms。第一轮 3 帧、7 ms、27 ms。[第二轮](iteration2/frames.txt) 6 帧、9 ms、25 ms。[最终一轮](final/frames.txt) 2 帧、7 ms、26 ms。各轮存在波动，样本不足以认定整体变快。下一步应在固定温度、刷新率和负载下多轮跟踪主线程与渲染线程。
- **尚未验证**　冷、热启动和 GC/ANR 的长期分布，实际游戏权限撤销、跨应用穿透、Root 释放与恢复、无障碍发声时序、长时间真机耗电、无线音频延迟、真实在线源、TalkBack 全流程、平板/折叠屏、多密度、系统杀进程后的完整恢复、跨版本升级。未发布新版本，未改变设备安全策略。

## 六维评价

|维度|当前判断|证据和后续重点|
|---|---|---|
|视觉设计|主要页面层级更清楚|同机截图可见工作台、曲库与设置收敛到原生列表和统一间距。已复拍大字号横屏，极窄多窗口仍需更多机型验证。|
|交互体验|核心任务更易恢复|首次空库可直达在线曲库，演奏停止固定，取消拖动不提交。需补滚动后突然倒转、读屏与外部输入设备组合。|
|代码架构|职责边界改善，仍有集中状态|仓库负责事务与请求复用，计划与执行分层，诊断按需读取。建议继续拆分服务会话与测试互斥，避免 AppViewModel 再扩大。|
|核心逻辑|已解决本轮可复现的阻断问题|串行控制、过期计划、释放前后检查有回归。连续 Root 协议及 MIDI 解析沿用旧实现，真实游戏表现仍需专项验证。|
|性能|局部收益明确，整机结论待定|计时与元数据读写减少。设置滚动 P95 存在波动，冷启动和长期功耗缺基线。|
|稳定性|隔离环境回归通过|缓存清理、强制刷新、取消后写回与校准冲突均有回归。真实特权环境及跨版本升级仍需专项验证。|

## 交付

本地 Debug APK 的项目相对路径为 `app/build/outputs/apk/debug/app-debug.apk`。[本地 apksigner 校验](final/signature.txt) 通过。SHA-256 为 `D44D8F95E1DFBCD4BE0ED2FBAD7CF42E7816FDC61760F8027D29DFE33167392A`。与正式应用同包名，Debug 签名可能与正式签名冲突。请保留正式版和数据，优先在备用环境试用。两种隔离 APK 没有桌面入口。

[最终测试明细](jvm-summary.tsv) · [Lint 摘要](lint-summary.txt) · [本轮代码清单](changes.txt)

可在项目根目录使用 JDK 21 执行以下命令，仅构建和电脑验证。最终执行使用本机缓存，另加 `--offline`。

```powershell
.\gradlew.bat assembleDebug assembleInstrumented assembleInstrumentedAndroidTest testDebugUnitTest lintDebug --continue --max-workers=4
```
