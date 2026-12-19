# 发布签名和恢复演练

当前策略是本机签名。Android CI 仅有仓库读取权限，下载公开的 v2.6.5 APK，核对文件 SHA-256、包名、签名者数量、证书和对齐。该任务用于校验公开基准。每个新候选包都必须在发布前单独执行下方校验。

## 本机构建配置

Gradle 可从用户目录的 `gradle.properties` 读取 `DH_RELEASE_STORE_FILE`、`DH_RELEASE_STORE_PASSWORD`、`DH_RELEASE_KEY_ALIAS` 和 `DH_RELEASE_KEY_PASSWORD`。四项齐全时构建已签名 Release。凭据仅限受控本机，切勿写入项目目录。也可以先生成未签名包，在独立的本机签名步骤中使用长期密钥。

## 发版前核对

1. 先检查版本名与 versionCode。发新版时递增 versionCode。正式包名固定为 `com.huanhren.deltaharmonica`。
2. 用受控本机的长期密钥签名。凭据留在仓库之外，禁止在命令行、日志或构建产物中保存明文密码。
3. 在 PowerShell 7 中设置 `ANDROID_HOME` 和 JDK 21，再执行以下命令。脚本失败就停止发布。通过后还要在有备份的测试设备验证覆盖升级与数据保留。

```powershell
./scripts/verify-release.ps1 -Apk <上一个可信正式版.apk>
./scripts/verify-release.ps1 -Apk <候选包.apk>
```

v2.6.4 和 v2.6.5 的证书 SHA-256 为 `0a8ba00b8c79d41cd9b419b2b9d8ad15dbdf31d4b183ae359eec96876fc0912a`。脚本输出的 file 是每个 APK 各自的 SHA-256，可写入下载校验清单。遇到指纹不符时先找回原密钥。禁止直接改基准、生成替代密钥或要求用户卸载。

## 离线备份与恢复

- 由持有人把已加密的原始 PKCS#12 文件备份到两份独立、加密、离线的介质，分开保管。逐份核对 `Get-FileHash -Algorithm SHA256` 与原件相同。另记密钥别名、证书指纹、可信历史 APK 及其摘要。仓库和 CI 产物均不存放密钥。
- 在独立的离线密码库保存可恢复的密钥库密码和密钥密码，并确认有独立恢复途径。只有 Windows 本机 DPAPI 文件无法证明换机后仍能解密。
- 在隔离的受信任环境中从备份读取 PKCS#12，执行 `./scripts/test-release-key.ps1 -Pkcs12 <备份.p12>`，按提示输入密码。脚本以内存密钥签名随机挑战并验签，不导出私钥。
- 在恢复环境中用该密钥签署一次本地候选包，再运行上方两次 APK 校验。只记录日期、介质编号、证书指纹和通过状态。每次换机、变更保管人或备份后重做演练。未通过时保留原件并暂停发版。

## 将来启用远程签名的前提

当前工作流没有任何签名凭据入口。只有经持有人另行授权，才在 GitHub 创建受保护的 `release` 环境，限定受保护版本标签，开启独立审批并禁止自审。仓库套餐不支持这些限制时继续本机签名。届时只把密钥与密码保存为环境级 Secrets，分离构建和签名任务，审批后在临时目录签名并删除密钥，复核候选包指纹和版本，再允许发布。

参考 [Android 应用签名](https://developer.android.com/studio/publish/app-signing) 与 [GitHub 部署环境](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments)。
