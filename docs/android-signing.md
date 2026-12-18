# PocketLink 安卓签名

从 Android v1.2.1 起，正式版和体验版使用同一把固定密钥。两个版本的包名不同，请一直更新所选的那一版。签名改变的旧包无法直接升级到固定签名版。请勿在新版本验证前卸载仍在使用的应用。

| 类型 | 应用 ID | GitHub 下载项 |
| --- | --- | --- |
| 正式版 | `com.pocketlink.host` | `PocketLink-Android-APK` |
| 体验版 | `com.pocketlink.host.preview` | `PocketLink-Android-Preview-APK` |

## 发版

1. 保持应用 ID 和签名证书不变，发布新版本时递增 `android/app/build.gradle.kts` 的 `versionCode`，同步修改 `versionName` 和构建文件名。
2. 受信分支的 GitHub Actions 先运行测试、生成未签名 APK，再由独立的签名任务加载密钥。拉取请求不执行签名。请勿安装 `ci-unsigned-not-installable` 中的中间文件。
3. 签名脚本检查包名、调试标志、对齐和签名前后的证书 SHA-256。公开指纹保存在 [signing-cert.sha256](../android/signing-cert.sha256)。签名库或口令缺失、指纹不匹配时停止发布。请先找回原密钥，不要以修改指纹或重建密钥来消除报错。
4. 下载后可用 Android SDK 的 `apksigner verify --print-certs` 复核 APK。覆盖安装通常保留应用数据。系统撤回权限、无线调试失效或重启后服务停止时，仍须按设备提示处理。

## 密钥管理

签名库为 PKCS12，别名 `pocketlink`。仓库的 Actions Secrets 保存 `POCKETLINK_ANDROID_KEYSTORE_BASE64`（签名库的 Base64）和 `POCKETLINK_ANDROID_KEYSTORE_PASSWORD`（签名库密码）。仅允许受信任的维护者修改工作流和签名脚本。不要把密钥、编码内容或密码写进 Git、构建产物、日志或聊天。

独立备份签名库和密码。GitHub 不提供已保存 Secret 的明文下载。迁移时从原备份恢复，用公开指纹核对后再写回。脚本在本地可以读取环境变量 `ANDROID_SIGNING_KEYSTORE` 和 `ANDROID_SIGNING_PASSWORD`，在已配置的 Mac 上也可直接使用登录钥匙串。仅签署自己核实过的构建。

```sh
bash android/sign-apk.sh release path/to/app-release-unsigned.apk path/to/release.apk
bash android/sign-apk.sh preview path/to/app-preview-unsigned.apk path/to/preview.apk
```
