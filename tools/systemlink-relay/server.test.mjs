import test from 'node:test';
import assert from 'node:assert/strict';
import dgram from 'node:dgram';
import {
  createRelayServer,
  MAGIC,
  MSG_JOIN,
  MSG_JOIN_ACK,
  MSG_DATA,
  MSG_PING,
  MSG_PONG,
  MSG_LEAVE,
  SUBNET_BROADCAST,
  GLOBAL_BROADCAST,
} from './server.mjs';

function makeRoomBuf(room) {
  const b = Buffer.alloc(8, 0);
  b.write(room, 0, 8, 'ascii');
  return b;
}

function encodeJoin(room, macBytes, bindPort = null) {
  const buf = Buffer.alloc(bindPort === null ? 19 : 21);
  MAGIC.copy(buf, 0);
  buf[4] = MSG_JOIN;
  makeRoomBuf(room).copy(buf, 5);
  Buffer.from(macBytes).copy(buf, 13);
  if (bindPort !== null) buf.writeUInt16BE(bindPort, 19);
  return buf;
}

function encodeData(room, dstIp, srcPort, dstPort, payload) {
  const p = Buffer.from(payload);
  const buf = Buffer.alloc(21 + p.length);
  MAGIC.copy(buf, 0);
  buf[4] = MSG_DATA;
  makeRoomBuf(room).copy(buf, 5);
  buf.writeUInt32BE(dstIp >>> 0, 13);
  buf.writeUInt16BE(srcPort, 17);
  buf.writeUInt16BE(dstPort, 19);
  p.copy(buf, 21);
  return buf;
}

function encodePing(token) {
  const buf = Buffer.alloc(13);
  MAGIC.copy(buf, 0);
  buf[4] = MSG_PING;
  Buffer.from(token).copy(buf, 5, 0, 8);
  return buf;
}

function encodeLeave(room, macBytes) {
  const buf = Buffer.alloc(19);
  MAGIC.copy(buf, 0);
  buf[4] = MSG_LEAVE;
  makeRoomBuf(room).copy(buf, 5);
  Buffer.from(macBytes).copy(buf, 13);
  return buf;
}

function createClient() {
  const sock = dgram.createSocket('udp4');
  const queue = [];
  const waiters = [];
  sock.on('message', (msg, rinfo) => {
    if (waiters.length > 0) {
      const { resolve, timer } = waiters.shift();
      clearTimeout(timer);
      resolve({ msg, rinfo });
    } else {
      queue.push({ msg, rinfo });
    }
  });
  return {
    sock,
    bind() {
      return new Promise((resolve) => sock.bind(0, '127.0.0.1', resolve));
    },
    send(buf, port) {
      return new Promise((resolve, reject) =>
        sock.send(buf, port, '127.0.0.1', (err) => (err ? reject(err) : resolve())),
      );
    },
    recv(timeoutMs = 1000) {
      if (queue.length > 0) return Promise.resolve(queue.shift());
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => {
          const idx = waiters.findIndex((w) => w.timer === timer);
          if (idx >= 0) waiters.splice(idx, 1);
          reject(new Error(`recv timeout after ${timeoutMs}ms`));
        }, timeoutMs);
        waiters.push({ resolve, reject, timer });
      });
    },
    async expectNoMessage(waitMs = 120) {
      try {
        await this.recv(waitMs);
        assert.fail('Expected no message, but received one');
      } catch (err) {
        if (!String(err.message).startsWith('recv timeout')) throw err;
      }
    },
    close() {
      return new Promise((resolve) => sock.close(resolve));
    },
  };
}

test('JOIN/ACK allocates stable virtual IPs and peer counts', async () => {
  const server = createRelayServer({ host: '127.0.0.1', port: 0 });
  const { port } = await server.start();
  const a = createClient();
  const b = createClient();
  await a.bind();
  await b.bind();
  try {
    await a.send(encodeJoin('HALO3', [0x02, 0x22, 0x48, 0x00, 0x00, 0x01]), port);
    const ackA = (await a.recv()).msg;
    assert.equal(ackA.length, 18);
    assert.equal(ackA[4], MSG_JOIN_ACK);
    const ipA = ackA.readUInt32BE(13);
    assert.equal(ipA, 0x0afa0002);
    assert.equal(ackA[17], 1);

    await b.send(encodeJoin('HALO3', [0x02, 0x22, 0x48, 0x00, 0x00, 0x02], 3074), port);
    const ackB = (await b.recv()).msg;
    const ipB = ackB.readUInt32BE(13);
    assert.equal(ipB, 0x0afa0003);
    assert.equal(ackB[17], 2);

    // Re-joining with same MAC returns the same virtual IP.
    await a.send(encodeJoin('HALO3', [0x02, 0x22, 0x48, 0x00, 0x00, 0x01], 3074), port);
    const ackA2 = (await a.recv()).msg;
    assert.equal(ackA2.readUInt32BE(13), ipA);
    assert.equal(ackA2[17], 2);
  } finally {
    await a.close();
    await b.close();
    await server.stop();
  }
});

