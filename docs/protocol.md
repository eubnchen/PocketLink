# PocketLink 通信协议规范 (Protocol v1)

本文档是 `signaling-worker`（TypeScript）、`android`（Kotlin）与 `ios`（Swift）三端严格对齐的权威协议规范。

---

## 1. 面对面扫码配对协议

Android 被控端首次启动时使用系统 CSPRNG 生成长期配对凭证（用户可随时点击「重置配对」吊销旧主控端）：

- `deviceId`：16 字节随机数，编码为 **32 位小写十六进制字符串**（如 `0123456789abcdef0123456789abcdef`）
- `pairSecret`：32 字节随机数，编码为 **无填充 Base64URL**（43 字符，`A-Z a-z 0-9 - _`）
- `accessPasscode`（可选）：用户在信令服部署时设置的个人口令

### 二维码 URI 格式

```text
pocketlink://pair?v=1&u=<urlEncodedBaseUrl>&d=<deviceIdHex>&k=<pairSecretB64Url>&n=<urlEncodedDeviceName>[&p=<urlEncodedPasscode>]
```

- `v`：协议版本号，当前固定 `1`
- `u`：Cloudflare Worker 基址，例如 `https://pocketlink.xxx.workers.dev`（无末尾 `/`；客户端将 `https://` 映射为 `wss://`，`http://` 映射为 `ws://`）
- `d`：32 位小写 hex `deviceId`
- `k`：32 字节 `pairSecret` 的无填充 Base64URL
- `n`：设备展示名（如 `Redmi K90`）
- `p`（可选）：`ACCESS_PASSCODE`，未启用时省略

---

## 2. 密钥派生（HKDF-SHA256, RFC 5869）

所有端（TypeScript / Kotlin / Swift）均使用单块 32 字节 HKDF-SHA256，确保跨语言逐字节一致：

```text
ikm  = base64url_decode(pairSecret)           // 32 bytes
salt = utf8(deviceId)                         // 32 ASCII bytes
PRK  = HMAC-SHA256(key = salt, msg = ikm)     // 32 bytes

derive32(info) = HMAC-SHA256(key = PRK, msg = utf8(info) || 0x01)
```

| 名称 | 派生方式 | 长度 | 用途 |
| :--- | :--- | :--- | :--- |
| `roomId` | `hex_lower(derive32("pl:v1:room-id")[0..16])` | 32 hex 字符 | Cloudflare Durable Object 路由名 |
| `workerToken` | `derive32("pl:v1:worker-auth")` | 32 字节 | Worker HTTP/WS 鉴权密钥（与 E2EE 密钥严格隔离） |
| `sigE2eeKey` | `derive32("pl:v1:sig-e2ee")` | 32 字节 | 信令层 SDP / ICE 报文 AES-256-GCM 端到端加密密钥 |
| `dcAuthKey` | `derive32("pl:v1:dc-auth")` | 32 字节 | WebRTC `control` DataChannel 建链二次挑战-响应密钥 |

### 跨端一致性测试向量（必须三端单元测试通过）

当：
- `deviceId = "00112233445566778899aabbccddeeff"`
- `pairSecret` 原始字节 = `0x00, 0x01, ..., 0x1f`（Base64URL: `AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8`）

三端（TypeScript / Kotlin / Swift）必须派生出完全一致的 RFC 5869 HKDF-SHA256 输出：
- `roomId` = `876abb16aaa46eb42b9f93f06fd15650`
- `workerToken` (hex) = `aca31e5f29ba2cea43363177675da7f8a54228cd29648ce84186201068843c48`（Base64URL: `rKMeXym6LOpDNjF3Z12n-KVCKM0pZIzoQYYgEGiEPEg`）
- `sigE2eeKey` (hex) = `d905192f04a5877e4fb4af727eebd7a79e83f701397fdc2733ef2f8725a6b507`
- `dcAuthKey` (hex) = `6a7b4cbf52a8f0e48cc99f3a973fd26e01f99f2ff1a3120b798dc04a21d3f587`

---

## 3. Cloudflare Workers 信令与 TURN 鉴权协议

### 3.1 HTTP 请求头（同时适用于 `GET /ws/:roomId` 与 `POST /api/ice/:roomId`）

