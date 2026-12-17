# PocketLink Signaling Worker

零成本 Cloudflare Workers + SQLite Durable Objects（WebSocket Hibernation）信令服 + Cloudflare Calls 免费 TURN 凭证签发服务。

## 为什么可以在 Cloudflare Workers Free 计划上 0 元运行？

1. `wrangler.toml` 使用 `new_sqlite_classes = ["SignalingRoom"]`（SQLite-backed Durable Objects 原生支持免费版）。
2. WebSocket 采用 **Hibernation API** 与 `setWebSocketAutoResponse("ping", "pong")`，Android 待机保持长连时不会唤醒 DO，**0 GB-s 计费时长**。
3. Cloudflare Realtime TURN 提供 **1 TB / 月免费中继额度**，且优先走 P2P 局域网/直连，极少消耗中继流量。

## 本地开发与自检

```bash
npm install
npm run typecheck
npm test
npm run dry-run
```

## 一键部署到 Cloudflare

```bash
npx wrangler login

# 1. 推荐：设置个人访问口令（防公网扫描与盗刷 TURN 额度）
npx wrangler secret put ACCESS_PASSCODE

# 2. 推荐：配置 Cloudflare Calls / Realtime TURN（在 Cloudflare 控制台 -> Realtime -> TURN Server 创建 Key）
npx wrangler secret put CF_TURN_KEY_ID
npx wrangler secret put CF_TURN_API_TOKEN

# 3. 发布
npm run deploy
```

发布成功后访问 `https://<你的worker域名>/health`，看到 `"ok": true` 即部署完成。将该 HTTPS 地址填入 Android 端「信令地址」即可生成配对二维码。
