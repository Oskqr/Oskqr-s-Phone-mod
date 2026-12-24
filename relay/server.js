'use strict';
/*
 * Handset relay.
 *
 * What it can see:  who is friends with whom, who messages whom and when, message/frame sizes.
 * What it cannot see: message text, call audio/video. Those are end-to-end encrypted by the clients.
 * What it never receives: Minecraft access tokens. Clients prove account ownership through
 * Mojang's session server (joinServer on the client, hasJoined here).
 *
 * Run behind a TLS reverse proxy (Caddy, nginx). Clients refuse plain ws:// except for localhost.
 */
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { WebSocketServer } = require('ws');

const PORT = Number(process.env.PORT || 8787);
const HOST = process.env.HOST || '127.0.0.1';
const AUTH_MODE = process.env.AUTH_MODE || 'mojang'; // 'mojang' or 'dev' (dev = no verification, tests only)
const SESSION_SERVER = (process.env.SESSION_SERVER || 'https://sessionserver.mojang.com').replace(/\/$/, '');
const DATA_FILE = process.env.DATA_FILE || path.join(__dirname, 'data.json');

const MAX_TEXT_FRAME = 70 * 1024;
const MAX_ENVELOPE_JSON = 64 * 1024;
const MAX_QUEUE = 500;
const MSG_TTL_MS = 30 * 24 * 3600 * 1000;
const RING_TIMEOUT_MS = 45 * 1000;
const AUTH_TIMEOUT_MS = 15 * 1000;
const MAX_MEDIA_FRAME = 64 * 1024;
const MEDIA_BYTES_PER_SEC = 1_500_000;
const MAX_ROOM = 6;            // people in one group call
const MAX_ROOM_JOINS = 24;     // slots handed out over a room's life (slots are never reused)
const GROUP_HEADER = 23;       // [3][callId 16][slot 1][epoch 1][seq 4]

const X25519_SPKI_PREFIX = Buffer.from('302a300506032b656e032100', 'hex');
const ED25519_SPKI_PREFIX = Buffer.from('302a300506032b6570032100', 'hex');

if (AUTH_MODE === 'dev') {
  console.warn('*** AUTH_MODE=dev: accounts are NOT verified. Never expose this to the internet. ***');
}

// ---------------------------------------------------------------- persistence
const db = { users: {}, rel: {}, queue: {} };
let dirty = false;

function load() {
  try {
    const raw = JSON.parse(fs.readFileSync(DATA_FILE, 'utf8'));
    db.users = raw.users || {};
    db.rel = raw.rel || {};
    db.queue = raw.queue || {};
  } catch (e) {
    if (e.code !== 'ENOENT') console.warn('could not read data file, starting empty:', e.message);
  }
  prune();
}

function save() {
  if (!dirty) return;
  dirty = false;
  const tmp = DATA_FILE + '.tmp';
  try {
    fs.writeFileSync(tmp, JSON.stringify(db), { mode: 0o600 });
    fs.renameSync(tmp, DATA_FILE);
  } catch (e) {
    dirty = true;
    console.warn('save failed:', e.message);
  }
}

function prune() {
  const cutoff = Date.now() - MSG_TTL_MS;
  for (const [uuid, list] of Object.entries(db.queue)) {
    db.queue[uuid] = list.filter((m) => m.ts >= cutoff);
    if (db.queue[uuid].length === 0) delete db.queue[uuid];
  }
  dirty = true;
}

// ---------------------------------------------------------------- helpers
const online = new Map();  // uuid -> ws
const calls = new Map();   // callIdHex -> call
const rooms = new Map();   // callIdHex -> group call room
const nameIndex = () => {
  const m = new Map();
  for (const u of Object.values(db.users)) m.set(u.name.toLowerCase(), u);
  return m;
};

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const NAME_RE = /^[A-Za-z0-9_]{3,16}$/;
const CALLID_RE = /^[0-9a-f]{32}$/;

function validKey(b64, prefix) {
  if (typeof b64 !== 'string' || b64.length > 80) return false;
  const buf = Buffer.from(b64, 'base64');
  return buf.length === 44 && buf.subarray(0, prefix.length).equals(prefix) && buf.toString('base64') === b64;
}

function dashed(hex32) {
  return `${hex32.slice(0, 8)}-${hex32.slice(8, 12)}-${hex32.slice(12, 16)}-${hex32.slice(16, 20)}-${hex32.slice(20)}`;
}

