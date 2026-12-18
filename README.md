# PocketLink

[![Signaling Worker CI](https://github.com/eubnchen/PocketLink/actions/workflows/signaling-ci.yml/badge.svg)](https://github.com/eubnchen/PocketLink/actions/workflows/signaling-ci.yml)
[![Android APK Build](https://github.com/eubnchen/PocketLink/actions/workflows/android-apk.yml/badge.svg)](https://github.com/eubnchen/PocketLink/actions/workflows/android-apk.yml)
[![iOS Unsigned IPA Build](https://github.com/eubnchen/PocketLink/actions/workflows/ios-unsigned-ipa.yml/badge.svg)](https://github.com/eubnchen/PocketLink/actions/workflows/ios-unsigned-ipa.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

PocketLink 是开源的跨端手机远控工具。使用 **iPhone** 控制 **Android 11 及以上手机**，支持免 Root 和小米澎湃 OS 权限引导。

## 核心特性

- **免录屏同意弹窗**：内置 `scrcpy-server v5.1`，同时支持 **Android 11+ 无线调试 6 位码自配对** 与 **Shizuku 一键激活**。
- **零二次转码硬解**：Android 端 `MediaCodec` H.264 原始码流经 WebRTC `video` DataChannel 切片直达 iPhone 原生 `VideoToolbox` / `AVSampleBufferDisplayLayer` 硬件渲染，带缓冲高水位防堆积与 `RESET_VIDEO` 秒级恢复。
- **跨网连接**使用 Cloudflare Workers 和 Durable Objects 交换信令，视频和控制数据优先通过 WebRTC 直连。配置 TURN 后可在直连失败时使用中继，费用以服务商当前套餐和用量为准。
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
   # 可选：配置 Cloudflare Realtime TURN
   npx wrangler secret put CF_TURN_KEY_ID
   npx wrangler secret put CF_TURN_API_TOKEN
   npx wrangler deploy
   ```
2. 从 GitHub Actions 的 `PocketLink-Android-APK` 下载 `PocketLink-Android-v1.2.2.apk`，按[安卓四步引导](docs/hyperos-setup.md)操作。先用安卓手机扫描 Worker 配置码或填写网址与口令，再从无线调试和 Shizuku 中任选一种激活方式。完成后台设置后打开设备配对码。
3. 从 `PocketLink-iOS-Unsigned-IPA` 下载 `PocketLink-iOS-v1.2.0-unsigned.ipa`，按[签名说明](docs/lcsign-ios.md)签名安装到 iPhone。
4. 等安卓端信令在线，用 iPhone 扫安卓端显示的设备配对码。安卓端更改 Worker 网址或口令后，iPhone 需要重新扫码。

**安卓升级** 从 v1.2.1 起，正式版和体验版各自支持固定签名更新。旧临时签名的安装包无法直接覆盖。请保留可用的旧版，先在另一个包名下完成新配置。后续更新时请选择同一版本类型。详见[安卓签名与升级](docs/android-signing.md)。

想保留旧版时，下载 `PocketLink-Android-Preview-APK` 中的 `PocketLink-Android-v1.2.2-preview.apk`。它以「PocketLink 体验版」独立安装，需要单独导入配置、激活并配对。测试时只开启一个版本的远控待机。

## iPhone 悬浮圆点

| 手势 | 操作 |
| --- | --- |
| 单击 | 回到安卓桌面，保持远控连接 |
| 双击 | 打开安卓多任务 |
| 按住 3 秒后松开 | 打开远控快捷面板 |
| 按到 5 秒再拖动 | 移动圆点，松手后贴边 |

圆点会避开 iPhone 的输入栏和键盘。远控画面的左右边缘仍可使用安卓原有的滑动返回手势。

详细协议见 [`docs/protocol.md`](docs/protocol.md)。

## 开源许可与致谢

本项目基于 [MIT License](LICENSE) 开源。核心免同意抓屏与控制能力基于优秀的开源项目 [`Genymobile/scrcpy`](https://github.com/Genymobile/scrcpy)（v5.1）、[`libadb-android`](https://github.com/MuntashirAkon/libadb-android)、[`Shizuku`](https://github.com/RikkaApps/Shizuku)、[`stream-webrtc-android`](https://github.com/GetStream/webrtc-android) 与 [`stasel/WebRTC`](https://github.com/stasel/WebRTC)。
