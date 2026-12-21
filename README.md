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
2. 从 GitHub Actions 的 `PocketLink-Android-APK` 下载 `PocketLink-Android-v1.3.7.apk`，按[安卓四步引导](docs/hyperos-setup.md)操作。先用安卓手机扫描 Worker 配置码或填写网址与口令，再从无线调试和 Shizuku 中任选一种激活方式。完成后台设置后打开设备配对码。
3. 从 `PocketLink-iOS-Unsigned-IPA` 下载 `PocketLink-iOS-v1.3.7-unsigned.ipa`，按[签名说明](docs/lcsign-ios.md)签名安装到 iPhone。
4. 等安卓端信令在线，用 iPhone 扫安卓端显示的设备配对码。安卓端更改 Worker 网址或口令后，iPhone 需要重新扫码。

**安卓升级** 从 v1.2.1 起，正式版和体验版各自支持固定签名更新。旧临时签名的安装包无法直接覆盖。请保留可用的旧版，先在另一个包名下完成新配置。后续更新时请选择同一版本类型。详见[安卓签名与升级](docs/android-signing.md)。

想保留旧版时，下载 `PocketLink-Android-Preview-APK` 中的 `PocketLink-Android-v1.3.7-preview.apk`。它以「PocketLink 体验版」独立安装，需要单独导入配置、激活并配对。测试时只开启一个版本的远控待机。

## 双端首页

两端跟随系统切换日间、夜间外观。安卓端管理待机、授权和配对，iPhone 端可以切换设备、查看上次同步的摘要并发起连接。点击控制时长，可依次查看今日、本周、本月和累计。按安卓设备本地时间计算，每周从周一开始。统计从升级后的首次实际传输画面开始，旧版本没有保存的记录不会补算。

安卓端点击首页时钟，可选择「自动截取锁屏时钟」。该选项默认关闭。开启后，在已验证的远控连接中显示安卓竖屏锁屏时，应用从现有视频中尝试识别上方的日期和时间。只保留最近一次成功识别的小图，标注截取时间。时钟附近的壁纸和其他元素也可能出现在小图中。无法识别、锁屏画面受保护或尚无截图时，显示绘制的时钟。关闭可清除安卓本机截图，下次同步时清除 iPhone 上的副本。

启用「轻量通知同步」并授予通知使用权后，会按应用统计通知栏中仍然存在的普通通知。该数字受合并、静音和清除影响，与应用内部的未读消息数可能不同。远控中的通知历史功能仍按原设置工作。iPhone 断开后显示上次同步结果。删除配对会清除该设备的本地摘要。

## 远控与隐私

### v1.3.7 单机连接与画面恢复

升级时使用和原来相同的安卓版本类型，在 iPhone 上沿用原签名和应用标识。请保留已有配对，打开安卓端待机后再连接。

- 信令在线只表示可以发起连接。安卓端显示投屏准备进度，成功送出首个关键帧后才显示正在传送画面。
- iPhone 会显示当前在等待安卓启动、接收画面还是解码。控制通道正常时，投屏中断先单独恢复一次，固定画质也可原档重启。仍无画面时可点「重新启动画面」。持续失败时可记录两端的状态文字，无需提供口令、配对码或屏幕内容。
- 两端都升级后，安卓等 iPhone 准备好接收再传送首帧。无线调试检查只读取完整的一行结果，超时会结束本次启动。

### 锁屏验证

轻点已配对的手机开始连接。若旧版开启过「每次连接前」，请在 iPhone 的「设置 → 远控与隐私」里点一次「改为仅锁屏时验证」，由机主确认这次变更。取消会保留原保护。已经使用按需验证或手动模式的用户无需迁移。

默认启用「仅在安卓锁屏时使用面容 ID」。安卓须连续两次报告同样的锁屏和电源状态，亮屏时还要收到本次锁屏的可见画面。桌面、状态未知和单纯黑屏不会自动验证。关闭后可从设备菜单单次选择「锁屏时验证并唤醒」。验证取消或复查超时后，可轻点右上角重试。

iPhone 验证通过后会复查安卓状态。熄屏且锁定时可申请亮屏。如果安卓已经允许滑动进入，PocketLink 会在验证有效期内申请由系统收起锁屏。系统要求 PIN、指纹或不允许当前应用收起锁屏时，仍需在安卓手机上解锁。确认解锁并收到新的可见画面后自动恢复控制。PocketLink 不保存或输入锁屏密码，也不处理支付验证。

同一次远控最多自动验证一次、唤醒一次、申请收起锁屏一次。短暂断网和自动重连不会重置这些次数。自动验证结果最长有效 15 秒。右上角菜单可查看状态、刷新画面或结束连接。

### 跨网连接与弱网恢复

- 安卓端会在默认网络变化后重连信令，检查待机心跳回复。常驻通知可直接停止待机。网络、系统后台限制和无线调试授权仍可能影响可用性。
- iPhone 在短暂网络中断时暂停输入，给原连接 5 秒恢复。恢复后先复查状态并等待新画面。持续失败时最多自动重连 5 次。主动结束、配对密钥校验失败或明确的访问拒绝会停止重连。安卓离线时可保持等待，随时点返回退出。
- 快捷菜单显示实际直连或中继路径和当前画质。默认启用「弱网时自动调整画质」，连续拥堵时降低档位，稳定后逐档恢复，手选档位为上限。可在设置中关闭。静止桌面和受保护的黑屏不会仅因帧率低而触发降档。
- 两端仍可独立运行。原有轻量通知同步和 Worker 配置不变。正式版和体验版只需启动其中一个待机服务。

### 画面保护

- **黑屏保护与画面参考**。检测到黑屏时，iPhone 暂停远程输入。休眠或视频解码中断后，需恢复交互并收到新的可见画面才能操作。开启「黑屏前画面参考」后，iPhone 仅在内存中短暂保留近期可见画面的缩略图。黑屏时，如有可用图片，可查看最接近黑屏前一秒的画面，最多保留 30 秒。参考图只读，不能在图上输入或付款。请先回到实时画面再继续操作。黑屏后才出现的内容不会出现在参考图里。

## iPhone 悬浮圆点

| 手势 | 操作 |
| --- | --- |
| 单击 | 回到安卓桌面，保持远控连接 |
| 双击 | 打开安卓多任务 |
| 从圆点直接上拉 | 打开远控快捷面板，无需快速甩动，圆点留在原位 |
| 按住圆点约 0.4 秒再拖动 | 圆点放大后可向任意方向移动，松手自动贴边 |

圆点会避开 iPhone 的输入栏和键盘。远控画面的左右边缘仍可使用安卓原有的滑动返回手势。

详细协议见 [`docs/protocol.md`](docs/protocol.md)。

## 开源许可与致谢

本项目基于 [MIT License](LICENSE) 开源。核心免同意抓屏与控制能力基于优秀的开源项目 [`Genymobile/scrcpy`](https://github.com/Genymobile/scrcpy)（v5.1）、[`libadb-android`](https://github.com/MuntashirAkon/libadb-android)、[`Shizuku`](https://github.com/RikkaApps/Shizuku)、[`stream-webrtc-android`](https://github.com/GetStream/webrtc-android) 与 [`stasel/WebRTC`](https://github.com/stasel/WebRTC)。
