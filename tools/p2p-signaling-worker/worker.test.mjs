import test from "node:test";
import assert from "node:assert/strict";
import worker, {
  MAX_BODY_BYTES,
  MAX_PEERS_PER_ROOM,
  RATE_LIMIT_MAX_REQUESTS,
  ROOM_CODE_REGEX,
  ROOM_TTL_SEC,
  RoomDurableObject,
  resetRateLimiter,
} from "./worker.js";

/** Minimal in-memory SQLite-like adapter tailored to RoomDurableObject's SQL queries. */
function createMockSqlStorage() {
  let roomMeta = null;
  const peers = [];
  const signals = [];
  let nextSeq = 0;

  return {
    exec(query, ...params) {
      const q = query.replace(/\s+/g, " ").trim();
      if (q.startsWith("CREATE TABLE")) {
        return [];
      }
      if (q.startsWith("SELECT expires_at FROM room_meta")) {
        return roomMeta ? [{ expires_at: roomMeta.expires_at }] : [];
      }
      if (q.startsWith("SELECT room_code, next_octet FROM room_meta")) {
        return roomMeta ? [{ room_code: roomMeta.room_code, next_octet: roomMeta.next_octet }] : [];
      }
      if (q.startsWith("SELECT room_code FROM room_meta")) {
        return roomMeta ? [{ room_code: roomMeta.room_code }] : [];
      }
      if (q.startsWith("SELECT seq FROM room_meta")) {
        return roomMeta ? [{ seq: roomMeta.seq }] : [];
      }
      if (q.startsWith("INSERT INTO room_meta")) {
        roomMeta = {
          room_code: params[0],
          next_octet: 2,
          seq: 0,
          expires_at: params[1],
        };
        return [];
      }
      if (q.startsWith("UPDATE room_meta SET expires_at = ?")) {
        if (roomMeta) roomMeta.expires_at = params[0];
        return [];
      }
      if (q.startsWith("UPDATE room_meta SET next_octet = ?")) {
        if (roomMeta) roomMeta.next_octet = params[0];
        return [];
      }
      if (q.startsWith("UPDATE room_meta SET seq = ?")) {
        if (roomMeta) roomMeta.seq = params[0];
        return [];
      }
      if (q.startsWith("DELETE FROM room_meta")) {
        roomMeta = null;
        return [];
      }
      if (q.startsWith("DELETE FROM peers WHERE peer_id = ?")) {
        const idx = peers.findIndex((p) => p.peer_id === params[0]);
        if (idx >= 0) peers.splice(idx, 1);
        return [];
      }
      if (q.startsWith("DELETE FROM peers")) {
        peers.length = 0;
        return [];
      }
      if (q.startsWith("DELETE FROM signals WHERE from_peer = ? OR to_peer = ?")) {
        for (let i = signals.length - 1; i >= 0; i--) {
          if (signals[i].from_peer === params[0] || signals[i].to_peer === params[1]) {
            signals.splice(i, 1);
          }
        }
        return [];
      }
      if (q.startsWith("DELETE FROM signals")) {
        signals.length = 0;
        return [];
      }
      if (q.startsWith("SELECT COUNT(*) AS cnt FROM peers")) {
        return [{ cnt: peers.length }];
      }
      if (q.startsWith("SELECT virtual_ip FROM peers")) {
        return peers.map((p) => ({ virtual_ip: p.virtual_ip }));
      }
      if (q.startsWith("SELECT peer_id, virtual_ip, mac, title_id, nat_type, has_ipv6 FROM peers WHERE token = ?")) {
        const found = peers.find((p) => p.token === params[0]);
        return found ? [found] : [];
      }
      if (q.startsWith("SELECT peer_id, virtual_ip, mac, title_id, nat_type, has_ipv6 FROM peers ORDER BY joined_at")) {
        return [...peers].sort((a, b) => a.joined_at - b.joined_at);
      }
      if (q.startsWith("SELECT peer_id FROM peers WHERE peer_id = ? OR virtual_ip = ?")) {
        const found = peers.find((p) => p.peer_id === params[0] || p.virtual_ip === params[1]);
        return found ? [{ peer_id: found.peer_id }] : [];
      }
      if (q.startsWith("INSERT INTO peers")) {
        peers.push({
          peer_id: params[0],
          virtual_ip: params[1],
          token: params[2],
          mac: params[3],
          title_id: params[4],
          nat_type: params[5],
          has_ipv6: params[6],
          joined_at: params[7],
          last_seen: params[8],
        });
        return [];
      }
      if (q.startsWith("UPDATE peers SET last_seen = ?")) {
        const found = peers.find((p) => p.peer_id === params[1]);
        if (found) found.last_seen = params[0];
        return [];
      }
      if (q.startsWith("INSERT INTO signals")) {
        nextSeq += 1;
        signals.push({
          seq: nextSeq,
          from_peer: params[0],
          to_peer: params[1],
          kind: params[2],
          sdp: params[3],
          created_at: params[4],
        });
        return [];
      }
      if (q.startsWith("SELECT COALESCE(MAX(seq), 0) AS m FROM signals")) {
        const m = signals.reduce((acc, s) => Math.max(acc, s.seq), 0);
        return [{ m }];
      }
      if (q.startsWith("SELECT seq, from_peer, to_peer, kind, sdp, created_at FROM signals")) {
        const [since, pId, vip, fromExclude] = params;
        return signals
          .filter(
            (s) =>
              s.seq > since &&
              (s.to_peer === pId || s.to_peer === vip || s.to_peer === "*") &&
              s.from_peer !== fromExclude
          )
          .slice(0, 64);
      }
      throw new Error(`Unhandled SQL in mock: ${q}`);
    },
  };
}

