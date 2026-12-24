'use strict';
// Tests the relay's group-call rules with raw WebSocket clients. Run: node test-rooms.js
process.env.AUTH_MODE = 'dev';
process.env.PORT = '18801';
process.env.DATA_FILE = require('path').join(require('os').tmpdir(), 'rooms-test-' + process.pid + '.json');
const crypto = require('crypto');
const WebSocket = require('ws');
const { start } = require('./server');

let passed = 0, failed = 0;
const check = (ok, what) => { ok ? passed++ : failed++; console.log(`  ${ok ? 'ok  ' : 'FAIL'} ${what}`); };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const key = (alg) => crypto.generateKeyPairSync(alg).publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
const U = (n) => `${String(n).repeat(8)}-${String(n).repeat(4)}-${String(n).repeat(4)}-${String(n).repeat(4)}-${String(n).repeat(12)}`;

function connect(port, name, uuid) {
  return new Promise((resolve) => {
    const ws = new WebSocket(`ws://127.0.0.1:${port}/v1/ws`);
    const c = { ws, uuid, text: [], bin: [], waiters: [] };
    ws.on('message', (d, isBin) => {
      if (isBin) { c.bin.push(Buffer.from(d)); return; }
      const m = JSON.parse(d.toString());
      c.text.push(m);
      if (m.t === 'hello') ws.send(JSON.stringify({ t: 'auth', username: name, uuid, ed: key('ed25519'), x: key('x25519') }));
      if (m.t === 'ready') resolve(c);
      c.waiters = c.waiters.filter((w) => !(w.pred(m) && (w.res(m), true)));
    });
    c.send = (o) => ws.send(JSON.stringify(o));
    c.next = (pred, ms = 2000) => new Promise((res) => {
      const found = c.text.find(pred);
      if (found) { c.text.splice(c.text.indexOf(found), 1); return res(found); }
      const t = setTimeout(() => res(null), ms);
      c.waiters.push({ pred, res: (m) => { clearTimeout(t); c.text.splice(c.text.indexOf(m), 1); res(m); } });
    });
    c.none = async (pred, ms = 400) => { await sleep(ms); return !c.text.some(pred); };
  });
}

async function befriend(a, b) {
  a.send({ t: 'friend_request', toUuid: b.uuid });
  await b.next((m) => m.t === 'friends' && m.incoming.length > 0);
  b.send({ t: 'friend_respond', fromUuid: a.uuid, accept: true });
  await sleep(150);
}

const frame = (callId, slot, epoch, payloadLen = 30) => {
  const b = Buffer.alloc(23 + payloadLen + 16);
  b[0] = 3; Buffer.from(callId, 'hex').copy(b, 1); b[17] = slot; b[18] = epoch; b.writeUInt32BE(1, 19);
  crypto.randomBytes(payloadLen + 16).copy(b, 23);
  return b;
};