| Header | 必填 | 说明 |
| :--- | :--- | :--- |
| `X-PL-Role` | 是 | `host`（Android）或 `client`（iPhone） |
| `X-PL-Ts` | 是 | 当前 Unix 秒时间戳（整数字符串），服务端允许 ±300 秒时钟偏移 |
| `X-PL-Nonce` | 是 | 至少 16 字符随机 hex/base64url，用于签名唯一化 |
| `X-PL-Sig` | 是 | `base64url(HMAC-SHA256(workerToken, utf8("<action>|<roomId>|<role>|<ts>|<nonce>")))`，其中 `action` 为 `"ws"` 或 `"ice"` |
| `X-PL-Bind` | 仅 Host | `base64url(workerToken)`。房间首次建立时（TOFU）由 Host 绑定并持久化到 DO SQLite；一旦绑定，后续任何不持有该 `workerToken` 的请求均返回 `401` |
| `X-PL-Pass` | 条件必填 | 若 Worker 配置了环境变量 `ACCESS_PASSCODE`，所有鉴权接口必须提供完全一致的口令（恒定时间比对） |

> 注：WebSocket 端点同样支持通过 URL Query（`role`, `ts`, `nonce`, `sig`, `bind`, `pass`）传参，方便调试工具测试，但正式客户端（Android OkHttp / iOS `URLRequest`）**统一使用 HTTP Header**，避免凭据进入访问日志。

### 3.2 端点清单

1. `GET /health` → `200 {"ok":true,"service":"pocketlink-signaling","version":1}`
2. `POST /api/ice/:roomId`（需鉴权）→ 返回 WebRTC ICE 配置：
   ```json
   {
     "turnEnabled": true,
     "ttl": 3600,
     "iceServers": [
       { "urls": ["stun:stun.cloudflare.com:3478"] },
       {
         "urls": [
           "turn:turn.cloudflare.com:3478?transport=udp",
           "turns:turn.cloudflare.com:443?transport=tcp"
         ],
         "username": "...",
         "credential": "..."
       }
     ]
   }
   ```
   当 Worker 未配置 `CF_TURN_KEY_ID` / `CF_TURN_API_TOKEN` 时自动回落为公共 STUN（`turnEnabled: false`）。
3. `GET /ws/:roomId`（WebSocket Upgrade，需鉴权）：
   - 利用 Durable Objects **WebSocket Hibernation API** 与 `setWebSocketAutoResponse("ping", "pong")`。
   - Android 待机时每 45 秒发送纯文本 `"ping"`，Cloudflare 边缘直接回复 `"pong"`，**不唤醒 DO、不消耗 GB-s 计费时长**。
   - 同一房间最多保持 1 个 `host` 与 1 个 `client` 连接；同角色重连时自动关闭旧连接（关闭码 `4001`，reason `"replaced"`）。

### 3.3 WebSocket 信令消息（UTF-8 JSON，最大 64 KiB）

- **在线状态（DO → 双方）**：
  ```json
  {"type":"peer_state","hostOnline":true,"clientOnline":false}
  ```
- **请求会话 / 唤醒被控端（Client → Host）**：
  ```json
  {"type":"session_request","sessionId":"<uuid>","video":{"maxSize":1080,"bitrate":4000000,"maxFps":60}}
  ```
- **被控端就绪（Host → Client）**：
  ```json
  {"type":"session_ready","sessionId":"<uuid>","deviceName":"Redmi K90"}
  ```
- **端到端加密信令包（双向）**：
  ```json
  {"type":"e2ee","sessionId":"<uuid>","iv":"<12B base64url>","ct":"<ciphertext+16B tag base64url>"}
  ```
  - 加密算法：`AES-256-GCM`，密钥 = `sigE2eeKey`，AAD = `utf8("<roomId>|<sessionId>")`
  - 明文 JSON：
    - `{"kind":"offer","sdp":"v=0..."}`
    - `{"kind":"answer","sdp":"v=0..."}`
    - `{"kind":"ice","candidate":"candidate:...","sdpMid":"0","sdpMLineIndex":0}`
    - `{"kind":"bye","reason":"user_closed"}`
- **错误通知（DO → 发送方）**：
  ```json
  {"type":"error","code":"HOST_OFFLINE"|"INVALID_MESSAGE"|"PAYLOAD_TOO_LARGE","message":"..."}
  ```