function createMockEnv() {
  const rooms = new Map();
  return {
    _rooms: rooms,
    ROOMS: {
      idFromName(name) {
        return name;
      },
      get(id) {
        let entry = rooms.get(id);
        if (!entry) {
          let alarmAt = null;
          const ctx = {
            storage: {
              sql: createMockSqlStorage(),
              async setAlarm(ts) {
                alarmAt = ts;
              },
              getAlarm() {
                return alarmAt;
              },
            },
          };
          const instance = new RoomDurableObject(ctx, {});
          entry = { instance, ctx };
          rooms.set(id, entry);
        }
        return {
          fetch: (req) => entry.instance.fetch(req),
        };
      },
    },
  };
}

function req(path, method = "GET", body = undefined, headers = {}) {
  const init = {
    method,
    headers: {
      "cf-connecting-ip": "203.0.113.10",
      ...headers,
    },
  };
  if (body !== undefined) {
    init.body = typeof body === "string" ? body : JSON.stringify(body);
    init.headers["content-type"] = "application/json";
  }
  return new Request(`https://worker.example${path}`, init);
}

test("room creation, join, signaling, poll, and leave lifecycle", async () => {
  resetRateLimiter();
  const env = createMockEnv();

  // Create room
  const createRes = await worker.fetch(
    req("/v1/rooms", "POST", {
      mac: "02:22:48:AA:BB:CC",
      titleId: "4D5307E6",
      natType: "cone",
      hasIpv6: true,
    }),
    env
  );
  assert.equal(createRes.status, 201);
  const created = await createRes.json();
  assert.match(created.room, ROOM_CODE_REGEX);
  assert.equal(created.virtualIp, "10.251.0.1");
  assert.equal(created.ttlSec, ROOM_TTL_SEC);
  assert.ok(Array.isArray(created.stunServers) && created.stunServers.length >= 1);
  assert.ok(created.peerId && created.token);

  // Join room as peer 2
  const joinRes = await worker.fetch(
    req(`/v1/rooms/${created.room}/join`, "POST", {
      mac: "02:22:48:11:22:33",
      titleId: "4D5307E6",
      natType: "open",
      hasIpv6: false,
    }),
    env
  );
  assert.equal(joinRes.status, 200);
  const joined = await joinRes.json();
  assert.equal(joined.virtualIp, "10.251.0.2");
  assert.equal(joined.peers.length, 1);
  assert.equal(joined.peers[0].peerId, created.peerId);
  assert.equal(joined.peers[0].virtualIp, "10.251.0.1");

  // Host sends XDP2O offer to peer 2
  const sigOffer = await worker.fetch(
    req(
      `/v1/rooms/${created.room}/signal`,
      "POST",
      { to: joined.peerId, kind: "offer", sdp: "XDP2O:AAAA" },
      { authorization: `Bearer ${created.token}` }
    ),
    env
  );
  assert.equal(sigOffer.status, 204);

  // Peer 2 polls since=0 and gets offer
  const poll1 = await worker.fetch(
    req(`/v1/rooms/${created.room}/poll?since=0`, "GET", undefined, {
      authorization: `Bearer ${joined.token}`,
    }),
    env
  );
  assert.equal(poll1.status, 200);
  const poll1Body = await poll1.json();
  assert.equal(poll1Body.seq, 1);
  assert.equal(poll1Body.signals.length, 1);
  assert.equal(poll1Body.signals[0].kind, "offer");
  assert.equal(poll1Body.signals[0].sdp, "XDP2O:AAAA");

  // Peer 2 replies with XDP2A answer
  const sigAnswer = await worker.fetch(
    req(
      `/v1/rooms/${created.room}/signal`,
      "POST",
      { to: created.peerId, kind: "answer", sdp: "XDP2A:BBBB" },
      { authorization: `Bearer ${joined.token}` }
    ),
    env
  );
  assert.equal(sigAnswer.status, 204);

  // Host polls since=0 and gets answer
  const hostPoll = await worker.fetch(
    req(`/v1/rooms/${created.room}/poll?since=0`, "GET", undefined, {
      authorization: `Bearer ${created.token}`,
    }),
    env
  );
  assert.equal(hostPoll.status, 200);
  const hostPollBody = await hostPoll.json();
  assert.equal(hostPollBody.seq, 2);
  assert.equal(hostPollBody.signals.length, 1);
  assert.equal(hostPollBody.signals[0].kind, "answer");
  assert.equal(hostPollBody.signals[0].sdp, "XDP2A:BBBB");

  // Peer 2 leaves
  const leaveRes = await worker.fetch(
    req(`/v1/rooms/${created.room}/leave`, "DELETE", undefined, {
      authorization: `Bearer ${joined.token}`,
    }),
    env
  );
  assert.equal(leaveRes.status, 204);

  // Host polls since=2 -> peers now empty, no new signals
  const hostPollAfter = await worker.fetch(
    req(`/v1/rooms/${created.room}/poll?since=2`, "GET", undefined, {
      authorization: `Bearer ${created.token}`,
    }),
    env
  );
  assert.equal(hostPollAfter.status, 200);
  const afterBody = await hostPollAfter.json();
  assert.equal(afterBody.peers.length, 0);
  assert.equal(afterBody.signals.length, 0);
});

