# DeltaHarmonica 2.4.0 分支整合

## 审计基线

2026 年 12 月 2 日完成 `git fetch --all --prune`，并核对本地分支、远端分支、远端引用和 GitHub 全状态 PR。初始远端默认分支为 `feature/miuix-ui-overhaul`。本地和远端均无 `main`，因此以原默认分支的 `0912b9e` 初始化远端 `main`，并从该提交创建 `release/2.4.0-integration`。原目录的未跟踪验收材料留在原工作树。

| 原开发分支 | 本地与远端分支尖端 | 相对初始 main 的提交 | 依赖基线之后新增 | 整合提交 |
| --- | --- | ---: | ---: | --- |
| `feature/miuix-ui-overhaul` | `0912b9e` | 0 | 0 | 已作为 main 起点 |
| `feature/online-library` | `b337a8c` | 2 | 2 | `09f040f` |
| `feature/in-game-music-center` | `dbfab9f` | 3 | 1 | `39ec64f` |
| `feature/root-continuous-timeline` | `2947c4d` | 52 | 49 | `a777cde` |

初始审计无仅本地、仅远端或未检出的其他分支。PR #1、#2、#3 分别指向在线曲库、游戏内音乐中心和连续 Root，审计时均为开放草稿。GitHub 全状态查询和远端 `refs/pull/*/head` 均返回这三项。

## 合并与功能核对

三次合并采用普通合并提交，均由 Git 正常完成。每次合并前用 `git rev-list --left-right --count` 和 `git merge-base` 核对依赖。合并完成的 `a777cde` 包含四个源提交，其 Git tree 和 rc.9 的 `2947c4d` 一致。后续修复从这个树开始。

| 来源 | 保留的功能与数据边界 |
| --- | --- |
| Miuix UI | 曲库、首页、设置、完整与迷你播放器、布局编辑、MIDI 与 JSON 导入。最终保留 rc.9 的 Miuix 0.9.5-rc03 和 Symbol Icons。 |
| 在线曲库 | DFHS1、目录与详情缓存、搜索、下载、离线重开、本地导入事务、文件摘要校验。 |
| 游戏内音乐中心 | 在线目录、收藏与最近播放、兼容性预检、Root 授权状态、正式版更新与 APK 校验。 |
| 连续 Root | 连续调度、Helper/Dispatcher、播放锁、暂停/恢复、STOP、Cleanup、异常恢复、过期回报隔离、倍速和半音选项。 |

曲库使用每首曲目的受校验文件和元数据，设置使用 DataStore 和 SharedPreferences。整合过程中没有引入 SQL 表或数据库迁移。收藏字段在旧曲谱中缺省为关闭，在线收藏沿用原共享记录。根输入协议与时间轴沿用 rc.9。

## 后续开发

以 `main` 为正式产品基线。后续 feature 分支从 `main` 开出，验证后回到 `main`。从 `main` 上实际构建的提交创建正式版本标签。原开发分支作为历史记录保留。

实机、所有 JVM 变体、Lint 和版本发布证据见 [2.4.0 验收报告](RELEASE_2_4_0_REPORT.md)。
