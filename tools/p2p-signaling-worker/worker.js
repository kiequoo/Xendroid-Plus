/**
 * XenDroid P2P System Link Signaling Worker (Cloudflare Workers + SQLite Durable Objects)
 *
 * Exchanges ICE/SDP signaling tokens (XDP2O:/XDP2A:/ICE candidates) ONLY.
 * Zero gameplay packets or UDP relays ever pass through this Worker.
 */

export const MAX_BODY_BYTES = 4096;
export const MAX_PEERS_PER_ROOM = 16;
export const ROOM_TTL_SEC = 300; // 5 minutes
export const ROOM_TTL_MS = ROOM_TTL_SEC * 1000;
export const ROOM_CODE_REGEX = /^[A-Z2-9]{4,8}$/;
export const ROOM_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
export const DEFAULT_STUN_SERVERS = [
  "stun:stun.l.google.com:19302",
  "stun:stun.cloudflare.com:3478",
];
export const RATE_LIMIT_WINDOW_MS = 60_000;
export const RATE_LIMIT_MAX_REQUESTS = 60;

const ALLOWED_SIGNAL_KINDS = new Set(["offer", "answer", "candidate"]);

const ipBuckets = new Map();

export function resetRateLimiter() {
  ipBuckets.clear();
}

export function checkIpRateLimit(ip, now = Date.now(), limit = RATE_LIMIT_MAX_REQUESTS, windowMs = RATE_LIMIT_WINDOW_MS) {
  const key = ip || "unknown";
  let bucket = ipBuckets.get(key);
  if (!bucket || now - bucket.windowStart >= windowMs) {
    bucket = { windowStart: now, count: 0 };
    ipBuckets.set(key, bucket);
  }
  bucket.count += 1;
  if (ipBuckets.size > 4096) {
    for (const [k, b] of ipBuckets) {
      if (now - b.windowStart >= windowMs) ipBuckets.delete(k);
    }
  }
  return bucket.count <= limit;
}

export function generateRoomCode(length = 6) {
  const bytes = new Uint8Array(length);
  crypto.getRandomValues(bytes);
  let out = "";
  for (let i = 0; i < length; i++) {
    out += ROOM_ALPHABET[bytes[i] % ROOM_ALPHABET.length];
  }
  return out;
}

export function generateToken(byteLen = 24) {
  const bytes = new Uint8Array(byteLen);
  crypto.getRandomValues(bytes);
  let out = "";
  for (let i = 0; i < bytes.length; i++) {
    out += bytes[i].toString(16).padStart(2, "0");
  }
  return out;
}

