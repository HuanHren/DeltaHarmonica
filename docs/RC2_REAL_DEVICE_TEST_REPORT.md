# rc.2 真机安装与数据保护

## 环境

Xiaomi 23127PN0CC，Android 17 / API 37，1200 × 2670，480 dpi，Magisk 31.0。游戏包 `com.tencent.tmgp.dfm`，已安装版本 `1.201.37119.49`（2362）。正式应用由 2.4.0（7）覆盖安装到 2.5.0-rc.2（9）。API 36 的 33 项回归使用独立 Pixel 6a AVD。

## 步骤与结果

| 检查 | 预期 | 实测 |
| --- | --- | --- |
| 身份 | 正式包名、原证书和候选版本 | **PASS**。包名 `com.huanhren.deltaharmonica`，设备 APK SHA-256 对上本地候选，Signer SHA-256 为 `25a5a0a57bae88831d3849721d5f9ce69cd438196b82d704999eac2908739154`。 |
| 安装 | 原地更新 | **PASS**。使用 `adb install -r`，固定小米路由和 Android 用户。 |
| 受保护数据 | 现有文件和权限摘要一致 | **PARTIAL**。首轮覆盖前后 67 个文件逐个校验一致。最终覆盖时 66 个文件一致，悬浮播放器纵向位置 `anchor_player_LANDSCAPE_y` 一项处于写入中。Android 的 `overlay_ui.xml.bak` 与安装前原文件摘要一致。曲库、收藏／最近播放数据、校准、在线缓存和其余偏好一致。应用目录未发现独立 `databases` 目录。UID、悬浮窗授权、Magisk 持久授权一致。 |
| 启动 | 正式包冷启动 | **PASS**。初轮 Package Manager 确认安装，`am start -W` 返回 `Status: ok`。最终包与设备端 APK 字节一致，随后启动与多次实际游戏播放均有日志。可读取正式曲库中的《老男孩 (1).mid》及既有样本行。 |
| 真机 Android 16 | 按任务书环境复测 | **NOT TESTED**。当前小米已升级系统；API 36 有独立模拟器数据。 |

安装前先检查本机 APK 与手机 2.4.0 的证书，再采集保护文件和应用权限证据。首次构建受本机 Maven 元数据缓存命中范围影响，使用原有 Central 镜像初始化脚本后完成。最终安装比对保留原始文件清单、旧坐标备份摘要和单字段差异证据。

证据见 `exports/rc2-evidence/install-verification.log`、`final-install-verification.log` 与 `apk-sha256.txt`。保护文件哈希清单保留在本地验收目录。