function send(ws, obj) {
  if (ws && ws.readyState === ws.OPEN) ws.send(JSON.stringify(obj));
}

function publicUser(u) {
  return { uuid: u.uuid, name: u.name, ed: u.ed, x: u.x };
}

function rel(a, b) {
  return (db.rel[a] && db.rel[a][b]) || null;
}

function setRel(a, b, v) {
  if (v === null) {
    if (db.rel[a]) {
      delete db.rel[a][b];
      if (Object.keys(db.rel[a]).length === 0) delete db.rel[a];
    }
  } else {
    (db.rel[a] ||= {})[b] = v;
  }
  dirty = true;
}

function areFriends(a, b) {
  return rel(a, b) === 'friend' && rel(b, a) === 'friend';
}

function friendState(uuid) {
  const out = { friends: [], incoming: [], outgoing: [] };
  for (const [other, state] of Object.entries(db.rel[uuid] || {})) {
    const u = db.users[other];
    if (!u) continue;
    if (state === 'friend') out.friends.push({ ...publicUser(u), online: online.has(other) });
    else if (state === 'in') out.incoming.push(publicUser(u));
    else if (state === 'out') out.outgoing.push(publicUser(u));
  }
  return out;
}

function notifyFriendsPresence(uuid, isOnline) {
  for (const [other, state] of Object.entries(db.rel[uuid] || {})) {
    if (state === 'friend' && areFriends(uuid, other)) send(online.get(other), { t: 'presence', uuid, online: isOnline });
  }
}

function pushFriendsUpdate(uuid) {
  send(online.get(uuid), { t: 'friends', ...friendState(uuid) });
}

// Simple token bucket.
function bucket(rate, burst) {
  return { tokens: burst, last: Date.now(), rate, burst };
}
function take(b, n = 1) {
  const now = Date.now();
  b.tokens = Math.min(b.burst, b.tokens + ((now - b.last) / 1000) * b.rate);
  b.last = now;
  if (b.tokens < n) return false;
  b.tokens -= n;
  return true;
}

// ---------------------------------------------------------------- auth
async function verifyMojang(username, serverId) {
  const url = `${SESSION_SERVER}/session/minecraft/hasJoined?username=${encodeURIComponent(username)}&serverId=${encodeURIComponent(serverId)}`;
  const res = await fetch(url, { signal: AbortSignal.timeout(6000) });
  if (res.status !== 200) return null;
  const body = await res.json();
  if (!body || typeof body.id !== 'string' || !/^[0-9a-f]{32}$/.test(body.id) || !NAME_RE.test(body.name || '')) return null;
  return { uuid: dashed(body.id), name: body.name };
}

async function handleAuth(ws, m) {
  if (ws.uuid || ws.authing) return;
  ws.authing = true;
  try {
    if (!validKey(m.ed, ED25519_SPKI_PREFIX) || !validKey(m.x, X25519_SPKI_PREFIX)) throw new Error('bad keys');
    let who;
    if (AUTH_MODE === 'dev') {
      if (!UUID_RE.test(m.uuid || '') || !NAME_RE.test(m.username || '')) throw new Error('bad identity');
      who = { uuid: m.uuid, name: m.username };
    } else {
      if (!NAME_RE.test(m.username || '')) throw new Error('bad username');
      const challenge = ws.challenge;
      ws.challenge = null; // single use
      if (!challenge) throw new Error('no challenge');
      who = await verifyMojang(m.username, 'hs-' + challenge);
      if (!who) throw new Error('minecraft session not verified');
    }

    const prev = db.users[who.uuid];
    db.users[who.uuid] = { uuid: who.uuid, name: who.name, ed: m.ed, x: m.x };
    if (!prev || prev.ed !== m.ed || prev.x !== m.x || prev.name !== who.name) dirty = true;

    const old = online.get(who.uuid);
    if (old && old !== ws) old.close(4000, 'replaced by a newer session');
    ws.uuid = who.uuid;
    ws.name = who.name;
    online.set(who.uuid, ws);

    send(ws, { t: 'ready', uuid: who.uuid, name: who.name });
    send(ws, { t: 'friends', ...friendState(who.uuid) });
    for (const q of db.queue[who.uuid] || []) send(ws, { t: 'msg', mid: q.mid, env: q.env });
    notifyFriendsPresence(who.uuid, true);
  } catch (e) {
    send(ws, { t: 'auth_failed', reason: String(e.message || e) });
    ws.close(4001, 'auth failed');
  } finally {
    ws.authing = false;
  }
}

