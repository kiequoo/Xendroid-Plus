import dgram from 'node:dgram';
import { pathToFileURL } from 'node:url';

export const MAGIC = Buffer.from('XDR1', 'ascii');
export const MSG_JOIN = 0x01;
export const MSG_JOIN_ACK = 0x02;
export const MSG_DATA = 0x03;
export const MSG_PING = 0x04;
export const MSG_PONG = 0x05;
export const MSG_LEAVE = 0x06;

export const ROOM_SIZE = 8;
export const MAC_SIZE = 6;
export const DATA_HEADER_SIZE = 21; // 4 magic + 1 type + 8 room + 4 ip + 2 srcPort + 2 dstPort
export const SUBNET_PREFIX = 0x0afa0000; // 10.250.0.0
export const SUBNET_BROADCAST = 0x0afa00ff; // 10.250.0.255
export const GLOBAL_BROADCAST = 0xffffffff; // 255.255.255.255

const ROOM_REGEX = /^[A-Z0-9]{1,8}$/;

function parseRoom(buf, offset) {
  let end = offset + ROOM_SIZE;
  for (let i = offset; i < offset + ROOM_SIZE; i++) {
    if (buf[i] === 0) {
      end = i;
      for (let j = i + 1; j < offset + ROOM_SIZE; j++) {
        if (buf[j] !== 0) return null;
      }
      break;
    }
  }
  const room = buf.subarray(offset, end).toString('ascii');
  if (!ROOM_REGEX.test(room)) return null;
  return room;
}

function writeRoom(buf, offset, room) {
  buf.fill(0, offset, offset + ROOM_SIZE);
  buf.write(room, offset, ROOM_SIZE, 'ascii');
}

function macKey(buf, offset) {
  return buf.subarray(offset, offset + MAC_SIZE).toString('hex');
}

function endpointKey(rinfo) {
  return `${rinfo.address}:${rinfo.port}`;
}

