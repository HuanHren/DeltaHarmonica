# Precision MIDI 三角洲行动在线曲库接入说明

## 1. 文档信息

- 原功能分支：`feature/precision-midi-online`（已迁移至 `main` 并删除）
- 实现日期：2026-12-18
- 上游目录：`https://precisionmidi.cloud/game/deltaforce`
- 新增来源名称：`Precision MIDI · 三角洲行动`
- 英文来源名称：`Precision MIDI · Delta Force`
- 来源 key：`precision-midi-deltaforce`
- 曲目 ID 前缀：`pm.`
- 当前状态：代码、资源、JVM 测试和 Debug APK 构建已完成，功能代码已提交至 `main`

### 合规使用说明

本文中的“请求参数”是指上游单曲页原样下发的 `PUB` 值及其对应的 `X-DM-Token` 请求头，仅用于关联用户主动选择的一首曲目。它不表示生成凭据、提升权限或改变上游限制。应用只呈现上游当前允许访问的响应；上游的登录状态、内容访问权限、积分规则、频率限制及拒绝响应均由服务端决定并继续有效。

使用时应遵守上游服务协议和曲谱权利人的使用条件。站方协议及官网手动导入流程另见 [Precision MIDI 曲库入口](PRECISION_MIDI.md)。本文仅记录客户端的数据处理流程，不额外声明用户或应用拥有上游未授予的访问权限。

本次改动的目标是复用应用已有的「在线曲库」和「音乐中心」，让用户可以在 App 内完成：

1. 切换到 Precision MIDI 三角洲行动曲库。
2. 浏览曲库并按曲名或上传者搜索。
3. 查看时长、难度、上传者和标签。
4. 点选一首曲目，按需读取详情并下载 MIDI。
5. 复用已有 MIDI 校验、转换、本地保存、收藏和演奏流程。

不需要新增独立页面，也不改变其他在线曲库的目录或详情协议。

## 2. 改动范围

### 2.1 核心文件

| 文件 | 改动内容 |
| --- | --- |
| `app/src/main/java/com/huanhren/deltaharmonica/online/OnlineSource.kt` | 注册新来源、来源 key、显示名称资源、ID 前缀和 ID 校验规则 |
| `app/src/main/java/com/huanhren/deltaharmonica/online/CommunityLibrary.kt` | 实现目录读取、HTML 条目解析、单曲请求参数提取、MIDI 下载与转换 |
| `app/src/main/java/com/huanhren/deltaharmonica/online/OnlineLibraryClient.kt` | 允许请求按需提供 HTTP 请求头 |
| `app/src/main/java/com/huanhren/deltaharmonica/online/OnlineLibraryRepository.kt` | 将请求头传递给 HTTP 客户端，并把新下载入口识别为详情请求 |
| `app/src/main/java/com/huanhren/deltaharmonica/ui/OnlineLibraryScreen.kt` | 新来源详情页复用标准 MIDI 转换说明 |

### 2.2 资源与测试文件

| 文件 | 改动内容 |
| --- | --- |
| `app/src/main/res/values/online_library.xml` | 增加中文来源名称 |
| `app/src/main/res/values-en/online_library.xml` | 增加英文来源名称 |
| `app/src/test/java/com/huanhren/deltaharmonica/online/CommunityLibraryTest.kt` | 更新传输层测试桩，新增 Precision MIDI 完整流程测试 |
| `app/src/test/java/com/huanhren/deltaharmonica/online/OnlineLibraryRepositoryTest.kt` | 更新传输层测试桩参数 |
| `app/src/androidTest/java/com/huanhren/deltaharmonica/OnlineLibraryLiveDeviceSmokeTest.kt` | 更新测试桩参数，并把新来源加入可选真机在线冒烟测试 |
| `docs/PRECISION_MIDI_ONLINE_LIBRARY.md` | 本文档 |

`docs/ONLINE_LIBRARY.md` 在开始前已经存在未提交修改，本次没有覆盖或改写该文件。

## 3. 来源注册与 ID 设计

### 3.1 来源配置

`OnlineSource` 中新增：

```kotlin
PRECISION(
    "precision-midi-deltaforce",
    R.string.online_source_precision,
    "pm.",
),
```

各字段含义：

| 字段 | 值 | 用途 |
| --- | --- | --- |
| `key` | `precision-midi-deltaforce` | 偏好设置、缓存文件名和本地在线来源记录 |
| `label` | `R.string.online_source_precision` | 「切换曲库」与「曲库源」中的显示名称 |
| `prefix` | `pm.` | 区分其他来源的曲目 ID |
| `category` | `null` | 新来源不使用 MIDI CN 的分类目录协议 |