test("guardrails: room code validation, 4KB body limit, max 16 peers, alarm TTL, and rate limit", async () => {
  resetRateLimiter();
  const env = createMockEnv();

  // Bad room codes (0/1 disallowed, too short/long, symbols, malformed % encoding)
  for (const bad of ["ABC", "AB01", "AB12", "ABCDEFGHI", "BAD!", "%ZZ"]) {
    const r = await worker.fetch(req(`/v1/rooms/${bad}/join`, "POST", {}), env);
    assert.equal(r.status, 400, `expected 400 for ${bad}`);
  }

  // Body > 4 KB rejected with 413
  const oversized = JSON.stringify({ mac: "x".repeat(MAX_BODY_BYTES + 10) });
  const bigRes = await worker.fetch(req("/v1/rooms", "POST", oversized), env);
  assert.equal(bigRes.status, 413);

  // Max 16 peers per room
  const createRes = await worker.fetch(req("/v1/rooms", "POST", { titleId: "4D5307E6" }), env);
  const { room, token } = await createRes.json();
  for (let i = 2; i <= MAX_PEERS_PER_ROOM; i++) {
    const jr = await worker.fetch(req(`/v1/rooms/${room}/join`, "POST", { mac: `02:00:00:00:00:${i}` }), env);
    assert.equal(jr.status, 200);
  }
  const overflow = await worker.fetch(req(`/v1/rooms/${room}/join`, "POST", {}), env);
  assert.equal(overflow.status, 409);

  // Alarm wipes room on TTL expiry
  const roomEntry = env._rooms.get(room);
  assert.ok(roomEntry.ctx.storage.getAlarm() > Date.now());
  await roomEntry.instance.alarm();
  const pollGone = await worker.fetch(
    req(`/v1/rooms/${room}/poll?since=0`, "GET", undefined, {
      authorization: `Bearer ${token}`,
    }),
    env
  );
  assert.equal(pollGone.status, 404);

  // Per-IP rate limit triggers 429
  resetRateLimiter();
  let limitedStatus = 200;
  for (let i = 0; i < RATE_LIMIT_MAX_REQUESTS + 2; i++) {
    const r = await worker.fetch(req("/v1/health", "GET", undefined, { "cf-connecting-ip": "198.51.100.5" }), env);
    limitedStatus = r.status;
  }
  assert.equal(limitedStatus, 429);
});