export function createRelayServer(options = {}) {
  const host = options.host ?? '0.0.0.0';
  const port = options.port ?? 30740;
  const ttlMs = options.ttlMs ?? 30_000;
  const sweepIntervalMs = options.sweepIntervalMs ?? Math.min(5_000, Math.max(50, Math.floor(ttlMs / 3)));
  const maxRooms = options.maxRooms ?? 256;
  const maxMembersPerRoom = options.maxMembersPerRoom ?? 16;
  const maxPayload = options.maxPayload ?? 1460;
  const rateLimitPerSec = options.rateLimitPerSec ?? 600;
  const nowFn = options.now ?? (() => Date.now());
  const log = options.log ?? (() => {});

  const socket = dgram.createSocket('udp4');

  // roomName -> { members: Map<macHex, Member>, ipToMac: Map<uint32, macHex>, endpoints: Map<epKey, macHex> }
  const rooms = new Map();
  // ip -> { windowStart, count }
  const rateBuckets = new Map();
  let sweepTimer = null;

  function allowRate(address, now) {
    if (rateLimitPerSec <= 0) return true;
    let bucket = rateBuckets.get(address);
    if (!bucket || now - bucket.windowStart >= 1000) {
      bucket = { windowStart: now, count: 1 };
      rateBuckets.set(address, bucket);
      return true;
    }
    bucket.count += 1;
    return bucket.count <= rateLimitPerSec;
  }

  function removeMember(roomName, room, mac) {
    const member = room.members.get(mac);
    if (!member) return;
    room.members.delete(mac);
    room.ipToMac.delete(member.ipv4);
    for (const epKey of member.endpointKeys) {
      if (room.endpoints.get(epKey) === mac) {
        room.endpoints.delete(epKey);
      }
    }
    if (room.members.size === 0) {
      rooms.delete(roomName);
    }
  }

  function allocateSlot(room) {
    for (let slot = 2; slot <= 254; slot++) {
      const ip = (SUBNET_PREFIX | slot) >>> 0;
      if (!room.ipToMac.has(ip)) return ip;
    }
    return 0;
  }

  function bindEndpoint(room, member, bindPort, rinfo) {
    const ep = { address: rinfo.address, port: rinfo.port };
    const key = endpointKey(rinfo);
    room.endpoints.set(key, member.mac);
    member.endpointKeys.add(key);
    if (bindPort > 0) {
      member.ports.set(bindPort, ep);
    }
    if (bindPort === 0 || !member.defaultEndpoint) {
      member.defaultEndpoint = ep;
    }
  }

  function findSender(room, rinfo) {
    const mac = room.endpoints.get(endpointKey(rinfo));
    if (mac) {
      return room.members.get(mac) ?? null;
    }
    // Fallback for sockets (e.g. ephemeral QoS probe) from the same IP when unambiguous.
    let match = null;
    for (const member of room.members.values()) {
      if (member.defaultEndpoint && member.defaultEndpoint.address === rinfo.address) {
        if (match) return null; // Ambiguous behind shared NAT
        match = member;
      }
    }
    return match;
  }

  function handleJoin(msg, rinfo, now) {
    if (msg.length < 19) return;
    const roomName = parseRoom(msg, 5);
    if (!roomName) return;
    const mac = macKey(msg, 13);
    const bindPort = msg.length >= 21 ? msg.readUInt16BE(19) : 0;

    let room = rooms.get(roomName);
    if (!room) {
      if (rooms.size >= maxRooms) return;
      room = { members: new Map(), ipToMac: new Map(), endpoints: new Map() };
      rooms.set(roomName, room);
    }

    let member = room.members.get(mac);
    if (!member) {
      if (room.members.size >= maxMembersPerRoom) return;
      const ipv4 = allocateSlot(room);
      if (ipv4 === 0) return;
      member = {
        mac,
        ipv4,
        ports: new Map(),
        defaultEndpoint: null,
        endpointKeys: new Set(),
        lastSeen: now,
      };
      room.members.set(mac, member);
      room.ipToMac.set(ipv4, mac);
    }

    member.lastSeen = now;
    bindEndpoint(room, member, bindPort, rinfo);

    const ack = Buffer.alloc(18);
    MAGIC.copy(ack, 0);
    ack[4] = MSG_JOIN_ACK;
    writeRoom(ack, 5, roomName);
    ack.writeUInt32BE(member.ipv4 >>> 0, 13);
    ack[17] = Math.min(255, room.members.size);
    socket.send(ack, rinfo.port, rinfo.address);
  }

  function handleData(msg, rinfo, now) {
    if (msg.length < DATA_HEADER_SIZE) return;
    const payloadLen = msg.length - DATA_HEADER_SIZE;
    if (payloadLen > maxPayload) return;

    const roomName = parseRoom(msg, 5);
    if (!roomName) return;
    const room = rooms.get(roomName);
    if (!room) return;

    const sender = findSender(room, rinfo);
    if (!sender) return;

    const dstIpv4 = msg.readUInt32BE(13);
    const srcPort = msg.readUInt16BE(17);
    const dstPort = msg.readUInt16BE(19);

    sender.lastSeen = now;
    bindEndpoint(room, sender, srcPort, rinfo);

    // Rewrite bytes [13..16] to sender's virtual IPv4.
    const out = Buffer.from(msg);
    out.writeUInt32BE(sender.ipv4 >>> 0, 13);

    const isBroadcast = dstIpv4 === GLOBAL_BROADCAST || dstIpv4 === SUBNET_BROADCAST;
    if (isBroadcast) {
      for (const target of room.members.values()) {
        if (target.mac === sender.mac) continue;
        const ep = target.ports.get(dstPort) ?? target.defaultEndpoint;
        if (ep) {
          socket.send(out, ep.port, ep.address);
        }
      }
      return;
    }

    const targetMac = room.ipToMac.get(dstIpv4);
    if (!targetMac) return;
    const target = room.members.get(targetMac);
    if (!target) return;
    const ep = target.ports.get(dstPort) ?? target.defaultEndpoint;
    if (ep) {
      socket.send(out, ep.port, ep.address);
    }
  }

  function handlePing(msg, rinfo) {
    if (msg.length < 13) return;
    const pong = Buffer.alloc(13);
    MAGIC.copy(pong, 0);
    pong[4] = MSG_PONG;
    msg.copy(pong, 5, 5, 13);
    socket.send(pong, rinfo.port, rinfo.address);
  }

  function handleLeave(msg) {
    if (msg.length < 19) return;
    const roomName = parseRoom(msg, 5);
    if (!roomName) return;
    const room = rooms.get(roomName);
    if (!room) return;
    const mac = macKey(msg, 13);
    removeMember(roomName, room, mac);
  }

  function sweepExpired() {
    const now = nowFn();
    for (const [roomName, room] of rooms.entries()) {
      for (const [mac, member] of room.members.entries()) {
        if (now - member.lastSeen > ttlMs) {
          removeMember(roomName, room, mac);
        }
      }
    }
    for (const [ip, bucket] of rateBuckets.entries()) {
      if (now - bucket.windowStart >= 2000) {
        rateBuckets.delete(ip);
      }
    }
  }

  socket.on('message', (msg, rinfo) => {
    const now = nowFn();
    if (!allowRate(rinfo.address, now)) return;
    if (msg.length < 5) return;
    if (msg[0] !== 0x58 || msg[1] !== 0x44 || msg[2] !== 0x52 || msg[3] !== 0x31) return;

    switch (msg[4]) {
      case MSG_JOIN:
        handleJoin(msg, rinfo, now);
        break;
      case MSG_DATA:
        handleData(msg, rinfo, now);
        break;
      case MSG_PING:
        handlePing(msg, rinfo);
        break;
      case MSG_LEAVE:
        handleLeave(msg);
        break;
      default:
        break;
    }
  });

  return {
    socket,
    start() {
      return new Promise((resolve, reject) => {
        const onError = (err) => {
          socket.off('listening', onListening);
          reject(err);
        };
        const onListening = () => {
          socket.off('error', onError);
          sweepTimer = setInterval(sweepExpired, sweepIntervalMs);
          if (typeof sweepTimer.unref === 'function') {
            sweepTimer.unref();
          }
          const addr = socket.address();
          log(`systemlink-relay listening on ${addr.address}:${addr.port}`);
          resolve(addr);
        };
        socket.once('error', onError);
        socket.once('listening', onListening);
        socket.bind(port, host);
      });
    },
    stop() {
      if (sweepTimer) {
        clearInterval(sweepTimer);
        sweepTimer = null;
      }
      return new Promise((resolve) => {
        socket.close(() => resolve());
      });
    },
    address() {
      return socket.address();
    },
    stats() {
      let members = 0;
      for (const room of rooms.values()) {
        members += room.members.size;
      }
      return { rooms: rooms.size, members };
    },
    sweepExpired,
  };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (isMain) {
  const host = process.env.HOST || '0.0.0.0';
  const port = Number.parseInt(process.env.PORT || '30740', 10);
  const server = createRelayServer({
    host,
    port,
    log: (line) => console.log(line),
  });
  await server.start();
  const shutdown = async () => {
    await server.stop();
    process.exit(0);
  };
  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
}