现有来源选择 UI 直接读取 `OnlineSource.entries`，所以注册枚举后，以下来源入口会自动出现新选项：

- 在线曲库页面的「切换曲库」。
- 游戏内音乐中心的「曲库源」。
- 已保存来源偏好的恢复逻辑。
- 收藏按 ID 回溯源头的逻辑。

### 3.2 为什么使用哈希 ID

上游曲名和文件名包含中文、空格、括号、 `&` 等字符，不能直接套用 MIDI CN 的 `[a-z0-9-]` 远端 ID 规则。

本实现使用：

```text
pm. + SHA-256(远端 MIDI 文件名的 UTF-8 字节) 的前 24 个十六进制字符
```

示例结构：

```text
pm.0123456789abcdef01234567
```

这里的哈希输入是完整远端文件名，而不是显示标题。这样同名但不同上传者或不同适配文件仍能取得不同 ID。

`OnlineSource.fromId()` 对 `PRECISION` 使用与 SKY、TDHP 相同的 24 位十六进制哈希校验，拒绝以下形式：

```text
pm.short
pm.a/b
pm.非十六进制字符
```

### 3.3 远端文件名保存位置

目录快照的 `tokens` 映射保存：

```text
曲目 ID → 原始远端 MIDI 文件名
```

例如：

```text
pm.<24位哈希> → A B-作者-三角洲行动.mid
```

显示标题和远端文件名分开保存，避免通过标题反推文件名，也避免 URL 编码后的文件名进入本地收藏 ID。

## 4. 整体请求流程

```mermaid
sequenceDiagram
    participant User as 用户
    participant UI as 在线曲库 UI
    participant Repo as OnlineLibraryRepository
    participant Community as CommunityLibrary
    participant PM as Precision MIDI
    participant Midi as CommunityScore.midi

    User->>UI: 切换 Precision MIDI 曲库
    UI->>Repo: catalog(PRECISION)
    Repo->>Community: catalog(source, force, epoch)
    Community->>PM: GET /game/deltaforce
    PM-->>Community: HTML 目录
    Community->>Community: 解析条目、生成 ID、保存文件名映射
    Community-->>UI: OnlineCatalog
    UI->>UI: 本地搜索、标签筛选、分页展示

    User->>UI: 点选一首曲目
    UI->>Repo: detail(entry 或 id)
    Repo->>Community: detail(...)
    Community->>PM: GET /song/{远端文件名}
    PM-->>Community: 单曲 HTML
    Community->>Community: 提取 PUB 请求参数
    Community->>PM: GET /deltamusic/get + X-DM-Token
    PM-->>Community: MIDI 字节
    Community->>Midi: 校验并转换
    Midi-->>Community: OnlineScore / DFHS1 谱面
    Community-->>UI: 详情与转换结果
    UI->>UI: 保存、收藏或进入现有演奏流程
```

目录请求和详情请求分离：浏览目录时不会逐首下载 MIDI，只有用户选择一首曲目后才读取该曲的详情页和文件。

## 5. 目录实现 `precisionCatalog()`

### 5.1 请求

```http
GET https://precisionmidi.cloud/game/deltaforce
```

传输层限制：

| 项目 | 值 |
| --- | ---: |
| 最大响应体 | 2,000,000 字节 |
| 最少有效条目 | 1 |
| 最多有效条目 | 5,000 |
| 强制刷新 | 沿用 `force` 参数 |
| 下载进度回调 | 不使用目录进度回调 |

当前上游目录在一个 HTML 页面中列出全部条目，因此本次实现没有增加分页请求。

### 5.2 条目解析

目录项结构来自页面中的：

```html
<a class="row" href="/song/...">
  <span class="no">1</span>
  <span class="t">显示曲名</span>
  <span class="m">
    <span class="u">上传者</span>
    <span>54 秒</span>
    <span class="badge b2">普通</span>
  </span>
</a>
```

解析映射如下：

| 页面字段 | `OnlineEntry` 字段 | 处理方式 |
| --- | --- | --- |
| `href` | 不直接显示 | 校验相对路径，解码出远端 `.mid` 文件名并写入快照映射 |
| `span.t` | `title` | 去除 HTML 标签、解码实体、去除首尾空白，最长 160 字符 |
| `span.u` | `uploader` | 去除 HTML 标签和实体，最长 160 字符 |
| 时长 | `durationMs` | 秒数乘 1000，允许范围 0 到 86,400 秒 |
| 难度文本 | `difficulty` | 入门 1、普通 2、较难 3、困难 4，未知值 0 |
| 固定分类 | `tags` | 添加「三角洲行动」 |
| 难度文本 | `tags` | 非空时作为第二个标签 |
| 页面未提供 | `composer` | 空字符串 |
| 页面未提供 | `bpm` | 目录阶段为 0，详情转换后由 MIDI 数据补充 |
| 页面未提供 | `noteCount` | 目录阶段为 0，详情转换后由 MIDI 数据补充 |
| 页面未提供 | `updatedAt` | 0，不显示虚构的更新日期 |

