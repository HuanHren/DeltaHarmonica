# DeltaHarmonica UI/UX 设计评审

## 设计方向

选择「簧片演奏台」。最终封面由曲目 ID 稳定生成颜色、方向和簧舌长度，库中小图与播放器展开后的簧板图案保持一致。曲库为浏览密度服务，演奏页给曲名、进度和主操作留出空间。范围、倍速和导航用窄短划标出选中项。中文排版沿用系统字形，以层级、对齐和留白区分信息。

考虑过保留封面画廊并加强材质，也考虑过把页面全部改成平铺列表。前者会在曲库保留一个较高的浏览门槛，后者会让完整播放器失去封面与演奏状态的主次。最终把更鲜明的表达放在封面，将操作区域做得紧凑。曲库和迷你播放器沿用共享封面及曲名转场。页面只使用短淡入，停止和暂停等手势有独立反馈。

Anthropic 的资料提供了以题材定视觉语言、削减装饰和让独立评审者看实际运行结果的方法。Salt Player 和 Gramophone 用于观察曲库浏览与完整播放器的分工，Miuix 和 HyperOS 用于把握偏好行和状态反馈。 [Claude Cookbook](https://platform.claude.com/cookbook/coding-prompting-for-frontend-aesthetics) · [官方 frontend-design 指南](https://github.com/anthropics/skills/blob/main/skills/frontend-design/SKILL.md) · [独立评审研究](https://www.anthropic.com/research/harness-design-long-running-apps) · [Salt Player](https://play.google.com/store/apps/details?id=com.salt.music) · [Gramophone](https://github.com/FoedusProgramme/Gramophone) · [Miuix](https://compose-miuix-ui.github.io/miuix/components/index)

## 首轮独立诊断

产品设计评审者查看了历史实机截图并核对页面代码，指出三张等高大封面占据过多首屏、完整播放器的分散胶囊削弱操作层级，以及迷你播放器和导航形成双层浮动卡片。对应改动为可横向浏览的紧凑近期条目、左对齐演奏区和共享轨道式选择、带细进度线的平整迷你控制栏。设置评审聚焦重复用途说明和同形图标底色，采用两组平齐的原生偏好行和实时摘要。历史截图用于定位问题，单独用 Android 17 的 RC03 对照本轮实现。

## Android 17 同机独立评审

| 实机版本 | 设计 /30 | 原创性 /30 | 工艺 /20 | 易用 /20 | 总分 |
| --- | ---: | ---: | ---: | ---: | ---: |
| RC03 对照 | 23 | 19 | 16 | 18 | 76 |
| RC04 第一版 | 25 | 24 | 17 | 17 | 83 |
| RC04 第二版 | 26 | 26 | 18 | 18 | **88** |

独立评审者查看了 8 个对应场景的设备截图并参照隔离测试结果。第一版将首屏可见曲目从约 5 行增至 7 行。评审指出近期第二项被视口截断，停止图标近似电源键，禁用的播放按钮仍很醒目，设置首页缺少外观入口，大图案仍像通用均衡器。

第二版将近期宽度改为随视口计算，曲名在条目内截断。停止改为方形，禁用播放同时降低底色与字形权重。外观直接进入设置首页。封面改画带固定螺丝、两排槽和簧舌的簧板，同一曲目跨列表、播放器及迷你控制栏保持同一图样。

独立评审复看第二版的实际截图，确认了以上四组修正。总分、设计与原创性均达到目标。评审指出个别缩略图辨识度接近，悬浮窗中跳过半音与音量控件的提示仍比主演奏操作弱。横屏浮窗评分采用隔离预览及测试结果，游戏画面中的触控与拖动体验仍待联合验收。

[RC03 对照](miuix-0.9.5-rc04-evidence/rc03/library-recent-light.png) · [RC04 第一版](miuix-0.9.5-rc04-evidence/rc04-round1/library-recent-light.png) · [RC04 第二版](miuix-0.9.5-rc04-evidence/rc04-final/library-recent-light.png)