// ---------------------------------------------------------------- group call rooms
function roomOf(uuid) {
  for (const r of rooms.values()) if (r.members.has(uuid)) return r;
  return null;
}

function inAnyCall(uuid) {
  return !!callOf(uuid) || !!roomOf(uuid);
}

function memberList(r) {
  return [...r.members].map(([uuid, slot]) => ({ uuid, slot }));
}

function roomBroadcast(r, obj, exceptUuid) {
  for (const u of r.members.keys()) if (u !== exceptUuid) send(online.get(u), obj);
}

function everyoneFriends(uuids) {
  for (let i = 0; i < uuids.length; i++) {
    for (let j = i + 1; j < uuids.length; j++) if (!areFriends(uuids[i], uuids[j])) return false;
  }
  return true;
}

function destroyRoom(r, reason) {
  for (const t of r.invited.values()) clearTimeout(t);
  r.invited.clear();
  for (const u of r.members.keys()) send(online.get(u), { t: 'room_end', callId: r.id, reason });
  rooms.delete(r.id);
}

// A room with one person left and nobody still being rung is over.
function checkRoomAlive(r, reason) {
  if (!rooms.has(r.id)) return;
  if (r.members.size === 0) {
    destroyRoom(r, reason);
  } else if (r.members.size === 1 && r.invited.size === 0) {
    destroyRoom(r, reason);
  }
}

function leaveRoom(r, uuid, reason, tellLeaver) {
  if (!r.members.has(uuid)) return;
  r.members.delete(uuid);
  r.buckets.delete(uuid);
  if (tellLeaver) send(online.get(uuid), { t: 'room_end', callId: r.id, reason });
  if (r.members.size > 0) {
    roomBroadcast(r, { t: 'room_members', callId: r.id, video: r.video, members: memberList(r), event: 'left', uuid });
  }
  checkRoomAlive(r, 'everyone else left');
}

function handleRoom(ws, m, me) {
  const deny = (reason) => send(ws, { t: 'room_end', callId: m.callId, reason });
  switch (m.t) {
    case 'room_create': {
      if (!CALLID_RE.test(m.callId || '') || rooms.has(m.callId) || calls.has(m.callId)) return deny('not allowed');
      if (inAnyCall(me)) return deny('busy');
      if (!Array.isArray(m.invitees)) return deny('not allowed');
      const invitees = [...new Set(m.invitees.filter((u) => typeof u === 'string'))];
      if (invitees.length < 2 || invitees.length > MAX_ROOM - 1 || invitees.some((u) => !UUID_RE.test(u) || u === me)) {
        return deny('a group call needs 2 to ' + (MAX_ROOM - 1) + ' other people');
      }
      if (!everyoneFriends([me, ...invitees])) return deny('everyone in a group call must be friends with each other');
      const r = { id: m.callId, host: me, video: m.video === true, members: new Map([[me, 0]]), nextSlot: 1, invited: new Map(), buckets: new Map([[me, bucket(MEDIA_BYTES_PER_SEC, MEDIA_BYTES_PER_SEC * 2)]]) };
      rooms.set(r.id, r);
      let rung = 0;
      for (const u of invitees) {
        if (!online.has(u) || inAnyCall(u)) continue;
        r.invited.set(u, setTimeout(() => {
          r.invited.delete(u);
          roomBroadcast(r, { t: 'room_members', callId: r.id, video: r.video, members: memberList(r), event: 'declined', uuid: u });
          checkRoomAlive(r, 'no answer');
        }, RING_TIMEOUT_MS));
        send(online.get(u), { t: 'room_invite', callId: r.id, fromUuid: me, video: r.video, everyone: [me, ...invitees] });
        rung++;
      }
      if (rung === 0) {
        rooms.delete(r.id);
        return deny('nobody is available');
      }
      return send(ws, { t: 'room_members', callId: r.id, video: r.video, members: memberList(r), event: 'created', uuid: me });
    }
    case 'room_join': {
      const r = rooms.get(m.callId);
      if (!r || !r.invited.has(me)) return;
      clearTimeout(r.invited.get(me));
      r.invited.delete(me);
      if (m.accept !== true) {
        roomBroadcast(r, { t: 'room_members', callId: r.id, video: r.video, members: memberList(r), event: 'declined', uuid: me });
        return checkRoomAlive(r, 'declined');
      }
      if (inAnyCall(me) || r.members.size >= MAX_ROOM || r.nextSlot >= MAX_ROOM_JOINS || !everyoneFriends([me, ...r.members.keys()])) {
        send(ws, { t: 'room_end', callId: r.id, reason: 'could not join' });
        return checkRoomAlive(r, 'declined');
      }
      r.members.set(me, r.nextSlot++);
      r.buckets.set(me, bucket(MEDIA_BYTES_PER_SEC, MEDIA_BYTES_PER_SEC * 2));
      return roomBroadcast(r, { t: 'room_members', callId: r.id, video: r.video, members: memberList(r), event: 'joined', uuid: me });
    }
    case 'room_leave': {
      const r = rooms.get(m.callId);
      if (r) leaveRoom(r, me, 'left', true);
      return;
    }
    case 'room_key': {
      const r = rooms.get(m.callId);
      if (!r || !r.members.has(me) || !UUID_RE.test(m.toUuid || '') || !r.members.has(m.toUuid) || !validEnvelope(m.env)) return;
      return send(online.get(m.toUuid), { t: 'room_key', callId: r.id, fromUuid: me, env: m.env });
    }
    default:
  }
}