### 5.3 HTML 与 URL 处理

实现包含以下防护：

- 只接受 `/song/` 开头的相对路径。
- 拒绝带 scheme、host、query 或 fragment 的目录链接。
- 远端文件名长度限制为 5 到 320 个字符。
- 只接受 `.mid` 或大小写等价的扩展名。
- 拒绝解码后包含 `/`、`\\` 或控制字符的文件名。
- 支持 `&amp;`、`&lt;`、`&gt;`、`&quot;`、`&#39;` 实体解码。
- 非法 URI 和缺失字段统一转换为 `OnlineLibraryException.Kind.PROTOCOL`。
- 要求所有生成的曲目 ID 唯一。

搜索直接复用现有 `OnlineCatalog.search()`：标题和上传者会参与关键词匹配，标签可用于筛选。

## 6. 详情实现 `precisionDetail()`

### 6.1 第一步：读取单曲页

根据目录快照中的原始文件名构造路径：

```kotlin
URI(
    "https",
    "precisionmidi.cloud",
    "/song/$remoteName",
    null,
).toASCIIString()
```

使用 URI 路径构造而不是简单字符串拼接，确保中文、空格和路径特殊字符得到正确编码。

请求限制：

```text
最大响应体：512,000 字节
```

从单曲页 JavaScript 中提取：

```javascript
var PUB="每首曲目的下载请求参数";
```

请求参数允许字母、数字、下划线和连字符，长度限制为 16 到 128。页面没有请求参数或页面结构不符合预期时，返回协议错误，不继续请求文件。

### 6.2 第二步：下载选中的 MIDI

文件名使用 `URLEncoder.encode(remoteName, "UTF-8")` 编码为查询参数：

```http
GET https://precisionmidi.cloud/deltamusic/get?name={URL编码文件名}&v=1.0.5
X-DM-Token: {单曲页 PUB 请求参数}
```

请求约束：

| 项目 | 值 |
| --- | --- |
| 最大 MIDI 响应体 | 2,000,000 字节 |
| 请求头 | 仅添加当前单曲的 `X-DM-Token` |
| 进度回调 | 传递给现有详情下载进度 UI |
| 缓存时间 | 取单曲页和文件响应有效期的较小值 |
| MIDI 解析 | 复用 `CommunityScore.midi()` |

本实现读取的是 MIDI 文件，不使用 `/deltamusic/preview` 在线试听音频。

### 6.3 缓存与回退

新来源沿用 `CommunityLibrary` 的统一缓存机制：

- 目录缓存文件为 `catalog-precision-midi-deltaforce.cache`。
- 详情缓存文件为 `score-pm.<24位哈希>.cache`。
- 有效缓存可直接响应目录和详情。
- 强制刷新时会重新请求上游。
- 网络失败但存在旧缓存时，可返回带 `stale` 标记的旧数据。
- 404/410 等不存在状态沿用现有详情缓存失效逻辑。
- 缓存写入继续使用项目已有的原子替换与 generation 隔离。

## 7. 网络传输层改动

### 7.1 `CommunityTransport`

为了传递 `X-DM-Token`，抽象传输方法增加 `headers` 参数：

```kotlin
suspend fun get(
    url: String,
    limit: Int,
    force: Boolean,
    progress: ((Long, Long?) -> Unit)?,
    headers: Map<String, String>,
): OnlineLibraryClient.Response
```

Kotlin 不允许 `fun interface` 的抽象方法参数带默认值，因此没有使用 `headers = emptyMap()` 作为抽象方法默认参数，而是增加一个四参数兼容扩展：

```kotlin
internal suspend fun CommunityTransport.get(
    url: String,
    limit: Int,
    force: Boolean,
    progress: ((Long, Long?) -> Unit)?,
): OnlineLibraryClient.Response =
    get(url, limit, force, progress, emptyMap())
```

这样：

- 原有 SKY、TDHP、MIDI CN 调用保持四参数形式。
- Precision MIDI 下载使用五参数形式传递请求头。
- 测试中的 SAM 测试桩统一实现五参数抽象方法。

