# Xendroid+ System Link UDP Relay (`XDR1`)

Lightweight, zero-dependency Node.js UDP room-code relay for Xendroid+ System Link multiplayer.
Allows consoles on different networks (behind NAT) to discover each other and exchange System Link UDP datagrams using a short room code—without VPN apps or port forwarding.

## Quick Start

### Node.js (Node 18+)

```bash
PORT=30740 node tools/systemlink-relay/server.mjs
```

### Docker

```bash
docker build -t xendroid-systemlink-relay tools/systemlink-relay
docker run -d --name systemlink-relay -p 30740:30740/udp --restart unless-stopped xendroid-systemlink-relay
```

### Environment Variables

| Variable | Default   | Description                  |
|----------|-----------|------------------------------|
| `HOST`   | `0.0.0.0` | Interface address to bind    |
| `PORT`   | `30740`   | UDP port to listen on        |

## Protocol (`XDR1`)

All packets start with 4-byte ASCII magic `"XDR1"` (`58 44 52 31`) and 1-byte message type:

| Type   | Name       | Format                                                                 |
|--------|------------|------------------------------------------------------------------------|
| `0x01` | `JOIN`     | `[4B "XDR1"][1B 0x01][8B room \0-padded][6B mac][opt 2B bind_port_be]` |
| `0x02` | `JOIN_ACK` | `[4B "XDR1"][1B 0x02][8B room \0-padded][4B ipv4_be][1B peer_count]`   |
| `0x03` | `DATA`     | `[4B "XDR1"][1B 0x03][8B room \0-padded][4B ip_be][2B src_p][2B dst_p][payload]` |
| `0x04` | `PING`     | `[4B "XDR1"][1B 0x04][8B token]`                                       |
| `0x05` | `PONG`     | `[4B "XDR1"][1B 0x05][8B token]`                                       |
| `0x06` | `LEAVE`    | `[4B "XDR1"][1B 0x06][8B room \0-padded][6B mac]`                       |

- Rooms are 1–8 ASCII alphanumeric characters (`[A-Z0-9]{1,8}`).
- Each `(room, mac)` receives a stable virtual IPv4 address in `10.250.0.2`–`10.250.0.254`.
- Members expire after 30 seconds of inactivity unless refreshed by `JOIN` or `DATA`.

## Running Tests

```bash
node --test tools/systemlink-relay/server.test.mjs
```
