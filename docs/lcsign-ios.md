# iOS 未签名 IPA 构建与 `lcsign` 本地自签安装指南

本项目在 GitHub Actions (`macos-15`) 上自动编译产出**无签名、无越权 Entitlements** 的 `PocketLink-iOS-v1.3.6-unsigned.ipa`，专门适配本地证书工具 `lcsign` 直接重签安装到 iPhone。

## 1. 获取未签名 IPA

1. 将本仓库推送到你的 GitHub（私有或公开仓库均可）。
2. 打开仓库 **Actions → iOS Unsigned IPA Build**（可手动点 `Run workflow` 触发）。
3. 等待构建完成（约 2~4 分钟），在 Artifacts 下载 **`PocketLink-iOS-Unsigned-IPA`**，解压得到 `PocketLink-iOS-v1.3.6-unsigned.ipa`。

## 2. 使用 `lcsign` 签名并安装

示例命令（按你本机证书路径替换）：

```bash
lcsign \
  -k /path/to/your_cert.p12 \
  -p "你的证书密码" \
  -m /path/to/your_profile.mobileprovision \
  -o PocketLink-iOS-v1.3.6-signed.ipa \
  PocketLink-iOS-v1.3.6-unsigned.ipa
```

> 说明：`PocketLink-iOS-v1.3.6-unsigned.ipa` 内嵌了 `Payload/PocketLink.app/Frameworks/WebRTC.framework`，且不包含 Push Notification / App Group / Network Extension (VPN) 等特殊 Entitlements，个人开发者证书或自签证书均可一次性通过重签。

重签时请保留应用 `Info.plist` 中的 `NSFaceIDUsageDescription`。安装后可在「设置 → 远控与隐私」中选择是否开启本机生物验证和黑屏前画面参考。锁屏时的验证默认开启，画面参考默认关闭，详见[远控与隐私](../README.md#远控与隐私)。

## 3. 与梯子 / 代理软件共存说明

- PocketLink **完全不使用 iOS VPN 隧道**，可与 Shadowrocket、Surge、Clash、Loon、Quantumult X 长期同时开启。
- 两端优先尝试直连。直连受限时，配置了 TURN 的 Worker 可提供中继。可在远控快捷菜单查看实际连接方式。如需按网络环境调整代理规则，可将自己的 Worker 域名与 TURN 域名设为 `DIRECT`。
