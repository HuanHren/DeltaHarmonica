# 在线曲库

## 选择曲库

应用的「在线曲库 → 切换曲库」和游戏内「音乐中心 → 在线 → 曲库源」共用一项偏好设置。首次使用打开光遇琴谱。切换时清空当前搜索和筛选，取消旧目录请求。收藏按曲目 ID 路由回所属曲库，下载后的本地曲目可离线使用。

| 可选目录 | 数据来源 | 本次读取的条目数 | 曲目 ID 前缀 |
| --- | --- | ---: | --- |
| 光遇琴谱 · 中文精选 | [sky-piano-songs](https://github.com/yhf1111232/sky-piano-songs) | 35 | `sky.` |
| 三角洲口琴 · TDHP | [To-DeltaHarmonicaPlayer](https://github.com/KanzakiD/To-DeltaHarmonicaPlayer) | 534 | `td.` |
| MIDI CN · 游戏音乐 | [MIDI CN](https://github.com/midicn/midi-library) 的 `game` | 339 | `mg.` |
| MIDI CN · 英美民谣 | `folk-british` | 1,033 | `mf.` |
| MIDI CN · 古典音乐 | `classical-open` | 9,516 | `mc.` |
| Dr-hydra · 原曲库 | [v1 曲库服务](https://github.com/Dr-hydra/Delta-Force-Harmonica/releases/tag/desktop-v0.2.5) | 1,808 | 保留原 ID |

Dr-hydra 于 2026 年 12 月 18 日读取，TDHP 于 12 月 15 日读取，其余目录于 12 月 14 日读取。目录会变化，实际可演奏性取决于曲谱内容、布局和所选参数。上游项目与曲目的权利归各自作者所有，仓库只提供读取与转换代码及合成测试数据。

### 按需加载

应用和悬浮音乐中心都先显示最多 50 首，向下滑到列表末尾或点击加载按钮才继续。一轮滑动最多追加一批。Precision MIDI · 三角洲行动沿用已有的读取和显示方式。

Dr-hydra 使用服务端分页。TDHP、光遇和 MIDI CN 提供静态 JSON，应用用 HTTP Range 分段读取，复用上一段未解析的字节，凑够 50 首就暂停。单次网络传输按字节计，可能包含下一首的部分数据，也可能需要多段才能凑齐一批。MIDI CN 先查分类摘要，按顺序读取所需分片。静态目录只在已加载的曲目中搜索、排序和筛选，无匹配时仍可手动继续加载。

### 三角洲口琴 · TDHP

先读取 [GitHub 文件树](https://api.github.com/repos/KanzakiD/To-DeltaHarmonicaPlayer/git/trees/main?recursive=1)，只收录 `src/DeltaHarmonica/scores/` 目录下的 TXT。用去掉后缀的文件名作为显示曲名，按 UTF-8 计算 SHA-256，取前 24 个十六进制字符加上 `td.` 作为 ID。选曲后按目录对应的提交读取单个文件，先用 jsDelivr，再尝试 GitHub Raw。备用[目录](https://data.jsdelivr.com/v1/package/gh/KanzakiD/To-DeltaHarmonicaPlayer@main/flat)提供文件散列，走这条路径时按 SHA-256 校验内容。

支持当前目录使用的 DHScore/1 数字简谱。中音 1 对应 MIDI 60，0 表示休止。支持升号、八度、减时线、附点与延音线，按 BPM 计算每个音符的绝对起止时间，并按 `@gap` 留出音间空隙。按键准备与最短按住时长由应用现有演奏规划器处理。详情中显示转换后的时长、BPM 与音符数。

2026 年 12 月 15 日以提交 `f0e48a91b964172277547c3b1ffa1490f0cc2751` 的 534 份文本谱验证了 DFHS1 编解码和默认布局映射。零移调下共 198,135 个音符，均有键位映射。这里只验证了数据转换，未逐首实机演奏。

### 独立的曲目检索脚本

在仓库根目录运行 `py scripts/fetch_harmonica.py`，结果保存在 `exports/harmonica/catalog.csv` 和 `catalog.json`。添加 `--save-scores` 会另存 TDHP 文本曲谱压缩包和 yansuan 的 JSON 曲库。这两个文件供本地分析，应用内演奏 TDHP 请直接选在线曲库。可用 `--output` 指定不同目录保留历史结果。

鼠鼠工具默认只读首屏。需要继续浏览时，安装 Python Playwright 和 Chrome 后使用 `--browser`。在独立窗口完成登录，回到终端按回车。脚本滚动曲目列表，保存曲名、作者、难度、时长、热度和详情链接，不保存登录凭据。用 `--shushu-file exports/harmonica/shushu-browser.json` 可重用浏览结果。单独的 `shushu.csv` 按应用显示的 TDHP 曲名精确匹配，保留同名投稿，编曲和长度可能不同。网页的赞助、积分与站内使用限制仍然适用。

### 光遇琴谱

读取 [songlib.json](https://cdn.jsdelivr.net/gh/yhf1111232/sky-piano-songs@main/songlib.json) 的版本 2 数据。主地址不可用时重试 GitHub Raw。ID 取去除首尾空白的标题的 SHA-256 前 24 位十六进制字符并加前缀。A1 至 C1 对应 MIDI 48 到 72 的自然音，连续键名表示和弦，`_` 表示休止，冒号后的数字为毫秒，未标时值使用 500 毫秒。目录内已有谱面，打开详情时按需转换。

### MIDI CN

读取[分类摘要](https://lib.midicn.com/data/summary.json)和所选分类的 `cat-{分类}-{页码}.json`，验证每条记录的相对路径、条数和 ID 唯一性。选中曲目后对路径取 SHA-256，用前两位十六进制字符在 [midi-locator.json](https://lib.midicn.com/data/midi-locator.json) 查找分片。仅接受预设的 HTTPS 主机和索引路径。下载后校验字节长度和 SHA-256，再交给现有 MIDI 解析器。需要人工确认的异常 MIDI 无法直接在线转换。

转换时沿用 MIDI 解析器计算的毫秒时间，合并音轨，按整八度将超出范围的音高移回 MIDI 48 到 84。用首个速度将时间换算为统一的 960 PPQ 刻度，光遇谱换算时使用 120 BPM。重放沿用单音化策略。多声部、超出音域的乐曲与原曲可能听起来不同。本地保存的是转换后的 DFHS1，原始 MIDI 音轨和速度表不会单独保留。

## Dr-hydra 原曲库

Android 使用 [桌面版 v0.2.5](https://github.com/Dr-hydra/Delta-Force-Harmonica/releases/tag/desktop-v0.2.5) 的默认地址 `https://api.03250799.xyz/v1`。旧 CloudBase 索引于 2026 年 12 月 18 日复测仍返回 HTTP 418。

- 首次访问用 `POST /installations` 创建应用独立的匿名安装身份。安装凭据用 Android Keystore 密钥加密，存入应用私有的免备份目录。清除在线缓存不会删除该凭据。
- `POST /sessions/exchange` 换取仅保留在内存中的访问令牌。读取请求返回 401 时重新换取会话并重试一次。
- 「最新发布」用 `GET /scores?limit=50` 读取首批曲目。滑到底部或点击加载按钮后，才使用服务端返回的游标请求下一批。已加载的条目按 ID 去重，翻页失败保留原列表并允许重试。输入关键词可搜索整个曲库，新查询使用独立的游标。标签和排序作用于已加载的曲目。
- 「日榜」和「周榜」按需读取 `GET /rankings?window=day&limit=50` 和 `GET /rankings?window=week&limit=50`。每个榜单最多 50 首，按服务端顺序展示排名及热度。榜内搜索只筛选本榜，保留原始名次。
- 下载时读取 `/scores/{id}` 和 `/scores/{id}/content`，将二进制曲谱交给现有 DFHS1 流程。浏览和翻页不预取谱面。
- 服务端指定 `private, no-store`，应用不会把响应写入在线缓存。用户主动下载的曲目仍保存到本地曲库。旧版目录和详情缓存仅在请求失败时用于离线回退。

### 旧版 CloudBase 目录的历史验证

2026 年 12 月 14 日和 15 日复测时，公开索引和目录分片 `0` 都返回 HTTP 418，响应正文为空。以下数据留作先前的协议验证记录。

2026 年 11 月 19 日核对的公开源码为 [Dr-hydra/Delta-Force-Harmonica 87447ee](https://github.com/Dr-hydra/Delta-Force-Harmonica/tree/87447eec77bcc7318f0cf96f003d01ae21e1849c)，最新桌面发布为 [v0.2.5](https://github.com/Dr-hydra/Delta-Force-Harmonica/releases/tag/desktop-v0.2.5)。独立 GitHub Pages 构建的站点资源未配置曲库地址。公开 [Toy 构建配置](https://github.com/Dr-hydra/Delta-Force-Harmonica/blob/87447eec77bcc7318f0cf96f003d01ae21e1849c/.github/workflows/toy-package.yml) 明确声明了下面的匿名 CloudBase 对象目录。新版桌面 API 的健康检查返回 401，发布说明也提到安装凭据和会话迁移。

[`index.js`](https://656e-endfield-d3gdy9wg4afba9d16-1474357318.tcb.qcloud.la/harmonica/index.js) 和 16 个目录分片都返回 HTTP 200，共 663 个唯一 ID。从分片 `0` 到 `f` 的条数依次为 36、39、36、43、31、46、37、31、41、49、59、28、58、46、46、37。索引的更新时间为 2026 年 9 月 17 日 00:07:44（北京时间）。按需读取的详情同样返回 HTTP 200。该入口能访问的是 Toy 公开目录快照，与新版桌面曲库的同步关系未获上游确认。

公开源码仓库根目录没有声明代码许可。Android 实现依据可观察的读协议独立编写，黄金样本使用合成曲谱。曲谱保留原作者与上传者信息。应用只读取列出的公开目录及用户选择的详情，缓存于应用私有目录。

### 旧版 JSONP 协议

| 对象 | 响应数据 |
| --- | --- |
| `index.js` | `v,n,t,s`，即版本、总数、更新时间和按十六进制字符分组的分片条数 |
| `catalog/{0..f}.js` | `r` 数组。行依次是 ID、标题、作者、上传者、头像、标签、难度、BPM、时长、音符数和更新时间 |
| `score/{id}.js` | `i,t,c,u,a,g,d,b,l,n,m` 为同类元数据，`p` 为无填充 Base64URL 谱面 |

`OnlineLibraryClient` 通过 HTTPS 读取 `__dfh("对象 key", JSON);`。JSONP 解析校验包装、key、响应大小与 UTF-8，并交给 JSON 解析器处理对象，响应正文始终作为数据。协议层独立校验 ID、字段、数量和时间。目录只拉取非空分片，四个请求并发。各阶段设有超时，失败最长重试三次请求，支持可接受的 `Retry-After`，超出等待上限时直接显示限流。404 会使失效详情离开在线缓存。最后一个请求订阅者离开后取消未完成的网络任务。

## DFHS1 与共用转换

`DfhsDecoder` 按上游 TypeScript、C# 两种读取实现核对二进制布局。Raw Deflate 解压后，按 `DFHS`、版本 1、PPQ、ZigZag 移调、速度表、拍号、小节和音符的顺序读取。速度、拍号和小节的起点以及音符起点使用 delta tick。速度以 BPM×100 保存，时值使用 tick，音高使用单字节 MIDI Pitch。解码结果保留原始 tick 和起止时间派生数据。压缩数据限制为 192 KiB，解压限制为 8 MiB，最多解码 20 万音符。转换单独限制输入和输出为 10 万。

上游网页发布时保存的是指法优化前的音高和独立移调值。网页与桌面用快照移调生成指法，标准 MIDI 导出的音符已含移调。Android 将快照移调和当前本地导入参数中的用户移调相加，交由共用 `ScriptConverter` 应用一次。新脚本的总移调可达 ±72，旧版本 App 的 JSON 读取器只支持 ±24。在线曲谱使用单轨和解码时间，复用 `Monophony`、`PitchMapper`、当前配置和键位布局，沿用 `ScriptCodec` 和播放器的映射校验。无法映射的音符逐个报告。无有效音符、数量超限或速度超出脚本字段容量时显示错误。

## 保存、缓存与播放

在设置的曲库页面可以查看默认路径和当前下载目录，用系统文件夹选择器更改下载位置，或恢复默认目录。默认位置为应用私有的 `files/song_library`。自选目录存放在线下载的 `.dfhs` 原谱，文件名附带曲目编号。应用保留播放脚本、收藏和其他记录。请保持所选目录可用并保留访问权限。

默认仅调整今后的下载位置。开启「同时转移已有下载」可把旧目录中的下载集中到目标目录，也可稍后单独转移。全部复制并校验后才切换索引，旧文件清理失败会显示保留数量。本地导入曲目和无关文件不参与迁移。

- `SongLibraryRepository` 通过既有导入日志提交 `original`（DFHS1 压缩字节）、`script.json` 和 `metadata.json`，读取校验两种 SHA-256 和脚本结构。本地条目使用独立 UUID，在线来源字段保存上游 ID、版本、曲谱统计和移调。旧 MIDI、JSON 条目可继续读取。
- 同一远端 ID 优先使用有效本地副本。相同内容的不同 ID 可关联同一副本。主动更新时，内容变化会保存新副本，旧副本及用户更改过的名称仍可在本地曲库使用。无效的本地文件会显示错误，并可通过在线下载取得新副本。
- 允许缓存的曲库分别保存目录。旧版 JSONP 目录有效期至多 60 秒，其他目录和 MIDI 定位索引至多 1 小时，详情至多 300 秒，并遵守更短的响应有效期和禁止缓存的指令。目录页和详情使用校验和及临时文件原子替换，支持手动刷新和过期回退。缓存目录与持久化歌曲分开。
- 详情按选择读取，可查看和调整单音化和附加移调。首次下载按所选参数保存。已下载曲目使用当前演奏参数调整或布局指纹变化时，从本地 DFHS1 在内存重新转换，保留已保存的文件和设置。进入播放器后仍需满足原有校准、校验及启动确认。切换曲目、并发导入和播放期间的保护采用现有工作区与播放器状态。
- 原曲库的最新发布列表提供按最新、标题和难度排序。日榜和周榜保持服务器返回的名次。
- 2.5.0 将标签筛选放在在线列表的下拉入口。转换参数在详情弹层中调整，下载进度、完成状态和失败重试留在详情页。目录只展示实际提供的元数据，更新时间为正数时才显示日期。 [2.5.0 发布验收](RELEASE_2_5_0_REPORT.md)

## 验证方法

可选的 Dr-hydra JVM 联网检查会创建一次临时匿名安装身份，读取前两页、日榜和周榜，并解码首曲。在 PowerShell 中设置 `$env:DH_LIVE_DR_HYDRA="1"` 后运行 `.\gradlew.bat :app:testDebugUnitTest --tests "*DrHydraLiveTest" --rerun`，完成后执行 `Remove-Item Env:DH_LIVE_DR_HYDRA`。

默认 JVM 测试使用本地 HTTP 服务器、自建数据和 TypeScript/C# 黄金样本。隔离设备测试通过可控的目录与详情验证 UI 状态。可选的真机连通性检查读取光遇琴谱、TDHP 和三个 MIDI CN 目录，各抽取一首曲目下载、转换和保存，使用光遇谱检查本地重载、调度开始和停止。派发器仅记录测试操作。

```powershell
.\gradlew.bat testDebugUnitTest testInstrumentedUnitTest testReleaseUnitTest lintDebug assembleDebug
.\gradlew.bat assembleInstrumented assembleInstrumentedAndroidTest
```

使用 `scripts/safe-device-runner.ps1` 时提供本次构建的隔离宿主和测试 APK 的实际 SHA-256。传入 `-Execute` 运行设备用例，追加 `-LiveOnlineLibrary` 才运行依赖上游的真机检查。原曲库的历史结果见 [验收报告](online-library-acceptance.md)。