### 7.2 `OnlineLibraryClient`

`readUrl()` 新增可选参数：

```kotlin
headers: Map<String, String> = emptyMap()
```

请求建立时逐项调用：

```kotlin
headers.forEach(connection::setRequestProperty)
```

其他网络行为保持原实现：

- HTTPS 校验。
- 连接和读取超时。
- 响应体大小限制。
- 不自动跟随重定向。
- 429 和服务端错误的现有重试策略。
- `Retry-After` 处理。
- 协程取消时断开连接。

### 7.3 `OnlineLibraryRepository`

默认 `CommunityTransport` 将 `headers` 传给 `client.readUrl()`。

详情识别条件增加：

```kotlin
url.contains("/deltamusic/get?")
```

因此新入口使用详情缓存 TTL、详情错误语义和下载进度，而不会被误判为普通目录请求。

## 8. MIDI 转换与本地保存

新来源没有另写 MIDI 解析器，下载完成后直接调用：

```kotlin
CommunityScore.midi(entry, file.bytes)
```

沿用项目已有行为：

- 读取标准 MIDI 数据。
- 合并音轨并计算音符起止时间。
- 根据 MIDI 数据补充 BPM、时长和音符数。
- 超出口琴音域的音符按八度移回可演奏范围。
- 使用现有单音化、移调、布局映射和脚本转换参数。
- 转换为应用内部 DFHS1 谱面。
- 通过 `SongLibraryRepository` 的既有在线导入与持久化流程保存。

本地曲库保存的是转换后的 DFHS1 数据和相关元数据，不会额外维护一份独立的原始 MIDI 文件仓库。下载后的曲目可以复用现有本地重载、收藏和演奏流程。

详情页将 `PRECISION` 加入标准 MIDI 来源分支，显示与 MIDI CN 相同的转换说明。

## 9. 异常与协议校验

| 异常场景 | 处理结果 |
| --- | --- |
| 目录为空或没有有效条目 | `PROTOCOL` |
| 条目链接不是受控的 `/song/` 相对路径 | `PROTOCOL` |
| 文件名包含路径分隔符或控制字符 | `PROTOCOL` |
| 标题缺失、时长非法 | `PROTOCOL` |
| 曲目 ID 重复 | `PROTOCOL` |
| 缓存详情与请求 ID 不一致 | 忽略该缓存 |
| 快照缺少远端文件名 | `PROTOCOL` |
| 单曲页缺少 `PUB` | `PROTOCOL` |
| 响应超过限定大小 | 传输层拒绝 |
| MIDI 无法被现有解析器转换 | 沿用解析错误，不保存为有效曲谱 |
| 上游返回 429 | 沿用 `RATE_LIMITED` 和现有重试策略 |
| 上游返回 404/410 | 沿用 `NOT_FOUND` |
| 网络失败且存在旧缓存 | 返回带原因的陈旧缓存 |
| 用户取消或离开详情 | 沿用现有协程取消和请求共享机制 |

## 10. 测试设计

### 10.1 新增 Precision MIDI 测试

测试名称：

```text
precisionLoadsSearchedScoreWithPerSongTokenAndUtf8FileName
```

使用合成 HTML、合成标准 MIDI 和内存传输桩，不依赖真实网络，覆盖：

1. 含空格和中文的远端文件名解析。
2. `A &amp; B` 到 `A & B` 的 HTML 实体解码。
3. 曲名搜索和上传者搜索。
4. 上传者、54 秒时长和普通难度映射。
5. `pm.` 加 24 位哈希的 ID 结构。
6. `OnlineSource.fromId()` 来源恢复。
7. 中文单曲页 URL 构造。
8. 查询参数 UTF-8 编码。
9. 单曲 `PUB` 请求参数提取。
10. `X-DM-Token` 请求头传递。
11. MIDI 下载进度回调。
12. MIDI 音高 60 和 500ms 时值转换。
13. 详情缓存复用，第二次读取不增加网络请求。

### 10.2 既有测试兼容

由于 `CommunityTransport` 增加请求头参数，以下测试桩同步更新：

- `CommunityLibraryTest` 中原有传输桩。
- `OnlineLibraryRepositoryTest` 中用于切换曲库的传输桩。
- `OnlineLibraryLiveDeviceSmokeTest` 中验证本地重载不访问网络的传输桩。

新来源也已加入可选真机在线冒烟测试的来源列表。该真机测试需要显式启用 `liveOnlineLibrary`，本轮未连接设备执行。

## 11. 已执行验证

### 11.1 定向测试