---

## 4. WebRTC 双 DataChannel 协议

所有媒体与控制在同一个 `RTCPeerConnection`（ICE + DTLS）内通过两个有序可靠 DataChannel 承载（由 Client 创建 Offer 时主动创建，Host 经 `onDataChannel` 接收）：

### 4.1 `video` DataChannel（Binary，`ordered = true`）

Android 将 `scrcpy-server v5.1` 的每个 H.264 访问单元（Annex-B）按单片最大 `16,000` 字节切片发送，每片附带 **20 字节大端定长头**：

| 偏移 | 字节数 | 类型 (Big-Endian) | 字段 | 说明 |
| :--- | :--- | :--- | :--- | :--- |
| `0` | 1 | `uint8` | `version` | `0x01` |
| `1` | 1 | `uint8` | `flags` | `0x01`=CONFIG(SPS/PPS), `0x02`=KEYFRAME(IDR), `0x04`=FIRST, `0x08`=LAST |
| `2` | 2 | `uint16` | `chunkIdx` | 分片序号 `0..chunkCount-1` |
| `4` | 2 | `uint16` | `chunkCount` | 总分片数 (`>= 1`) |
| `6` | 2 | `uint16` | `width` | 当前视频画面宽度（像素） |
| `8` | 2 | `uint16` | `height` | 当前视频画面高度（像素） |
| `10` | 2 | `uint16` | `reserved` | `0` |
| `12` | 4 | `uint32` | `frameId` | 单调递增帧号 |
| `16` | 4 | `uint32` | `ptsMs` | 相对编码时间戳（毫秒） |
| `20` | N | `bytes` | `payload` | H.264 Annex-B 切片负载 |

**防延迟堆积阀（Android Host 侧）**：
- `HIGH_WATER_BYTES = 393216`（384 KiB），`LOW_WATER_BYTES = 65536`（64 KiB）
- 发送非 `CONFIG` 帧前检查 `videoDC.bufferedAmount()`；超 `HIGH_WATER_BYTES` 时丢弃所有后续 P 帧并置 `droppingUntilKeyframe = true`；回落至 `LOW_WATER_BYTES` 以下时向 `scrcpy-server` 发送 `TYPE_RESET_VIDEO` 立即强制刷新 IDR。

### 4.2 `control` DataChannel（Hybrid Binary + JSON，`ordered = true`）

按首字节分流：

#### A. 二进制触控帧（首字节 `0x01`，固定 16 字节，Client → Host）
| 偏移 | 长度 | 类型 (BE) | 字段 | 说明 |
| :--- | :--- | :--- | :--- | :--- |
| `0` | 1 | `uint8` | `msgType` | `0x01` |
| `1` | 1 | `uint8` | `action` | `0=DOWN`, `1=UP`, `2=MOVE`, `3=CANCEL` |
| `2` | 4 | `int32` | `pointerId` | 多点触控指针 ID |
| `6` | 2 | `uint16` | `xNorm` | 归一化 X (`0..65535` → `0..width-1`) |
| `8` | 2 | `uint16` | `yNorm` | 归一化 Y (`0..65535` → `0..height-1`) |
| `10` | 2 | `uint16` | `pressure` | 归一化压力 (`0..65535`，DOWN/MOVE 默认 `65535`，UP 为 `0`) |
| `12` | 4 | `uint32` | `reserved` | `0` |

#### B. 二进制滚动帧（首字节 `0x02`，固定 14 字节，Client → Host）
| 偏移 | 长度 | 类型 (BE) | 字段 | 说明 |
| :--- | :--- | :--- | :--- | :--- |
| `0` | 1 | `uint8` | `msgType` | `0x02` |
| `1` | 1 | `uint8` | `reserved` | `0` |
| `2` | 2 | `uint16` | `xNorm` | 归一化 X |
| `4` | 2 | `uint16` | `yNorm` | 归一化 Y |
| `6` | 4 | `float32` | `hScroll` | 水平滚动量 (`-1.0..1.0`) |
| `10` | 4 | `float32` | `vScroll` | 垂直滚动量 (`-1.0..1.0`) |

#### C. JSON 控制消息（首字节 `0x7B` 即 `'{'`，UTF-8）

