# DeltaHarmonica 主线整合

## 分支整合 · COMPLETE

2026-12-03 拉取并核对远端引用。GitHub 默认分支、旧工作区主线和公开 `v2.4.0` 指向 `6d91d23`。既有工作树保留在原目录，并以 detached HEAD 释放分支。没有新建分支。

| 来源 | 核对与处理 |
| --- | --- |
| 既有 UI/UX、Miuix Beta、RC03、2.4.0 | `f874c96`、`0912b9e`、`73092cf` 和 `6d91d23` 已位于主线历史。 |
| 在线曲库及游戏内音乐中心 | `b337a8c`、`dbfab9f` 经 `merge-base --is-ancestor` 确认已包含。 |
| `feature/miuix-ui-overhaul` | 分支尖端已在主线。RC04 工作区文件单独核对后，由 `72ca943` 纳入。 |
| `feature/root-scheduler-2.5.0` | 本地和远端尖端同为 `f39e527`，有 13 个独有提交，由 `ecea543` 全部合入。 |

切换前保存完整 tracked patch 与未跟踪文件清单。切换后的 tracked patch 哈希和未跟踪文件清单与备份逐项一致。其余历史验收文件保留在原路径。合并自动完成，检查了 Miuix 依赖、原签名配置、API 36/37 设备检查以及 8 项 Root 隔离用例计数，Debug 构建与 455 项 JVM 测试通过。

## 远端同步与清理 · COMPLETE

通过普通快进推送更新 `origin/main` 至 `ecea5430135fc98614f00bfc49d8e7d914f6e412`，并核对服务器返回的完整提交 ID。确认分支尖端均为 `main` 祖先后，删除本地 `feature/miuix-ui-overhaul` 和 `feature/root-scheduler-2.5.0`，以及远端 `feature/root-scheduler-2.5.0`。

清理后本地和远端各只列出 `main`。`v2.3.0` 和 `v2.4.0` 标签仍指向原对象，历史 Release 保留。