```powershell
.\gradlew.bat testInstrumentedUnitTest --tests "com.huanhren.deltaharmonica.online.CommunityLibraryTest"
```

结果：`BUILD SUCCESSFUL`。

### 11.2 全部 online 测试与 Debug 构建

```powershell
.\gradlew.bat testInstrumentedUnitTest --tests "com.huanhren.deltaharmonica.online.*" assembleDebug
```

结果：`BUILD SUCCESSFUL`。

测试统计：

| 测试类 | 数量 | 失败 | 错误 |
| --- | ---: | ---: | ---: |
| `CommunityLibraryTest` | 9 | 0 | 0 |
| `OnlineLibraryRepositoryTest` | 12 | 0 | 0 |
| `OnlineLibraryCacheTest` | 2 | 0 | 0 |
| `OnlineSongConverterTest` | 4 | 0 | 0 |
| `JsonpParserTest` | 2 | 0 | 0 |
| `DfhsDecoderTest` | 18 | 0 | 0 |
| **合计** | **47** | **0** | **0** |

另外执行了：

```powershell
git diff --check
```

未发现空白错误。

### 11.3 APK 输出

```text
app/build/outputs/apk/debug/app-debug.apk
```

该 APK 是 Debug 构建，用于安装和验证本次功能。

### 11.4 验证边界

本轮已经验证：

- Kotlin 编译。
- Android 资源处理。
- 目录与详情的合成协议测试。
- 请求头传递。
- MIDI 转换和缓存。
- 全部 online JVM 测试。
- Debug APK 打包。

本轮未执行：

- 真机安装后的 UI 操作。
- 可选的 `liveOnlineLibrary` 真机上游连通性测试。
- 逐首曲目的可演奏性检查。

## 12. App 内使用方法

1. 安装并打开本次构建的 Debug APK。
2. 进入「在线曲库」，或在游戏内打开「音乐中心」。
3. 打开「切换曲库」或「曲库源」。
4. 选择「Precision MIDI · 三角洲行动」。
5. 等待目录加载。
6. 在搜索框输入曲名或上传者，例如 `兰亭序`。
7. 点选目标曲目。
8. 查看上传者、时长、难度、BPM 和音符数等详情。
9. 按现有页面提示下载或保存。
10. 在本地曲库或收藏中重新打开，继续使用已有转换和演奏设置。

搜索、标签、分页、详情弹层、下载进度和本地保存均由现有 UI 与仓库流程提供。

## 13. 后续维护建议

### 13.1 上游 HTML 结构变化

目录解析依赖以下页面结构：

- `a.row`
- `span.t`
- `span.u`
- 秒数文本
- `span.badge`
- 单曲页 `var PUB="..."`

若目录突然返回协议错误，首先检查上游是否修改了这些结构，再更新对应正则和测试样本。

### 13.2 地址与请求参数变化

当前常量集中在 `CommunityLibrary`：

```kotlin
PRECISION_BASE
PRECISION_CATALOG
PRECISION_TOKEN
```

若上游修改域名、目录地址、下载路径或请求参数字段，应同步修改实现和 `CommunityLibraryTest` 中的预期 URL。

### 13.3 缓存排查

排查上游数据变化时，可使用现有手动刷新；需要验证全新请求时，可在隔离测试环境清除在线缓存。不要删除本地已保存歌曲目录。

### 13.4 真机验收

建议后续在隔离测试设备上执行：

1. 来源切换与偏好恢复。
2. 中文曲名和上传者搜索。
3. 中文、空格、括号、`&` 文件名的详情下载。
4. 收藏后杀掉进程并重新打开。
5. 下载后断网，从本地曲库重新加载。
6. 不同布局和移调参数下的播放规划。
7. 上游 429、404、超时和 malformed HTML 的 UI 状态。
8. 从旧来源切换到新来源时，旧请求取消和列表状态清理。

## 14. 当前工作区说明

当前分支：

```text
main
```

功能代码和本文件已经提交至 `main`。本次仅调整文档中的合规表述与分支状态，不修改任何功能代码。原功能开发期间，开始工作前已经存在的以下文件不属于该次实现：

- `docs/ONLINE_LIBRARY.md` 的既有修改。
- `melodica_minigame.html`。
- `scripts/fetch_harmonica.py`。
- `scripts/test_fetch_harmonica.py`。

查看本次代码差异：

```powershell
git diff -- app/src/main app/src/test app/src/androidTest docs/PRECISION_MIDI_ONLINE_LIBRARY.md
```

查看分支与完整工作区状态：

```powershell
git status --short --branch
```