1. **DataChannel 二次鉴权（建链后首要消息，鉴权通过前 Host 拒绝一切输入注入）**：
   - Host → Client: `{"t":"auth_challenge","nonce":"<32 hex>"}`
   - Client → Host: `{"t":"auth_response","nonce":"<client 32 hex>","mac":"<base64url(HMAC-SHA256(dcAuthKey, hostNonce + '|' + clientNonce))>"}`
   - Host → Client: `{"t":"auth_ok","mac":"<base64url(HMAC-SHA256(dcAuthKey, clientNonce + '|' + hostNonce))>","deviceName":"Redmi K90","width":1080,"height":2400,"lockState":"open","screenOn":true"}`
2. **系统按键**：`{"t":"key","keycode":4,"action":"tap"|"down"|"up","meta":0}`
3. **中英文打字**：`{"t":"text","value":"你好世界"}`（含非 ASCII 时 Host 自动走 `scrcpy` `SET_CLIPBOARD(paste=true)`）
4. **亮息屏控制**：`{"t":"wake"}`、`{"t":"display_power","on":false}`
5. **视频控制**：`{"t":"video_config","maxSize":1080,"bitrate":4000000,"maxFps":60}`、`{"t":"reset_video"}`
6. **剪贴板互通**：`{"t":"clip_set","text":"...","paste":false}`（Client→Host）、`{"t":"clip_sync","text":"..."}`（Host→Client）
7. **轻量通知（可选）**：
   - `{"t":"notif_history","items":[{"id":"...","pkg":"...","app":"...","title":"...","text":"...","ts":1700000000000}]}`
   - `{"t":"notif_event","item":{...}}`
8. **心跳与状态遥测**：
   - Client → Host: `{"t":"ping","ts":1700000000000}`
   - Host → Client: `{"t":"pong","ts":1700000000000,"fps":60,"kbps":3600,"dropped":0,"battery":85,"charging":true,"screenOn":true,"lockState":"open"}`

9. **设备摘要（v1.3.0，可选）**
   - 二次鉴权完成后，iPhone 发送 `{"t":"dashboard_request","knownClock":0}`，其后随心跳请求更新。已有截图时，`knownClock` 传该图的毫秒时间戳。旧版本可忽略此消息。
   - 安卓通过原有控制通道回复 `dashboard`。`durationSec` 顺序为今日、本周、本月、累计，`weekSec` 从周一到周日，单位均为秒。`timeZone` 使用安卓设备的时区标识，`battery` 为百分比或 -1。仅当通知同步已启用且监听服务可用时，`notificationAccess` 为真，`notifications` 提供按条数降序的最多 20 组名称和数量，不含正文。
   - `captureEnabled` 表示锁屏时钟选项。无图时 `capturedAtMs` 为 0。若新图与缓存不同，`clock` 附带不超过 24 KiB 的 JPEG 的 Base64 编码。截图只在设备本地识别与裁剪，不写入信令。iPhone 将摘要保存在受文件保护的本地缓存中，移除设备或替换密钥时清除。

10. **安卓锁屏状态与收起请求（v1.3.1，可选）**
    - 安卓在 `auth_ok` 和 `pong` 中发送 `lockState`。`auth_required` 表示安卓仍需要本机认证，`showing` 表示锁屏仍在显示但当前无需认证，`open` 表示锁屏已收起，`unknown` 表示状态未知。旧版安卓缺少此字段时沿用原有实时控制，不提供收起锁屏功能。明确返回 `unknown` 时暂停输入。`screenOn` 只反映交互状态，不能证明设备已解锁。
    - 仅在 `showing` 状态下，iPhone 经本机生物验证后，可通过已鉴权的控制通道发送 `{"t":"dismiss_keyguard","request":"<小写 UUID>"}`。安卓重新检查当前状态，仅在仍为 `showing` 时申请系统收起锁屏。请求不携带生物数据或锁屏凭据。
    - 安卓响应示例为 `{"t":"dismiss_result","request":"<同一请求的 UUID>","result":"open","lockState":"open"}`。`result` 可为 `open`（已收起）、`local`（需本机认证）、`not_visible`（无法展示或系统拒绝）、`cancelled`（已取消）、`check`（需复查状态）或 `unknown`（未知）。不能将未收到响应视为成功。
    - 黑屏前画面参考由 iPhone 在本地处理，无额外协议消息。历史画面仅供查看，不能发送触控或输入。

