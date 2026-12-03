# DeltaHarmonica 迁移至 Miuix 0.9.5-rc04

当前工作目录原来指向分离的 2.2.0 提交 `0912b9e`。原目标分支已从本地和远端移除，本轮在包含 RC03 及整合成果的 2.4.0 主线 `6d91d23` 上恢复了同名本地分支。

| 组件 | 2.4.0 基线 | 本轮 |
| --- | --- | --- |
| Miuix UI、Preference、Blur、Material、Glass、Symbol Icons | 0.9.5-rc03 | 0.9.5-rc04 |
| Compose Multiplatform 和 AndroidX UI 测试 | 1.13.0-rc01 | 1.13.0 |
| Kotlin 与 Compose Compiler 插件 | 2.4.21 | 2.5.0 |
| AGP / Gradle Wrapper | 9.5.1 / 9.9.1 | 9.5.1 / 9.9.1 |
| SDK | 编译 37.2，目标 35，最低 26 | 编译 37.2，目标 35，最低 26 |
| Compose BOM | 直接声明各依赖版本 | 直接声明各依赖版本 |

RC04 的 Android AAR 继续由 Gradle 根据无后缀坐标解析。Kotlin Archive 适用于这次发布的 Apple 和 Web 平台产物。UI AAR 声明依赖 Compose Foundation 1.13.0、Kotlin stdlib 2.5.0、Navigation Event 1.2.0 及同版 Symbol Icons。Blur 要求 API 33，应用在低版本继续走实色回退。仓库没有调用这次重命名的两个 Symbol，源码无需重命名。 [官方发布说明](https://github.com/compose-miuix-ui/miuix/releases/tag/v0.9.5-rc04) · [标签构建配置](https://github.com/compose-miuix-ui/miuix/blob/v0.9.5-rc04/gradle/libs.versions.toml)

RC04 修正了模糊采样边界、残留内边距及玻璃裁剪坐标，应用继续使用上游材质。底栏保持 Blur 和 Glass 独立开关，设置详情只在内容进入顶栏时录制背景。删除了未使用的 Compose 预览和调试工具声明。

Gradle 解析确认 RC04 的 Android 变体、AndroidX UI 1.13.0 和 Kotlin stdlib 2.5.0。构建环境中 Maven Central 部分资源请求返回 403，此次验证使用本地 Maven 缓存和 Google 托管的 Central 镜像。Android AAR 按发布元数据的 SHA-256 校验。工程中的正常仓库声明继续使用 Maven Central。 [RC03 依赖树](../app/build/reports/miuix-rc04/rc03-dependencies.log) · [RC04 依赖树](../app/build/reports/miuix-rc04/rc04-dependencies.log)

API 37 真机使用同一签名的隔离宿主和测试包。为适配设备上已装的较高隔离版本，RC03 对照和 RC04 分别以本地构建覆盖项设置隔离版本号 10 和 11。测试脚本接受已固定小米型号的 API 36 或 37，并继续校验设备身份、宿主和测试包身份、签名及 APK 哈希。正式构建沿用主线 2.4.0 的应用版本与签名。