export function generatePeerId() {
  const bytes = new Uint8Array(8);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

function jsonResponse(status, payload, extraHeaders = {}) {
  return new Response(payload === null ? null : JSON.stringify(payload), {
    status,
    headers: {
      ...(payload !== null ? { "content-type": "application/json; charset=utf-8" } : {}),
      "cache-control": "no-store",
      ...extraHeaders,
    },
  });
}

function errorResponse(status, code, message) {
  return jsonResponse(status, { error: code, message });
}

async function readJsonBodyBounded(request, maxBytes = MAX_BODY_BYTES) {
  const contentLength = request.headers.get("content-length");
  if (contentLength !== null) {
    const parsedLen = Number(contentLength);
    if (Number.isFinite(parsedLen) && parsedLen > maxBytes) {
      return { ok: false, status: 413, error: "payload_too_large", message: "Body exceeds 4 KB limit" };
    }
  }
  const buf = await request.arrayBuffer();
  if (buf.byteLength > maxBytes) {
    return { ok: false, status: 413, error: "payload_too_large", message: "Body exceeds 4 KB limit" };
  }
  if (buf.byteLength === 0) {
    return { ok: true, data: {} };
  }
  try {
    const text = new TextDecoder("utf-8", { fatal: true }).decode(buf);
    const data = JSON.parse(text);
    if (!data || typeof data !== "object" || Array.isArray(data)) {
      return { ok: false, status: 400, error: "invalid_json", message: "Expected JSON object" };
    }
    return { ok: true, data };
  } catch {
    return { ok: false, status: 400, error: "invalid_json", message: "Malformed JSON body" };
  }
}

function bearerToken(request) {
  const auth = request.headers.get("authorization") || "";
  const m = /^Bearer\s+([A-Za-z0-9._-]+)$/i.exec(auth.trim());
  return m ? m[1] : null;
}

function sanitizePeerMeta(body) {
  const mac = typeof body.mac === "string" ? body.mac.trim().slice(0, 32) : "";
  const titleId = typeof body.titleId === "string" ? body.titleId.trim().toUpperCase().slice(0, 16) : "";
  const natType = typeof body.natType === "string" ? body.natType.trim().slice(0, 24) : "unknown";
  const hasIpv6 = Boolean(body.hasIpv6);
  return { mac, titleId, natType, hasIpv6 };
}

export class RoomDurableObject {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
    this.sql = ctx.storage.sql;
    this.initialized = false;
  }

  ensureSchema() {
    if (this.initialized) return;
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS room_meta (
        id INTEGER PRIMARY KEY CHECK (id = 1),
        room_code TEXT NOT NULL,
        next_octet INTEGER NOT NULL,
        seq INTEGER NOT NULL,
        expires_at INTEGER NOT NULL
      );
      CREATE TABLE IF NOT EXISTS peers (
        peer_id TEXT PRIMARY KEY,
        virtual_ip TEXT NOT NULL UNIQUE,
        token TEXT NOT NULL UNIQUE,
        mac TEXT NOT NULL,
        title_id TEXT NOT NULL,
        nat_type TEXT NOT NULL,
        has_ipv6 INTEGER NOT NULL,
        joined_at INTEGER NOT NULL,
        last_seen INTEGER NOT NULL
      );
      CREATE TABLE IF NOT EXISTS signals (
        seq INTEGER PRIMARY KEY AUTOINCREMENT,
        from_peer TEXT NOT NULL,
        to_peer TEXT NOT NULL,
        kind TEXT NOT NULL,
        sdp TEXT NOT NULL,
        created_at INTEGER NOT NULL
      );
    `);
    this.initialized = true;
  }

  async touchTtl(now = Date.now()) {
    const expiresAt = now + ROOM_TTL_MS;
    this.sql.exec("UPDATE room_meta SET expires_at = ? WHERE id = 1", expiresAt);
    await this.ctx.storage.setAlarm(expiresAt);
    return expiresAt;
  }

  pruneExpired(now = Date.now()) {
    const rows = [...this.sql.exec("SELECT expires_at FROM room_meta WHERE id = 1")];
    if (rows.length > 0 && Number(rows[0].expires_at) <= now) {
      this.wipeRoom();
      return true;
    }
    return false;
  }

  wipeRoom() {
    this.sql.exec("DELETE FROM signals;");
    this.sql.exec("DELETE FROM peers;");
    this.sql.exec("DELETE FROM room_meta;");
  }

  async alarm() {
    this.ensureSchema();
    this.wipeRoom();
  }

  listPeers(excludePeerId = null) {
    const rows = [...this.sql.exec(
      "SELECT peer_id, virtual_ip, mac, title_id, nat_type, has_ipv6 FROM peers ORDER BY joined_at ASC"
    )];
    return rows
      .filter((r) => !excludePeerId || r.peer_id !== excludePeerId)
      .map((r) => ({
        peerId: r.peer_id,
        virtualIp: r.virtual_ip,
        mac: r.mac,
        titleId: r.title_id,
        natType: r.nat_type,
        hasIpv6: Boolean(r.has_ipv6),
      }));
  }

  authenticatePeer(request) {
    const token = bearerToken(request);
    if (!token) return null;
    const rows = [...this.sql.exec(
      "SELECT peer_id, virtual_ip, mac, title_id, nat_type, has_ipv6 FROM peers WHERE token = ? LIMIT 1",
      token
    )];
    return rows.length > 0 ? rows[0] : null;
  }

  async fetch(request) {
    this.ensureSchema();
    const url = new URL(request.url);
    const now = Date.now();
    this.pruneExpired(now);

    if (request.method === "POST" && url.pathname === "/init") {
      const parsed = await readJsonBodyBounded(request);
      if (!parsed.ok) return errorResponse(parsed.status, parsed.error, parsed.message);

      const existing = [...this.sql.exec("SELECT room_code FROM room_meta WHERE id = 1")];
      if (existing.length > 0) {
        return errorResponse(409, "room_exists", "Room code already active");
      }

      const roomCode = String(parsed.data.room || "").toUpperCase();
      if (!ROOM_CODE_REGEX.test(roomCode)) {
        return errorResponse(400, "invalid_room", "Invalid room code");
      }

      const meta = sanitizePeerMeta(parsed.data);
      const peerId = generatePeerId();
      const token = generateToken();
      const virtualIp = "10.251.0.1";
      const expiresAt = now + ROOM_TTL_MS;

      this.sql.exec(
        "INSERT INTO room_meta (id, room_code, next_octet, seq, expires_at) VALUES (1, ?, 2, 0, ?)",
        roomCode,
        expiresAt
      );
      this.sql.exec(
        `INSERT INTO peers (peer_id, virtual_ip, token, mac, title_id, nat_type, has_ipv6, joined_at, last_seen)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        peerId,
        virtualIp,
        token,
        meta.mac,
        meta.titleId,
        meta.natType,
        meta.hasIpv6 ? 1 : 0,
        now,
        now
      );
      await this.ctx.storage.setAlarm(expiresAt);

      return jsonResponse(201, {
        room: roomCode,
        peerId,
        virtualIp,
        token,
        stunServers: DEFAULT_STUN_SERVERS,
        ttlSec: ROOM_TTL_SEC,
      });
    }

    if (request.method === "POST" && url.pathname === "/join") {
      const parsed = await readJsonBodyBounded(request);
      if (!parsed.ok) return errorResponse(parsed.status, parsed.error, parsed.message);

      const roomRows = [...this.sql.exec("SELECT room_code, next_octet FROM room_meta WHERE id = 1")];
      if (roomRows.length === 0) {
        return errorResponse(404, "room_not_found", "Room does not exist or expired");
      }

      const peerRows = [...this.sql.exec("SELECT COUNT(*) AS cnt FROM peers")];
      const count = Number(peerRows[0]?.cnt || 0);
      if (count >= MAX_PEERS_PER_ROOM) {
        return errorResponse(409, "room_full", "Room reached maximum 16 peers");
      }

      const existingVips = new Set(
        [...this.sql.exec("SELECT virtual_ip FROM peers")].map((r) => r.virtual_ip)
      );
      let octet = Math.max(2, Number(roomRows[0].next_octet || 2));
      let virtualIp = null;
      for (let attempt = 0; attempt < 253; attempt++) {
        const candidateOctet = 2 + ((octet - 2 + attempt) % 253);
        const candidate = `10.251.0.${candidateOctet}`;
        if (!existingVips.has(candidate)) {
          virtualIp = candidate;
          octet = 2 + ((candidateOctet - 1) % 253);
          break;
        }
      }
      if (!virtualIp) {
        return errorResponse(409, "room_full", "No virtual IPs remaining");
      }

      const meta = sanitizePeerMeta(parsed.data);
      const peerId = generatePeerId();
      const token = generateToken();

      this.sql.exec("UPDATE room_meta SET next_octet = ? WHERE id = 1", octet);
      this.sql.exec(
        `INSERT INTO peers (peer_id, virtual_ip, token, mac, title_id, nat_type, has_ipv6, joined_at, last_seen)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        peerId,
        virtualIp,
        token,
        meta.mac,
        meta.titleId,
        meta.natType,
        meta.hasIpv6 ? 1 : 0,
        now,
        now
      );
      await this.touchTtl(now);

      return jsonResponse(200, {
        peerId,
        virtualIp,
        token,
        peers: this.listPeers(peerId),
      });
    }

    if (request.method === "POST" && url.pathname === "/signal") {
      const parsed = await readJsonBodyBounded(request);
      if (!parsed.ok) return errorResponse(parsed.status, parsed.error, parsed.message);

      const roomRows = [...this.sql.exec("SELECT room_code FROM room_meta WHERE id = 1")];
      if (roomRows.length === 0) {
        return errorResponse(404, "room_not_found", "Room does not exist or expired");
      }
      const caller = this.authenticatePeer(request);
      if (!caller) {
        return errorResponse(401, "unauthorized", "Missing or invalid bearer token");
      }

      const to = typeof parsed.data.to === "string" ? parsed.data.to.trim() : "";
      const kind = typeof parsed.data.kind === "string" ? parsed.data.kind.trim().toLowerCase() : "";
      const sdp = typeof parsed.data.sdp === "string" ? parsed.data.sdp.trim() : "";

      if (!to || !ALLOWED_SIGNAL_KINDS.has(kind) || !sdp) {
        return errorResponse(400, "invalid_signal", "Expected non-empty to, kind (offer|answer|candidate), and sdp");
      }
      if (to !== "*") {
        const target = [...this.sql.exec(
          "SELECT peer_id FROM peers WHERE peer_id = ? OR virtual_ip = ? LIMIT 1",
          to,
          to
        )];
        if (target.length === 0) {
          return errorResponse(404, "peer_not_found", "Target peer is not in this room");
        }
      }

      this.sql.exec("UPDATE peers SET last_seen = ? WHERE peer_id = ?", now, caller.peer_id);
      this.sql.exec(
        "INSERT INTO signals (from_peer, to_peer, kind, sdp, created_at) VALUES (?, ?, ?, ?, ?)",
        caller.peer_id,
        to,
        kind,
        sdp,
        now
      );
      const maxSeqRow = [...this.sql.exec("SELECT COALESCE(MAX(seq), 0) AS m FROM signals")];
      this.sql.exec("UPDATE room_meta SET seq = ? WHERE id = 1", Number(maxSeqRow[0]?.m || 0));
      await this.touchTtl(now);

      return jsonResponse(204, null);
    }

    if (request.method === "GET" && url.pathname === "/poll") {
      const roomRows = [...this.sql.exec("SELECT seq FROM room_meta WHERE id = 1")];
      if (roomRows.length === 0) {
        return errorResponse(404, "room_not_found", "Room does not exist or expired");
      }
      const caller = this.authenticatePeer(request);
      if (!caller) {
        return errorResponse(401, "unauthorized", "Missing or invalid bearer token");
      }

      const sinceRaw = url.searchParams.get("since");
      const since = sinceRaw !== null ? Math.max(0, Number.parseInt(sinceRaw, 10) || 0) : 0;

      this.sql.exec("UPDATE peers SET last_seen = ? WHERE peer_id = ?", now, caller.peer_id);
      await this.touchTtl(now);

      const signalRows = [...this.sql.exec(
        `SELECT seq, from_peer, to_peer, kind, sdp, created_at
         FROM signals
         WHERE seq > ? AND (to_peer = ? OR to_peer = ? OR to_peer = '*') AND from_peer != ?
         ORDER BY seq ASC
         LIMIT 64`,
        since,
        caller.peer_id,
        caller.virtual_ip,
        caller.peer_id
      )];

      const currentSeq = Number(roomRows[0]?.seq || 0);
      const maxSeenSeq = signalRows.reduce((acc, r) => Math.max(acc, Number(r.seq)), currentSeq);

      return jsonResponse(200, {
        seq: maxSeenSeq,
        peers: this.listPeers(caller.peer_id),
        signals: signalRows.map((r) => ({
          seq: Number(r.seq),
          from: r.from_peer,
          to: r.to_peer,
          kind: r.kind,
          sdp: r.sdp,
        })),
      });
    }

    if (request.method === "DELETE" && url.pathname === "/leave") {
      const roomRows = [...this.sql.exec("SELECT room_code FROM room_meta WHERE id = 1")];
      if (roomRows.length === 0) {
        return errorResponse(404, "room_not_found", "Room does not exist or expired");
      }
      const caller = this.authenticatePeer(request);
      if (!caller) {
        return errorResponse(401, "unauthorized", "Missing or invalid bearer token");
      }

      this.sql.exec("DELETE FROM peers WHERE peer_id = ?", caller.peer_id);
      this.sql.exec("DELETE FROM signals WHERE from_peer = ? OR to_peer = ?", caller.peer_id, caller.peer_id);
      const remaining = [...this.sql.exec("SELECT COUNT(*) AS cnt FROM peers")];
      if (Number(remaining[0]?.cnt || 0) === 0) {
        this.wipeRoom();
      } else {
        await this.touchTtl(now);
      }
      return jsonResponse(204, null);
    }

    return errorResponse(404, "not_found", "Unknown Durable Object action");
  }
}

export default {
  async fetch(request, env) {
    const clientIp =
      request.headers.get("cf-connecting-ip") ||
      request.headers.get("x-forwarded-for")?.split(",")[0]?.trim() ||
      "unknown";
    if (!checkIpRateLimit(clientIp)) {
      return errorResponse(429, "rate_limited", "Too many signaling requests; retry shortly");
    }

    const url = new URL(request.url);
    const path = url.pathname;

    if (request.method === "GET" && path === "/v1/health") {
      return jsonResponse(200, { ok: true, service: "xendroid-p2p-signaling" });
    }

    if (request.method === "POST" && path === "/v1/rooms") {
      const parsed = await readJsonBodyBounded(request);
      if (!parsed.ok) return errorResponse(parsed.status, parsed.error, parsed.message);

      // Try up to 4 random codes in case of rare collision.
      for (let attempt = 0; attempt < 4; attempt++) {
        const roomCode = generateRoomCode(6);
        const id = env.ROOMS.idFromName(roomCode);
        const stub = env.ROOMS.get(id);
        const initReq = new Request("https://room.internal/init", {
          method: "POST",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({ ...parsed.data, room: roomCode }),
        });
        const resp = await stub.fetch(initReq);
        if (resp.status !== 409) {
          return resp;
        }
      }
      return errorResponse(503, "room_allocation_failed", "Could not allocate unique room code");
    }

    const roomMatch = /^\/v1\/rooms\/([^/]+)\/(join|signal|poll|leave)$/.exec(path);
    if (!roomMatch) {
      return errorResponse(404, "not_found", "Endpoint not found");
    }

    let rawCode;
    try {
      rawCode = decodeURIComponent(roomMatch[1]).toUpperCase();
    } catch {
      return errorResponse(400, "invalid_room_code", "Malformed room code encoding");
    }
    const action = roomMatch[2];
    if (!ROOM_CODE_REGEX.test(rawCode)) {
      return errorResponse(400, "invalid_room_code", "Room code must match ^[A-Z2-9]{4,8}$");
    }

    const expectedMethod = {
      join: "POST",
      signal: "POST",
      poll: "GET",
      leave: "DELETE",
    }[action];
    if (request.method !== expectedMethod) {
      return errorResponse(405, "method_not_allowed", `Expected ${expectedMethod}`);
    }

    const id = env.ROOMS.idFromName(rawCode);
    const stub = env.ROOMS.get(id);
    const forwardUrl = new URL(`https://room.internal/${action}`);
    forwardUrl.search = url.search;

    const init = {
      method: request.method,
      headers: request.headers,
    };
    if (request.method !== "GET" && request.method !== "DELETE") {
      const buf = await request.arrayBuffer();
      if (buf.byteLength > MAX_BODY_BYTES) {
        return errorResponse(413, "payload_too_large", "Body exceeds 4 KB limit");
      }
      init.body = buf;
    }

    return stub.fetch(new Request(forwardUrl.toString(), init));
  },
};