// ---------------------------------------------------------------- calls
function endCall(callId, reason, notifyUuid) {
  const c = calls.get(callId);
  if (!c) return;
  calls.delete(callId);
  clearTimeout(c.ringTimer);
  for (const u of [c.a, c.b]) {
    if (u !== notifyUuid) send(online.get(u), { t: 'call_end', callId, reason });
  }
}

function callOf(uuid) {
  for (const c of calls.values()) if (c.a === uuid || c.b === uuid) return c;
  return null;
}

function validEnvelope(env) {
  if (!env || typeof env !== 'object' || Array.isArray(env)) return false;
  let size = 0;
  for (const [k, v] of Object.entries(env)) {
    if (k.length > 32) return false;
    if (typeof v === 'string') size += v.length;
    else if (typeof v === 'number' && Number.isFinite(v)) size += 16;
    else return false;
  }
  return size <= MAX_ENVELOPE_JSON;
}

// ---------------------------------------------------------------- message dispatch
function handleText(ws, m) {
  if (!m || typeof m.t !== 'string') return;
  if (m.t === 'ping') return send(ws, { t: 'pong' });
  if (m.t === 'auth') return void handleAuth(ws, m);
  if (!ws.uuid) return;
  const me = ws.uuid;
  const reply = (obj) => send(ws, { id: m.id, ...obj });

  switch (m.t) {
    case 'lookup': {
      if (!take(ws.lookupBucket)) return reply({ t: 'lookup', found: false, error: 'rate limited' });
      if (typeof m.username !== 'string' || !NAME_RE.test(m.username)) return reply({ t: 'lookup', found: false });
      const u = nameIndex().get(m.username.toLowerCase());
      // Exact-name lookup only, and never reveals online status to strangers.
      if (!u || u.uuid === me || rel(u.uuid, me) === 'blocked') return reply({ t: 'lookup', found: false });
      return reply({ t: 'lookup', found: true, user: publicUser(u) });
    }
    case 'friends':
      return reply({ t: 'friends', ...friendState(me) });

    case 'friend_request': {
      const to = m.toUuid;
      if (!UUID_RE.test(to || '') || to === me || !db.users[to]) return reply({ t: 'ok', ok: false });
      if (rel(me, to) === 'friend' || rel(me, to) === 'out') return reply({ t: 'ok', ok: true });
      if (rel(to, me) === 'blocked') return reply({ t: 'ok', ok: true }); // do not reveal blocks
      if (rel(me, to) === 'blocked') setRel(me, to, null);
      if (rel(to, me) === 'out') { // they already asked us: that is a mutual yes
        setRel(me, to, 'friend');
        setRel(to, me, 'friend');
      } else {
        setRel(me, to, 'out');
        setRel(to, me, 'in');
      }
      pushFriendsUpdate(me);
      pushFriendsUpdate(to);
      return reply({ t: 'ok', ok: true });
    }
    case 'friend_respond': {
      const from = m.fromUuid;
      if (!UUID_RE.test(from || '') || rel(me, from) !== 'in') return reply({ t: 'ok', ok: false });
      if (m.accept === true) {
        setRel(me, from, 'friend');
        setRel(from, me, 'friend');
      } else {
        setRel(me, from, null);
        setRel(from, me, null);
      }
      pushFriendsUpdate(me);
      pushFriendsUpdate(from);
      return reply({ t: 'ok', ok: true });
    }
    case 'friend_remove': {
      const other = m.uuid;
      if (!UUID_RE.test(other || '')) return reply({ t: 'ok', ok: false });
      if (rel(me, other) !== 'blocked') setRel(me, other, null);
      if (rel(other, me) !== 'blocked') setRel(other, me, null);
      pushFriendsUpdate(me);
      pushFriendsUpdate(other);
      return reply({ t: 'ok', ok: true });
    }
    case 'block': {
      const other = m.uuid;
      if (!UUID_RE.test(other || '') || other === me) return reply({ t: 'ok', ok: false });
      setRel(me, other, 'blocked');
      if (rel(other, me) !== 'blocked') setRel(other, me, null);
      pushFriendsUpdate(me);
      pushFriendsUpdate(other);
      return reply({ t: 'ok', ok: true });
    }

    case 'msg': {
      if (!take(ws.msgBucket)) return reply({ t: 'sent', ok: false, error: 'rate limited' });
      const to = m.toUuid;
      if (!UUID_RE.test(to || '') || !areFriends(me, to) || !validEnvelope(m.env)) return reply({ t: 'sent', ok: false, error: 'not allowed' });
      const q = (db.queue[to] ||= []);
      if (q.length >= MAX_QUEUE) return reply({ t: 'sent', ok: false, error: 'recipient inbox full' });
      const mid = crypto.randomBytes(12).toString('hex');
      q.push({ mid, ts: Date.now(), env: m.env });
      dirty = true;
      send(online.get(to), { t: 'msg', mid, env: m.env });
      return reply({ t: 'sent', ok: true, mid });
    }
    case 'ack': {
      if (!Array.isArray(m.ids) || m.ids.length > 200) return;
      const ids = new Set(m.ids.filter((x) => typeof x === 'string'));
      if (db.queue[me]) {
        db.queue[me] = db.queue[me].filter((q) => !ids.has(q.mid));
        if (db.queue[me].length === 0) delete db.queue[me];
        dirty = true;
      }
      return;
    }

    case 'call_offer': {
      const to = m.toUuid;
      if (!CALLID_RE.test(m.callId || '') || !UUID_RE.test(to || '') || !areFriends(me, to) || !validEnvelope(m.env)) {
        return send(ws, { t: 'call_end', callId: m.callId, reason: 'not allowed' });
      }
      if (!online.has(to)) return send(ws, { t: 'call_end', callId: m.callId, reason: 'unavailable' });
      if (calls.has(m.callId) || rooms.has(m.callId) || inAnyCall(me) || inAnyCall(to)) return send(ws, { t: 'call_end', callId: m.callId, reason: 'busy' });
      const call = { id: m.callId, a: me, b: to, active: false, media: bucket(MEDIA_BYTES_PER_SEC, MEDIA_BYTES_PER_SEC * 2) };
      call.ringTimer = setTimeout(() => endCall(call.id, 'no answer'), RING_TIMEOUT_MS);
      calls.set(call.id, call);
      return send(online.get(to), { t: 'call_offer', callId: call.id, fromUuid: me, env: m.env });
    }
    case 'call_answer': {
      const c = calls.get(m.callId);
      if (!c || c.b !== me || c.active) return;
      if (m.accept === true && validEnvelope(m.env)) {
        c.active = true;
        clearTimeout(c.ringTimer);
        return send(online.get(c.a), { t: 'call_answer', callId: c.id, env: m.env });
      }
      return endCall(c.id, 'declined', me);
    }
    case 'call_end': {
      const c = calls.get(m.callId);
      if (c && (c.a === me || c.b === me)) endCall(c.id, 'ended', me);
      return;
    }
    case 'room_create':
    case 'room_join':
    case 'room_leave':
    case 'room_key':
      return handleRoom(ws, m, me);
    default:
      return;
  }
}