11. **连接时唤醒锁屏（v1.3.2，可选）**
    - `auth_ok` 新增与 `pong` 同义的布尔字段 `screenOn`。缺失时不自动操作。
    - 仅在本次连接通过 iPhone 本机生物验证且双方完成鉴权后，若手机已锁且熄屏，可发送一次 `{"t":"wake_keyguard","request":"<小写 UUID>"}`。安卓复查锁屏与亮屏状态，再决定是否仅唤醒屏幕。
    - 安卓回复 `{"t":"wake_result","request":"<原 UUID>","lockState":"auth_required","screenOn":true}`。仅消费匹配的响应。初次握手或唤醒结果显示已亮屏且处于 `showing` 时，才可在本次验证后 15 秒内自动请求一次 `dismiss_keyguard`。已识别黑屏时不自动请求收起锁屏。安卓在执行时再次检查，只有确认 `open` 并恢复新画面后才允许普通输入。
    - iPhone 离开前台、会话断开、请求超时或状态未知时放弃。之后的心跳不能触发自动唤醒。整个流程不包含凭据、文本或点击坐标。

---

**iOS v1.3.3 的按需验证**沿用上述协议。启用「仅安卓要求解锁时」后，只有已鉴权通道报告 `auth_required` 时才在远控界面自动发起本机验证。每次连续锁屏仅触发一次。通过后以匹配的 `ping` / `pong` 再确认亮屏及锁屏状态。只有对端明确报告 `showing` 时才能申请收起锁屏。`open`、`unknown` 或断开连接均使旧验证失效。单纯黑屏不能启动验证。

**v1.3.5 的锁屏和黑屏保护**

- 同一条已鉴权连接中，按需生物验证最多自动弹出一次。用户取消后可以主动重试同一次本机验证。自动唤醒和收起锁屏各限一次，在发送前计数。超时、回执丢失和再次锁屏都不会恢复次数。安卓独立限制这两类请求，连接中断后不再执行排队的请求。
- 安卓同时报告需要认证和锁屏存在时才返回 `auth_required`。需要认证却未检测到锁屏时返回 `unknown`。这两种状态都暂停普通输入。锁屏状态不能识别具体的密码输入窗口。协议不包含系统 PIN，iPhone 的本机生物验证仅授权唤醒或申请收起已受系统信任的锁屏。
- `dismiss_result` 也携带 `screenOn`。安卓在接收请求和主线程执行前复查状态，只有设备仍可交互、仍为 `showing` 且请求到达不足 3 秒时才申请收起。收到结果后仍以安卓最新状态和新画面决定能否恢复控制。
- `screenOn` 表示系统可交互，不代表实体面板亮起。已上报的电源或锁屏字段缺失时，iPhone 暂停普通输入。休眠后即使状态一直为 `open`，恢复交互也要等新画面。安卓处理输入前同步复查系统是否可交互、是否已解锁。
- iPhone 检测到黑帧或解码中断时暂停输入并取消进行中的触控。关闭历史画面参考仍会检查黑帧。黑屏后须收到相隔至少 120 毫秒且不超过 1.5 秒的可见帧，单个亮帧不能恢复操作。黑帧检测只用于防误触，无法识别具体应用或认证页面。

**v1.3.6 连接、锁屏复查和恢复**

- 先完成通道鉴权。安卓在亮屏、熄屏和用户解锁时通过控制通道补发 `lock_status`，含 `lockState` 和 `screenOn`。常规 `pong` 也提供这两个字段。屏幕可交互时，自动验证还须等到本次锁屏的可见画面。主动连接和普通黑帧不会直接调起生物验证。
- 验证前用 `ping` 和 `pong` 复查一次。`ts` 为一次性负整数。3 秒内须匹配请求、电源状态和同一锁屏类型（`auth_required` 或 `showing`）。验证后用独立的正整数再次检查。普通心跳不参与认证。过期和重复的核验回复不会更新状态。
- 断线、进入后台、解锁或未知状态会取消待处理的动作。只有安卓已信任且显示可见锁屏时才申请系统收起。安卓要求本机认证时保留系统验证。同一次用户连接的自动验证、自动唤醒和申请收起锁屏次数上限均为一次，重建传输不刷新额度。
- 两端对提前到达的 ICE 候选暂存至远端描述设置成功，单次连接最多 128 条。安卓待机每 45 秒检查信令，发出心跳后 15 秒无回复则重连。iPhone 每 3 秒检查控制通道，12 秒无常规回复或协商超时会尝试恢复。
- ICE 短暂中断时立即暂停输入，最长等待 5 秒。原通道恢复须收到新探测请求的匹配回复和新画面。重建连接采用 1、2、4、8、15 秒退避。连续稳定 20 秒后重置重试次数。主动退出、配对鉴权失败和明确的 HTTP 401、403、404 不自动重试。
- 仅在已鉴权的会话中发送 `video_ended` 或 `host_error`。`activation_required` 表示需在安卓端处理授权，`video_start_failed` 表示可尝试降低启动画质。启用自适应时，每 3 秒采样，连续 3 次高延迟或大量丢帧后降一档，连续 15 次低延迟无新增丢帧且冷却结束后升一档，手选画质为上限。

