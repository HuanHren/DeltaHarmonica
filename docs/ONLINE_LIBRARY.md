# 在线曲库

## 选择曲库

应用的「在线曲库 → 切换曲库」和游戏内「音乐中心 → 在线 → 曲库源」共用一项偏好设置。首次使用打开光遇琴谱。切换时清空当前搜索和筛选，取消旧目录请求。收藏按曲目 ID 路由回所属曲库，下载后的本地曲目可离线使用。

| 可选目录 | 数据来源 | 搜索范围 |
| --- | --- | --- |
| 光遇琴谱 · 中文精选 | [sky-piano-songs](https://github.com/yhf1111232/sky-piano-songs) | 已加载曲目 |
| 三角洲口琴 · TDHP | [To-DeltaHarmonicaPlayer](https://github.com/KanzakiD/To-DeltaHarmonicaPlayer) | 已加载曲目 |
| MIDI CN · 游戏音乐、英美民谣、古典音乐 | [MIDI CN](https://github.com/midicn/midi-library) | 所选分类中已加载的曲目 |
| Precision MIDI · 三角洲行动 | 原有目录接口 | 沿用原有搜索方式 |
| Dr-hydra · 原曲库 | [桌面版 v0.2.5 对应服务](https://github.com/Dr-hydra/Delta-Force-Harmonica/releases/tag/desktop-v0.2.5) | 最新发布支持全库搜索，日榜和周榜只搜索当前榜单 |

上游目录数量随时可能发生变化。可演奏性取决于曲谱内容、布局和所选参数。外部项目和曲目的权利归各自权利人所有。

### 按需加载

除 Precision MIDI · 三角洲行动外，应用和悬浮音乐中心都先显示最多 50 首，向下滑到列表末尾或点击加载按钮才继续。一轮滑动最多追加一批。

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
- 正常切回应用时复用当前会话。进程重启后，首次访问 Dr-hydra 时用原安装凭据换取访问令牌。只浏览本地曲库不会触发联网。若上次停留在连接失败的曲库页面，切回应用会重试失败的请求，也可以直接点「重新连接」。翻页失败保留原列表和游标。
- 同一安装凭据由两把独立的 Android Keystore 密钥分别加密保存。旧版本升级后，首次成功换取会话时自动补齐副本。若一份损坏，使用另一份，验证成功后仅修复损坏的文件。保存失败时在当前进程保留凭据，后续请求重试写入。
- 只有两份记录都缺失或永久损坏，且内存中也没有可用凭据时，才申请新的匿名安装凭据。临时读取故障、断网、限流和服务端拒绝均不会触发更换安装身份。
- `POST /sessions/exchange` 换取仅保留在内存中的访问令牌。交换会话遇到连接中断或超时时，使用同一份安装凭据重试一次。注册请求不会自动重发。曲目读取请求返回 401 时重新换取会话并重试一次。
- 「最新发布」用 `GET /scores?limit=50` 读取首批曲目。滑到底部或点击加载按钮后，才使用服务端返回的游标请求下一批。已加载的条目按 ID 去重，翻页失败保留原列表并允许重试。输入关键词可搜索整个曲库，新查询使用独立的游标。标签和排序作用于已加载的曲目。
- 「日榜」和「周榜」按需读取 `GET /rankings?window=day&limit=50` 和 `GET /rankings?window=week&limit=50`。每个榜单最多 50 首，按服务端顺序展示排名及热度。榜内搜索只筛选本榜，保留原始名次。
- 下载时读取 `/scores/{id}` 和 `/scores/{id}/content`，将二进制曲谱交给现有 DFHS1 流程。浏览和翻页不预取谱面。
- 服务端指定 `private, no-store`，应用不会把响应写入在线缓存。用户主动下载的曲目仍保存到本地曲库。旧版目录和详情缓存仅在请求失败时用于离线回退。

## 常见问题

- **提示无法使用曲库安装凭据**　更新修复版后，联网打开 Dr-hydra 曲库即可触发本地凭据检查。若提示设备安全存储暂不可用，请先解锁手机再刷新。无需清除应用数据或卸载应用。

- **静态曲库搜不到曲目**　点击加载按钮继续获取下一批，或清除筛选后向下滚动。新加载的曲目也会参与搜索。
- **Dr-hydra 返回 HTTP 418**　旧版曾在原 CloudBase 目录收到此响应。请先确认版本为 v2.6.5 或更高。若新接口仍报错，可先切换曲库或播放已下载的曲目，记录应用版本、曲库、时间和错误码后反馈。请勿上传访问令牌或安装凭据。
- **准备更换下载目录**　参阅[下载目录和迁移](settings-and-calibration.md)。清除在线缓存不会迁移或删除已下载的曲谱。