(async () => {
  const srv = await start();
  const port = srv.port;
  const A = await connect(port, 'Alice_', U(1)), B = await connect(port, 'Bob_xx', U(2)), C = await connect(port, 'Carol_', U(3)), D = await connect(port, 'Dave_x', U(4));
  await befriend(A, B); await befriend(A, C); await befriend(B, C); await befriend(A, D); // D is NOT friends with B or C
  console.log('Group call rooms');

  let id = crypto.randomBytes(16).toString('hex');
  A.send({ t: 'room_create', callId: id, invitees: [B.uuid, D.uuid] });
  let r = await A.next((m) => m.t === 'room_end');
  check(r && /friends with each other/.test(r.reason), 'a group where two invitees are not friends is refused');
  check(await B.none((m) => m.t === 'room_invite'), '...and nobody was rung');

  A.send({ t: 'room_create', callId: id, invitees: [B.uuid] });
  r = await A.next((m) => m.t === 'room_end');
  check(r && /needs 2 to/.test(r.reason), 'a "group" of two is refused (that is a normal call)');

  id = crypto.randomBytes(16).toString('hex');
  A.send({ t: 'room_create', callId: id, invitees: [B.uuid, C.uuid], video: true });
  const created = await A.next((m) => m.t === 'room_members' && m.event === 'created');
  const invB = await B.next((m) => m.t === 'room_invite'), invC = await C.next((m) => m.t === 'room_invite');
  check(created && invB && invC && invB.fromUuid === A.uuid && invB.video === true && invB.everyone.length === 3, 'friends are invited together, with the video flag and the full guest list');

  D.send({ t: 'room_join', callId: id, accept: true });
  check(await A.none((m) => m.t === 'room_members' && m.uuid === D.uuid), 'someone who was not invited cannot join');

  B.send({ t: 'room_join', callId: id, accept: true });
  const jB = await B.next((m) => m.t === 'room_members' && m.event === 'joined');
  C.send({ t: 'room_join', callId: id, accept: true });
  const jC = await C.next((m) => m.t === 'room_members' && m.event === 'joined');
  check(jB.members.length === 2 && jC.members.length === 3, 'members see the growing member list');
  const slotOf = (list, u) => list.find((x) => x.uuid === u).slot;
  check(slotOf(jC.members, A.uuid) === 0 && slotOf(jC.members, B.uuid) === 1 && slotOf(jC.members, C.uuid) === 2, 'slots are assigned 0, 1, 2 in join order');

  console.log('Media routing');
  A.bin.length = B.bin.length = C.bin.length = 0;
  const f0 = frame(id, 0, 0); A.ws.send(f0);
  await sleep(300);
  check(B.bin.length === 1 && C.bin.length === 1 && B.bin[0].equals(f0) && C.bin[0].equals(f0) && A.bin.length === 0, 'a frame is fanned out unchanged to everyone else, not echoed back');
  A.bin.length = B.bin.length = C.bin.length = 0;
  B.ws.send(frame(id, 0, 0)); // Bob pretends to be Alice
  await sleep(300);
  check(A.bin.length === 0 && C.bin.length === 0, 'a member cannot send as someone else\'s slot');
  B.ws.send(frame(id, 1, 0));
  await sleep(300);
  check(A.bin.length === 1 && C.bin.length === 1 && B.bin.length === 0, 'the right slot is delivered');
  D.ws.send(frame(id, 3, 0));
  await sleep(200);
  check(A.bin.length === 1 && B.bin.length === 0, 'an outsider cannot inject media into the room');
  A.ws.send(Buffer.from([3, 1, 2, 3])); A.ws.send(crypto.randomBytes(200)); A.ws.send(Buffer.alloc(70000, 3));
  A.send({ t: 'ping' });
  check(!!(await A.next((m) => m.t === 'pong')), 'garbage frames do not hurt the relay');

  console.log('Key forwarding and busy rules');
  const env = { v: 1, from: A.uuid, to: B.uuid, ts: 1, eph: 'x', n: 'y', ct: 'z', sig: 's' };
  A.send({ t: 'room_key', callId: id, toUuid: B.uuid, env });
  const k = await B.next((m) => m.t === 'room_key');
  check(k && k.fromUuid === A.uuid && k.env.ct === 'z', 'a key envelope is delivered to the named member with the real sender attached');
  A.send({ t: 'room_key', callId: id, toUuid: D.uuid, env });
  check(await D.none((m) => m.t === 'room_key'), 'keys are not forwarded to people outside the room');
  D.send({ t: 'call_offer', callId: crypto.randomBytes(16).toString('hex'), toUuid: A.uuid, env: { v: 1 } });
  const busy = await D.next((m) => m.t === 'call_end');
  check(busy && busy.reason === 'busy', 'a normal call to someone in a group call reports busy');

  console.log('Leaving');
  C.send({ t: 'room_leave', callId: id });
  const left = await A.next((m) => m.t === 'room_members' && m.event === 'left');
  check(left && left.uuid === C.uuid && left.members.length === 2, 'others are told when someone leaves');
  C.bin.length = 0; A.ws.send(frame(id, 0, 0)); await sleep(250);
  check(C.bin.length === 0, 'a member who left no longer receives media');
  B.ws.close();
  const end = await A.next((m) => m.t === 'room_end');
  check(end && /left/.test(end.reason), 'the room ends when only one person remains (disconnect counts as leaving)');
  id = crypto.randomBytes(16).toString('hex');
  A.send({ t: 'room_create', callId: id, invitees: [B.uuid, C.uuid] });
  const again = await A.next((m) => m.t === 'room_end' || (m.t === 'room_members' && m.event === 'created'));
  check(again && again.t === 'room_members', 'the same people can start a new group call afterwards');

  console.log(`\n${passed} passed, ${failed} failed`);
  srv.stop();
  process.exit(failed ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(2); });