**v1.3.7 首帧与投屏恢复**

- 新版 iPhone 在 `auth_response` 中声明 `videoReady` 为真，新版安卓在 `auth_ok` 中确认。双方都支持时，iPhone 在校验完成且视频接收队列准备好后发送 `video_ready`。安卓还需确认视频通道已打开。重复消息不会重复启动投屏。任一方较旧时仍采用旧的启动顺序。
- 控制通道通过 `video_stage` 发送 `stage`。取值为 `preparing`、`wireless`、`shizuku`、`encoder` 或 `sending`。最后一项只代表安卓已将完整关键帧交给视频通道。只有 iPhone 收到并解码可见画面，且锁屏和电源状态允许时，才恢复输入。
- 正常心跳下，投屏启动与通道掉线分别处理。安卓为启动后端设置 22 秒超时，交互状态下等待首个关键帧 8 秒。iPhone 给启动过程 32 秒，进入传输阶段后单独计算画面等待时间。缺帧时先请求关键帧，仍无画面或收到投屏失败消息时可通过 `video_config` 的 `restart` 标记原地重启一次。自动画质允许时会降低档位。再次失败后保留手动重试入口。单纯缺帧不会触发生物验证或放开远程输入。
- 安卓只发送约定的阶段和错误类型。无线调试读取组件摘要时以换行确定回复结束。组件缺失或摘要不符时完成写入并再校验，失败时不启动。

## 5. `scrcpy-server v5.1` 本地桥接协议对齐（已核对官方 `v5.1` 源码）

- **服务端文件**：`https://github.com/Genymobile/scrcpy/releases/download/v5.1/scrcpy-server-v5.1`
- **SHA-256**：`7adb82c9634e015df3b34d7eef44a2a0fde4cd2a5d302a886e438e47f15c1739`
- **视频 Socket 协议（v5.1 相对 v3.x 变化）**：
  1. 初始握手：`1B dummy(0x00)` → `64B deviceName` → **`4B codecId (0x68323634)`**（不再包含宽高）
  2. 随后每包均以 `12B` 大端头起始：
     - `bit 63 == 1`（`PACKET_FLAG_SESSION`）：**无负载字节**，`word1 = width (int32)`、`word2 = height (int32)`，用于首次出流与横竖屏旋转时更新分辨率
     - `bit 63 == 0`：普通帧，`bit 62 = PACKET_FLAG_CONFIG (SPS/PPS)`、`bit 61 = PACKET_FLAG_KEY_FRAME (IDR)`、`bits 0..60 = ptsUs`，`word2 = payloadSize`，后接 `payloadSize` 字节 H.264 Annex-B 数据
- **控制 Socket 协议（v5.1 `ControlMessageReader.java`）**：
  - `TYPE_INJECT_KEYCODE (0)` (14B) / `TYPE_INJECT_TEXT (1)` / `TYPE_INJECT_TOUCH_EVENT (2)` (32B) / `TYPE_INJECT_SCROLL_EVENT (3)` (21B) / `TYPE_BACK_OR_SCREEN_ON (4)` (2B) / `TYPE_SET_CLIPBOARD (9)` / `TYPE_SET_DISPLAY_POWER (10)` (2B) / `TYPE_ROTATE_DEVICE (11)` (1B) / `TYPE_RESET_VIDEO (17)` (1B)。

