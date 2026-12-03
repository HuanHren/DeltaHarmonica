# DeltaHarmonica RC04 真机视觉验收

小米 23127PN0CC、Android 17 API 37。RC03 对照、RC04 第一版及 RC04 最终版各通过 33 项隔离仪器测试。截图中的曲名、库内容与演奏状态来自测试用例。

| 场景 | 最终版真机证据 |
| --- | --- |
| 曲库首屏与列表 | [近期与全部曲目](miuix-0.9.5-rc04-evidence/rc04-final/library-recent-light.png) · [列表扫描](miuix-0.9.5-rc04-evidence/rc04-final/library-list-light.png) · [曲目操作](miuix-0.9.5-rc04-evidence/rc04-final/library-track-actions.png) |
| 完整播放器 | [浅色](miuix-0.9.5-rc04-evidence/rc04-final/player-light.png) · [深色](miuix-0.9.5-rc04-evidence/rc04-final/player-dark.png) · [横屏大字号](miuix-0.9.5-rc04-evidence/rc04-final/player-large-font-landscape.png) |
| 迷你播放器 | [曲库底部控制栏](miuix-0.9.5-rc04-evidence/rc04-final/library-mini-player.png) |
| 设置 | [总览](miuix-0.9.5-rc04-evidence/rc04-final/settings-index.png) · [播放与输入](miuix-0.9.5-rc04-evidence/rc04-final/settings-playback.png) · [浅色主题](miuix-0.9.5-rc04-evidence/rc04-final/settings-light.png) · [深色主题](miuix-0.9.5-rc04-evidence/rc04-final/settings-dark.png) |
| 导航材质和收起 | [仅玻璃](miuix-0.9.5-rc04-evidence/rc04-final/home-glass-only.png) · [仅模糊](miuix-0.9.5-rc04-evidence/rc04-final/home-blur-only.png) · [滚动时底栏收起](miuix-0.9.5-rc04-evidence/rc04-final/settings-navigation-hidden.png) |
| 横屏原生浮窗 | [展开](miuix-0.9.5-rc04-evidence/rc04-final/overlay-landscape-expanded.png) · [收起](miuix-0.9.5-rc04-evidence/rc04-final/overlay-landscape-collapsed.png) · [吸附布局](miuix-0.9.5-rc04-evidence/rc04-final/overlay-snap-layout.png) · [暂停控制](miuix-0.9.5-rc04-evidence/rc04-final/overlay-paused-controls.png) |

独立评审为 88/100，详细评分和逐轮修正见[设计评审](UI_UX_DESIGN_REVIEW.md)。浮窗截图来自真机运行的隔离宿主。目标游戏内的触控穿透、拖动手感、持续演奏和实际发声属于待验收项。

[最终隔离测试记录](../app/build/reports/miuix-rc04/rc04-final-device.log) · [同机性能数据](UI_UX_PERFORMANCE_COMPARISON.md)
