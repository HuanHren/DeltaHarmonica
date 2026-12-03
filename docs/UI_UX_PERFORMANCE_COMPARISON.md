# DeltaHarmonica RC04 性能对照

使用同一台小米 23127PN0CC、Android 17（API 37）、同名隔离包和同一组设置滚动用例。RC03 取自 2.4.0 主线。每版执行 7 次停止进程后启动，前 1 次单独记录，表格取后 6 次的 `am start -W` TotalTime 中位数。设置帧统计来自 8 次进程内实时间隔滑动及 Android `gfxinfo`。

| 版本 | 冷启动中位数 | 设置滚动 P95 | P99 | Android 标记卡顿 |
| --- | ---: | ---: | ---: | ---: |
| RC03 对照 | 674 ms | 9 ms | 27 ms | 4 / 380（1.05%） |
| RC04 第一版 | 707.5 ms | 8 ms | 36 ms | 5 / 384（1.30%） |
| RC04 最终版 | **645 ms** | **8 ms** | 31 ms | 4 / 384（1.04%） |

最终版冷启动中位数较同机 RC03 低 29 ms，较 RC04 第一版低 62.5 ms。设置滚动 P95 较 RC03 低 1 ms，P99 高 4 ms。

第二版将恢复前台时的权限、后端和校准刷新放到首屏之后，保留后续刷新。应用只在状态栏主题或背景实际变化时写入对应窗口属性。封面使用缓存的本地绘制数据，曲库加载时无需逐曲解码图片或打开演奏脚本。导航在退出后暂停背景录制，设置详情滚动时才启动顶栏录制。

历史的 359 ms 和 607 ms 分别来自更早的升级前及 Beta 隔离构建。不同系统版本、安装状态和应用代码下的结果用于参考。同机对照的数据仍受系统负载和 ART 状态影响。

[RC03 冷启动](miuix-0.9.5-rc04-evidence/rc03/cold-launch.json) · [RC03 帧数据](miuix-0.9.5-rc04-evidence/rc03/settings-scroll-framestats.txt) · [RC04 第一版冷启动](miuix-0.9.5-rc04-evidence/rc04-round1/cold-launch.json) · [RC04 第一版帧数据](miuix-0.9.5-rc04-evidence/rc04-round1/settings-scroll-framestats.txt)

[RC04 最终版冷启动](miuix-0.9.5-rc04-evidence/rc04-final/cold-launch.json) · [RC04 最终版帧数据](miuix-0.9.5-rc04-evidence/rc04-final/settings-scroll-framestats.txt)