function handleBinary(ws, buf) {
  if (!ws.uuid || buf.length > MAX_MEDIA_FRAME) return;
  if (buf[0] === 3) return handleGroupBinary(ws, buf);
  // 1:1: [0]=version 1, [1..17)=callId, then sequence + ciphertext (opaque to us).
  if (buf.length < 40 || buf[0] !== 1) return;
  const callId = buf.subarray(1, 17).toString('hex');
  const c = calls.get(callId);
  if (!c || !c.active || (c.a !== ws.uuid && c.b !== ws.uuid)) return;
  if (!take(c.media, buf.length)) return; // over budget: drop
  const peer = online.get(c.a === ws.uuid ? c.b : c.a);
  if (peer && peer.readyState === peer.OPEN) peer.send(buf, { binary: true });
}

// Group: [0]=3, [1..17)=callId, [17]=sender slot, [18]=key epoch, [19..23)=sequence, then ciphertext.
// The slot must be the sender's own, so one member cannot pose as another.
function handleGroupBinary(ws, buf) {
  if (buf.length < GROUP_HEADER + 17) return;
  const r = rooms.get(buf.subarray(1, 17).toString('hex'));
  if (!r || r.members.get(ws.uuid) !== buf[17]) return;
  const b = r.buckets.get(ws.uuid);
  if (!b || !take(b, buf.length)) return;
  for (const u of r.members.keys()) {
    if (u === ws.uuid) continue;
    const peer = online.get(u);
    if (peer && peer.readyState === peer.OPEN) peer.send(buf, { binary: true });
  }
}