test('multi-port NAT routing, broadcast no-echo, and unicast delivery', async () => {
  const server = createRelayServer({ host: '127.0.0.1', port: 0 });
  const { port } = await server.start();
  const aCtrl = createClient();
  const aGame = createClient();
  const bCtrl = createClient();
  const bGame = createClient();
  const bQos = createClient();
  await Promise.all([aCtrl.bind(), aGame.bind(), bCtrl.bind(), bGame.bind(), bQos.bind()]);
  try {
    const macA = [0x02, 0x22, 0x48, 0xaa, 0x00, 0x01];
    const macB = [0x02, 0x22, 0x48, 0xbb, 0x00, 0x02];

    await aCtrl.send(encodeJoin('ROOM42', macA, 0), port);
    const ipA = (await aCtrl.recv()).msg.readUInt32BE(13);
    await aGame.send(encodeJoin('ROOM42', macA, 3074), port);
    await aGame.recv();

    await bCtrl.send(encodeJoin('ROOM42', macB, 0), port);
    const ipB = (await bCtrl.recv()).msg.readUInt32BE(13);
    await bGame.send(encodeJoin('ROOM42', macB, 3074), port);
    await bGame.recv();
    await bQos.send(encodeJoin('ROOM42', macB, 13074), port);
    await bQos.recv();

    // Broadcast from A's game socket to dst_port 3074 -> reaches B's game socket, not A or B's QoS socket.
    await aGame.send(encodeData('ROOM42', GLOBAL_BROADCAST, 3074, 3074, 'hello-bcast'), port);
    const gotB = (await bGame.recv()).msg;
    assert.equal(gotB[4], MSG_DATA);
    assert.equal(gotB.readUInt32BE(13), ipA);
    assert.equal(gotB.readUInt16BE(17), 3074);
    assert.equal(gotB.readUInt16BE(19), 3074);
    assert.equal(gotB.subarray(21).toString('utf8'), 'hello-bcast');
    await aGame.expectNoMessage(80);
    await bQos.expectNoMessage(80);

    // Subnet broadcast (10.250.0.255) also reaches B.
    await aGame.send(encodeData('ROOM42', SUBNET_BROADCAST, 3074, 3074, 'subnet-bcast'), port);
    const gotB2 = (await bGame.recv()).msg;
    assert.equal(gotB2.subarray(21).toString('utf8'), 'subnet-bcast');

    // Unicast from A to B's QoS port 13074 -> routes specifically to bQos socket.
    await aGame.send(encodeData('ROOM42', ipB, 3074, 13074, 'qos-probe'), port);
    const gotQos = (await bQos.recv()).msg;
    assert.equal(gotQos.readUInt32BE(13), ipA);
    assert.equal(gotQos.readUInt16BE(19), 13074);
    assert.equal(gotQos.subarray(21).toString('utf8'), 'qos-probe');
    await bGame.expectNoMessage(80);
  } finally {
    await Promise.all([aCtrl.close(), aGame.close(), bCtrl.close(), bGame.close(), bQos.close()]);
    await server.stop();
  }
});

test('cross-room isolation prevents leakage between rooms', async () => {
  const server = createRelayServer({ host: '127.0.0.1', port: 0 });
  const { port } = await server.start();
  const a = createClient();
  const b = createClient();
  await Promise.all([a.bind(), b.bind()]);
  try {
    await a.send(encodeJoin('ALPHA1', [0x02, 0x00, 0x00, 0x00, 0x00, 0x01], 3074), port);
    await a.recv();
    await b.send(encodeJoin('BETA22', [0x02, 0x00, 0x00, 0x00, 0x00, 0x02], 3074), port);
    await b.recv();

    await a.send(encodeData('ALPHA1', GLOBAL_BROADCAST, 3074, 3074, 'secret'), port);
    await b.expectNoMessage(100);
  } finally {
    await Promise.all([a.close(), b.close()]);
    await server.stop();
  }
});

test('PING/PONG echoes 8-byte token', async () => {
  const server = createRelayServer({ host: '127.0.0.1', port: 0 });
  const { port } = await server.start();
  const c = createClient();
  await c.bind();
  try {
    const token = Buffer.from([1, 2, 3, 4, 5, 6, 7, 8]);
    await c.send(encodePing(token), port);
    const pong = (await c.recv()).msg;
    assert.equal(pong.length, 13);
    assert.equal(pong[4], MSG_PONG);
    assert.deepEqual(pong.subarray(5, 13), token);
  } finally {
    await c.close();
    await server.stop();
  }
});

test('LEAVE removes member immediately', async () => {
  const server = createRelayServer({ host: '127.0.0.1', port: 0 });
  const { port } = await server.start();
  const a = createClient();
  const b = createClient();
  await Promise.all([a.bind(), b.bind()]);
  try {
    const macA = [0x02, 0x11, 0x22, 0x33, 0x44, 0x55];
    const macB = [0x02, 0x11, 0x22, 0x33, 0x44, 0x66];
    await a.send(encodeJoin('BYE99', macA, 3074), port);
    await a.recv();
    await b.send(encodeJoin('BYE99', macB, 3074), port);
    await b.recv();
    assert.equal(server.stats().members, 2);

    await b.send(encodeLeave('BYE99', macB), port);
    // Allow UDP leave to process
    await new Promise((r) => setTimeout(r, 40));
    assert.equal(server.stats().members, 1);

    await a.send(encodeData('BYE99', GLOBAL_BROADCAST, 3074, 3074, 'after-leave'), port);
    await b.expectNoMessage(100);
  } finally {
    await Promise.all([a.close(), b.close()]);
    await server.stop();
  }
});

test('TTL expiry evicts inactive members and cleans up empty rooms', async () => {
  let fakeNow = 1_000_000;
  const server = createRelayServer({
    host: '127.0.0.1',
    port: 0,
    ttlMs: 200,
    sweepIntervalMs: 50,
    now: () => fakeNow,
  });
  const { port } = await server.start();
  const a = createClient();
  await a.bind();
  try {
    await a.send(encodeJoin('TTL01', [0x02, 0x99, 0x88, 0x77, 0x66, 0x55], 3074), port);
    await a.recv();
    assert.deepEqual(server.stats(), { rooms: 1, members: 1 });

    fakeNow += 250;
    server.sweepExpired();
    assert.deepEqual(server.stats(), { rooms: 0, members: 0 });
  } finally {
    await a.close();
    await server.stop();
  }
});
