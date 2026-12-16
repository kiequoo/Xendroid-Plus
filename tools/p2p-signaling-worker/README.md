# XenDroid P2P Signaling Worker

Zero-cost, serverless **SDP/ICE signaling-only** Cloudflare Worker using SQLite-backed Durable Objects (free tier compatible).

- **No gameplay packets** ever touch the Worker: once peers exchange `XDP2O:` / `XDP2A:` ICE invites, all game traffic flows directly peer-to-peer over UDP/IPv6/IPv4.
- **1 Durable Object per room code** (`^[A-Z2-9]{4,8}$`), auto-expiring after **5 minutes** of inactivity via Durable Object alarms.
- **Guardrails**: 4 KB max JSON payload, max 16 peers per room, per-IP rate limiting, bearer token per peer.

## 1-Command Deploy

Requires Node.js 18+ and a free Cloudflare account:

```bash
cd tools/p2p-signaling-worker
npx wrangler deploy
```

Wrangler prints your `https://xendroid-p2p-signaling.<your-subdomain>.workers.dev` URL. Paste it into XenDroid under **Multiplayer -> System Link P2P -> Signaling URL** (or `Network|systemlink_signaling_url`).

## Local Verification

```bash
node --test tools/p2p-signaling-worker/worker.test.mjs
```

## API Endpoints

- `POST /v1/rooms` `{ mac, titleId, natType, hasIpv6 }` -> `201 { room, peerId, virtualIp: "10.251.0.1", token, stunServers, ttlSec }`
- `POST /v1/rooms/:code/join` `{ mac, titleId, natType, hasIpv6 }` -> `200 { peerId, virtualIp: "10.251.0.2..254", token, peers }`
- `POST /v1/rooms/:code/signal` (`Authorization: Bearer <token>`, `{ to, kind: "offer"|"answer"|"candidate", sdp }`) -> `204`
- `GET /v1/rooms/:code/poll?since=<seq>` (`Authorization: Bearer <token>`) -> `200 { seq, peers, signals }`
- `DELETE /v1/rooms/:code/leave` (`Authorization: Bearer <token>`) -> `204`