// ---------------------------------------------------------------- server
function start() {
  load();
  const server = http.createServer((req, res) => {
    if (req.url === '/health') {
      res.writeHead(200, { 'Content-Type': 'text/plain' });
      return res.end('ok');
    }
    res.writeHead(404);
    res.end();
  });
  const wss = new WebSocketServer({ server, path: '/v1/ws', maxPayload: MAX_TEXT_FRAME });

  wss.on('connection', (ws) => {
    ws.uuid = null;
    ws.challenge = crypto.randomBytes(16).toString('hex');
    ws.msgBucket = bucket(5, 30);
    ws.lookupBucket = bucket(0.2, 10);
    ws.ctlBucket = bucket(40, 80);
    ws.alive = true;
    send(ws, { t: 'hello', v: 1, auth: AUTH_MODE, challenge: ws.challenge });
    const authTimer = setTimeout(() => { if (!ws.uuid) ws.close(4002, 'auth timeout'); }, AUTH_TIMEOUT_MS);

    ws.on('pong', () => { ws.alive = true; });
    ws.on('message', (data, isBinary) => {
      try {
        if (isBinary) return handleBinary(ws, data);
        if (!take(ws.ctlBucket)) return;
        handleText(ws, JSON.parse(data.toString('utf8')));
      } catch (e) {
        // Malformed input from a client must never take the relay down.
      }
    });
    ws.on('close', () => {
      clearTimeout(authTimer);
      if (ws.uuid && online.get(ws.uuid) === ws) {
        online.delete(ws.uuid);
        const c = callOf(ws.uuid);
        if (c) endCall(c.id, 'disconnected', ws.uuid);
        const room = roomOf(ws.uuid);
        if (room) leaveRoom(room, ws.uuid, 'disconnected', false);
        notifyFriendsPresence(ws.uuid, false);
      }
    });
    ws.on('error', () => {});
  });

  const timers = [
    setInterval(save, 2000),
    setInterval(prune, 3600 * 1000),
    setInterval(() => {
      for (const ws of wss.clients) {
        if (!ws.alive) { ws.terminate(); continue; }
        ws.alive = false;
        ws.ping();
      }
    }, 30000),
  ];

  return new Promise((resolve) => {
    server.listen(PORT, HOST, () => {
      console.log(`Handset relay listening on ${HOST}:${server.address().port} (auth: ${AUTH_MODE})`);
      resolve({
        port: server.address().port,
        stop: () => {
          timers.forEach(clearInterval);
          save();
          for (const ws of wss.clients) ws.terminate();
          wss.close();
          server.close();
        },
      });
    });
  });
}

if (require.main === module) {
  start();
} else {
  module.exports = { start };
}
