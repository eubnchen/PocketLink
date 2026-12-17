# PocketLink

[![Signaling Worker CI](https://github.com/eubnchen/PocketLink/actions/workflows/signaling-ci.yml/badge.svg)](https://github.com/eubnchen/PocketLink/actions/workflows/signaling-ci.yml)
[![Android APK Build](https://github.com/eubnchen/PocketLink/actions/workflows/android-apk.yml/badge.svg)](https://github.com/eubnchen/PocketLink/actions/workflows/android-apk.yml)
[![iOS Unsigned IPA Build](https://github.com/eubnchen/PocketLink/actions/workflows/ios-unsigned-ipa.yml/badge.svg)](https://github.com/eubnchen/PocketLink/actions/workflows/ios-unsigned-ipa.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

开源、免账号、零成本跨端手机远控工具：使用 **iPhone** 随时随地免电脑远程控制 **Android 11+ / 15+ 手机（免 Root，含小米澎湃 OS 权限与保活适配）**。

## 核心特性

- **免录屏同意弹窗**：内置 `scrcpy-server v5.1`，同时支持 **Android 11+ 无线调试 6 位码自配对** 与 **Shizuku 一键激活**。
- **零二次转码硬解**：Android 端 `MediaCodec` H.264 原始码流经 WebRTC `video` DataChannel 切片直达 iPhone 原生 `VideoToolbox` / `AVSampleBufferDisplayLayer` 硬件渲染，带缓冲高水位防堆积与 `RESET_VIDEO` 秒级恢复。
- **0 元跨网、不抢系统 VPN**：Cloudflare Workers + SQLite Durable Objects（Hibernation WebSocket 免费额度）做极简信令，WebRTC 优先局域网/P2P 直连，回落 Cloudflare Calls 免费 TURN（含 TLS 443），与 iOS 代理工具（Surge / Shadowrocket / Clash 等）和平共存。
- **端到端加密与零账号**：面对面扫码交换 256-bit `pairSecret`，通过 HKDF 派生隔离密钥，信令层 SDP/ICE 全程 AES-256-GCM 加密，防止信令层窥探或篡改 DTLS 指纹。
- **中文打字 & 剪贴板 & 轻量通知**：中文输入通过 `scrcpy` 原子剪贴板粘贴直出（无需第三方 ADB 键盘）；支持双向剪贴板、息屏唤醒/息屏隐私控机，以及可选的轻量通知历史抽屉。
- **全自动云端构建**：GitHub Actions 自动产出 Android `.apk` 和供 `lcsign` 本地自签的 iOS 未签名 `.ipa`。

## 工程结构

```text
PocketLink/
├── docs/                  # 通信协议规范、澎湃 OS 权限指南、lcsign 自签说明
├── signaling-worker/      # [阶段 1] Cloudflare Workers + SQLite DO 信令服
├── android/               # [阶段 2] Android 被控端 (Kotlin + Jetpack Compose)
├── ios/                   # [阶段 3] iOS 主控端 (SwiftUI + XcodeGen + PocketLinkCore)
└── .github/workflows/     # Worker CI / Android APK / iOS 未签名 IPA 构建流水线
```

## 快速部署与使用

1. **部署信令服**（详见 [`signaling-worker/README.md`](signaling-worker/README.md)）：
   ```bash
   cd signaling-worker
   npm install
   npx wrangler login
   # 可选：设置个人访问口令，防止公网盗刷 TURN
   npx wrangler secret put ACCESS_PASSCODE
   # 可选：配置 Cloudflare Realtime TURN（1 TB/月免费额度）
   npx wrangler secret put CF_TURN_KEY_ID
   npx wrangler secret put CF_TURN_API_TOKEN
   npx wrangler deploy
   ```
2. **安装 Android 端**：从 GitHub Actions `PocketLink-Android-APK` 下载 `PocketLink-Android-v1.0.0.apk` 安装到 Android 手机，按 App 内「澎湃 OS / Android 权限体检」完成无线调试或 Shizuku 激活。
3. **安装 iOS 端**：从 GitHub Actions `PocketLink-iOS-Unsigned-IPA` 下载 `PocketLink-iOS-v1.0.0-unsigned.ipa`，使用 `lcsign` 签名安装到 iPhone。
4. **扫码配对**：打开 Android 端首页二维码，用 iPhone 端扫码即可直连。

详细协议见 [`docs/protocol.md`](docs/protocol.md)。

## 开源许可与致谢

本项目基于 [MIT License](LICENSE) 开源。核心免同意抓屏与控制能力基于优秀的开源项目 [`Genymobile/scrcpy`](https://github.com/Genymobile/scrcpy)（v5.1）、[`libadb-android`](https://github.com/MuntashirAkon/libadb-android)、[`Shizuku`](https://github.com/RikkaApps/Shizuku)、[`stream-webrtc-android`](https://github.com/GetStream/webrtc-android) 与 [`stasel/WebRTC`](https://github.com/stasel/WebRTC)。

