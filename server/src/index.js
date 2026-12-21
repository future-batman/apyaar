// APYAAR server: accounts, friend pairing, and nudges.
// One Durable Object ("Hub") keeps everything in a small SQLite database,
// so every action is processed one at a time and the data stays consistent.
import { DurableObject } from "cloudflare:workers";
import { sendFcm } from "./fcm.js";
import { GAMES } from "./games/engine.js";
import * as Room from "./games/room.js";
import * as Watch from "./watch.js";
import * as Chat from "./chat.js";
import { parseYouTubeInput, lookupYouTube } from "./youtube.js";

export default {
  async fetch(request, env) {
    const stub = env.HUB.get(env.HUB.idFromName("main"));
    return stub.fetch(request);
  },
};

const CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const CODE_TTL_SEC = 24 * 3600;
const DEFAULT_VIBRATION = "0,300,150,300";
const HEARTBEAT_VIBRATION = "0,120,100,120,500,120,100,120";
const HEARTBEAT_MESSAGE = "\u{1F493} Heartbeat";

const json = (data, status = 200) =>
  new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8" },
  });
const fail = (status, message) => json({ ok: false, error: message }, status);

function randomHex(bytes) {
  const a = new Uint8Array(bytes);
  crypto.getRandomValues(a);
  return [...a].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function randomCode(len) {
  const a = new Uint8Array(len);
  crypto.getRandomValues(a);
  return [...a].map((b) => CODE_ALPHABET[b % CODE_ALPHABET.length]).join("");
}
async function sha256Hex(text) {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function sameText(a, b) {
  if (a.length !== b.length) return false;
  let r = 0;
  for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return r === 0;
}
function cleanText(value, max) {
  if (typeof value !== "string") return "";
  return value.replace(/[\u0000-\u001f\u007f]/g, " ").trim().slice(0, max);
}

export class Hub extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS users (
        id TEXT PRIMARY KEY, token_hash TEXT NOT NULL, name TEXT NOT NULL,
        fcm_token TEXT, created_at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS pair_codes (
        code TEXT PRIMARY KEY, user_id TEXT NOT NULL, expires_at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS friends (
        user_id TEXT NOT NULL, friend_id TEXT NOT NULL, created_at INTEGER NOT NULL,
        PRIMARY KEY (user_id, friend_id));
      CREATE TABLE IF NOT EXISTS blocks (
        user_id TEXT NOT NULL, blocked_id TEXT NOT NULL,
        PRIMARY KEY (user_id, blocked_id));
      CREATE TABLE IF NOT EXISTS nudges (
        id INTEGER PRIMARY KEY AUTOINCREMENT, from_id TEXT NOT NULL, to_id TEXT NOT NULL,
        message TEXT NOT NULL, created_at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS presence (
        user_id TEXT PRIMARY KEY, seen INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS games (
        id TEXT PRIMARY KEY, host_id TEXT NOT NULL, guest_id TEXT NOT NULL,
        status TEXT NOT NULL, updated_at INTEGER NOT NULL, data TEXT NOT NULL);
      CREATE INDEX IF NOT EXISTS games_host ON games (host_id, updated_at);
      CREATE INDEX IF NOT EXISTS games_guest ON games (guest_id, updated_at);
      CREATE TABLE IF NOT EXISTS watch_rooms (
        room_key TEXT PRIMARY KEY, updated_at INTEGER NOT NULL, data TEXT NOT NULL);
      CREATE TABLE IF NOT EXISTS watch_chat (
        id INTEGER PRIMARY KEY AUTOINCREMENT, room_key TEXT NOT NULL, from_id TEXT NOT NULL,
        client_id TEXT NOT NULL, text TEXT NOT NULL, created_at INTEGER NOT NULL);
      CREATE INDEX IF NOT EXISTS watch_chat_room ON watch_chat (room_key, id);
      CREATE UNIQUE INDEX IF NOT EXISTS watch_chat_once ON watch_chat (room_key, from_id, client_id);
      CREATE TABLE IF NOT EXISTS rate (
        key TEXT PRIMARY KEY, count INTEGER NOT NULL, expires INTEGER NOT NULL);
    `);
  }

  // Remembers that this person's app is open right now (any request counts).
  touchPresence(userId) {
    const now = Math.floor(Date.now() / 1000);
    this.lastPresenceWrite = this.lastPresenceWrite || new Map();
    if (now - (this.lastPresenceWrite.get(userId) || 0) < 5) return;
    this.lastPresenceWrite.set(userId, now);
    this.run("INSERT OR REPLACE INTO presence (user_id, seen) VALUES (?, ?)", userId, now);
  }
  isOnline(userId) {
    const r = this.first("SELECT seen FROM presence WHERE user_id = ?", userId);
    return !!r && Math.floor(Date.now() / 1000) - r.seen <= 15;
  }

  rows(query, ...binds) { return this.sql.exec(query, ...binds).toArray(); }
  first(query, ...binds) { return this.rows(query, ...binds)[0] || null; }
  run(query, ...binds) { this.sql.exec(query, ...binds); }

  // true = allowed, false = too many requests
  allow(key, windowSec, max) {
    const now = Math.floor(Date.now() / 1000);
    const r = this.first("SELECT count, expires FROM rate WHERE key = ?", key);
    if (!r || r.expires <= now) {
      this.run("INSERT OR REPLACE INTO rate (key, count, expires) VALUES (?, 1, ?)", key, now + windowSec);
      return true;
    }
    if (r.count >= max) return false;
    this.run("UPDATE rate SET count = count + 1 WHERE key = ?", key);
    return true;
  }

  async authenticate(request) {
    const m = /^Bearer ([0-9a-f]{16})\.([0-9a-f]{48})$/.exec(request.headers.get("Authorization") || "");
    if (!m) return null;
    const user = this.first("SELECT * FROM users WHERE id = ?", m[1]);
    if (!user) return null;
    return sameText(await sha256Hex(m[2]), user.token_hash) ? user : null;
  }

  async fetch(request) {
    const url = new URL(request.url);
    const route = request.method + " " + url.pathname;
    try {
      if (route === "GET /" || route === "GET /health") {
        return json({ ok: true, service: "apyaar-server", pushConfigured: !!this.env.FIREBASE_SERVICE_ACCOUNT });
      }
      let body = {};
      if (request.method === "POST") {
        if (Number(request.headers.get("Content-Length") || 0) > 4096) return fail(413, "Request too large");
        try { body = await request.json(); } catch { body = {}; }
        if (typeof body !== "object" || body === null) body = {};
      }
      if (route === "POST /register") return this.register(request, body);

      const me = await this.authenticate(request);
      if (!me) return fail(401, "Please sign in again");
      this.touchPresence(me.id);

      switch (route) {
        case "POST /profile": return this.profile(me, body);
        case "POST /token": return this.updateToken(me, body);
        case "POST /pair/code": return this.pairCode(me);
        case "POST /pair": return this.pair(me, body);
        case "GET /friends": return this.friends(me);
        case "POST /unfriend": return this.unfriend(me, body);
        case "POST /block": return this.block(me, body);
        case "POST /unblock": return this.unblock(me, body);
        case "POST /nudge": return this.nudge(me, body);
        case "GET /history": return this.history(me);
        case "POST /game/create": return this.gameCreate(me, body);
        case "POST /game/respond": return this.gameRespond(me, body);
        case "POST /game/cancel": return this.gameCancel(me, body);
        case "POST /game/move": return this.gameMove(me, body);
        case "POST /game/leave": return this.gameLeave(me, body);
        case "GET /game/state": return this.gameState(me, url);
        case "GET /game/list": return this.gameList(me);
        case "GET /watch/state": return this.watchState(me, url);
        case "POST /watch/event": return this.watchEvent(me, body);
        case "GET /watch/queue": return this.watchQueue(me, url);
        case "GET /watch/chat": return this.watchChatGet(me, url);
        case "POST /watch/chat": return this.watchChatPost(me, body);
        case "DELETE /me": return this.deleteMe(me);
        default: return fail(404, "Not found");
      }
    } catch (e) {
      console.log("Server error", String(e && e.stack || e));
      return fail(500, "Something went wrong on the server");
    }
  }

  async register(request, body) {
    const ip = request.headers.get("CF-Connecting-IP") || "unknown";
    if (!this.allow("reg:" + ip, 3600, 10)) return fail(429, "Too many sign-ups from this network. Try later.");
    const now = Math.floor(Date.now() / 1000);
    this.run("DELETE FROM rate WHERE expires < ?", now);
    this.run("DELETE FROM pair_codes WHERE expires_at < ?", now);
    const name = cleanText(body.name, 30) || "Partner";
    const fcmToken = cleanText(body.fcmToken, 500) || null;
    const id = randomHex(8);
    const secret = randomHex(24);
    this.run("INSERT INTO users (id, token_hash, name, fcm_token, created_at) VALUES (?, ?, ?, ?, ?)",
      id, await sha256Hex(secret), name, fcmToken, now);
    return json({ ok: true, userId: id, authToken: id + "." + secret, name });
  }

  profile(me, body) {
    const name = cleanText(body.name, 30);
    if (!name) return fail(400, "Please enter a name");
    this.run("UPDATE users SET name = ? WHERE id = ?", name, me.id);
    return json({ ok: true, name });
  }

  updateToken(me, body) {
    const t = cleanText(body.fcmToken, 500);
    if (!t) return fail(400, "Missing token");
    this.run("UPDATE users SET fcm_token = ? WHERE id = ?", t, me.id);
    return json({ ok: true });
  }

  pairCode(me) {
    if (!this.allow("code:" + me.id, 3600, 10)) return fail(429, "Too many codes. Try again later.");
    this.run("DELETE FROM pair_codes WHERE user_id = ?", me.id);
    const expiresAt = Math.floor(Date.now() / 1000) + CODE_TTL_SEC;
    for (let i = 0; i < 5; i++) {
      const code = randomCode(6);
      if (this.first("SELECT code FROM pair_codes WHERE code = ?", code)) continue;
      this.run("INSERT INTO pair_codes (code, user_id, expires_at) VALUES (?, ?, ?)", code, me.id, expiresAt);
      return json({ ok: true, code, expiresAt });
    }
    return fail(500, "Could not make a code. Try again.");
  }

  async pair(me, body) {
    if (!this.allow("pair:" + me.id, 3600, 10)) return fail(429, "Too many tries. Try again later.");
    const code = cleanText(body.code, 12).toUpperCase().replace(/[^A-Z0-9]/g, "");
    const bad = fail(404, "That code is not valid or has expired");
    if (code.length !== 6) return bad;
    const row = this.first("SELECT * FROM pair_codes WHERE code = ?", code);
    const now = Math.floor(Date.now() / 1000);
    if (!row || row.expires_at < now) return bad;
    if (row.user_id === me.id) return fail(400, "That is your own code. Share it with your partner.");
    const other = this.first("SELECT id, name, fcm_token FROM users WHERE id = ?", row.user_id);
    if (!other) return bad;
    const blocked = this.first(
      "SELECT 1 AS x FROM blocks WHERE (user_id = ? AND blocked_id = ?) OR (user_id = ? AND blocked_id = ?)",
      me.id, other.id, other.id, me.id);
    if (blocked) return bad;
    this.run("INSERT OR IGNORE INTO friends (user_id, friend_id, created_at) VALUES (?, ?, ?)", me.id, other.id, now);
    this.run("INSERT OR IGNORE INTO friends (user_id, friend_id, created_at) VALUES (?, ?, ?)", other.id, me.id, now);
    this.run("DELETE FROM pair_codes WHERE code = ?", code);
    if (other.fcm_token) {
      const r = await sendFcm(this.env, other.fcm_token, { type: "paired", fromId: me.id, fromName: me.name });
      if (r.gone) this.run("UPDATE users SET fcm_token = NULL WHERE id = ?", other.id);
    }
    return json({ ok: true, friend: { id: other.id, name: other.name } });
  }

  friends(me) {
    const list = this.rows(
      `SELECT u.id, u.name FROM friends f JOIN users u ON u.id = f.friend_id
       WHERE f.user_id = ? ORDER BY u.name COLLATE NOCASE`, me.id);
    const blocked = this.rows(
      `SELECT u.id, u.name FROM blocks b JOIN users u ON u.id = b.blocked_id
       WHERE b.user_id = ? ORDER BY u.name COLLATE NOCASE`, me.id);
    return json({ ok: true, me: { id: me.id, name: me.name }, friends: list, blocked });
  }

  unfriend(me, body) {
    const fid = cleanText(body.friendId, 32);
    this.run("DELETE FROM friends WHERE (user_id = ? AND friend_id = ?) OR (user_id = ? AND friend_id = ?)",
      me.id, fid, fid, me.id);
    this.run("DELETE FROM watch_rooms WHERE room_key = ?", Watch.keyFor(me.id, fid));
    this.run("DELETE FROM watch_chat WHERE room_key = ?", Watch.keyFor(me.id, fid));
    return json({ ok: true });
  }

  block(me, body) {
    const uid = cleanText(body.userId, 32);
    if (!uid || uid === me.id) return fail(400, "Cannot block that user");
    if (!this.first("SELECT id FROM users WHERE id = ?", uid)) return fail(404, "User not found");
    this.run("INSERT OR IGNORE INTO blocks (user_id, blocked_id) VALUES (?, ?)", me.id, uid);
    this.run("DELETE FROM friends WHERE (user_id = ? AND friend_id = ?) OR (user_id = ? AND friend_id = ?)",
      me.id, uid, uid, me.id);
    this.run("DELETE FROM watch_rooms WHERE room_key = ?", Watch.keyFor(me.id, uid));
    this.run("DELETE FROM watch_chat WHERE room_key = ?", Watch.keyFor(me.id, uid));
    return json({ ok: true });
  }

  unblock(me, body) {
    this.run("DELETE FROM blocks WHERE user_id = ? AND blocked_id = ?", me.id, cleanText(body.userId, 32));
    return json({ ok: true });
  }

  async nudge(me, body) {
    // kind "heartbeat" is the heart button at the top of the app: no message to write, its own
    // (stricter, shorter) limit, and the phone only keeps it for a few minutes if it is switched off.
    const isHeartbeat = body.kind === "heartbeat";
    if (isHeartbeat) {
      if (!this.allow("heart:" + me.id, 60, 12)) return fail(429, "Give your partner a moment to feel that one");
    } else if (!this.allow("nudge:" + me.id, 600, 20)) {
      return fail(429, "Slow down - too many nudges. Try again in a few minutes.");
    }
    const toId = cleanText(body.toId, 32);
    const message = cleanText(body.message, 100) || (isHeartbeat ? HEARTBEAT_MESSAGE : "");
    if (!message) return fail(400, "Please choose or write a message");
    const friend = this.first(
      `SELECT u.id, u.name, u.fcm_token FROM friends f JOIN users u ON u.id = f.friend_id
       WHERE f.user_id = ? AND f.friend_id = ?`, me.id, toId);
    if (!friend) return fail(403, "You can only nudge your partner");
    let vibration = isHeartbeat ? HEARTBEAT_VIBRATION : DEFAULT_VIBRATION;
    if (Array.isArray(body.vibration) && body.vibration.length >= 1 && body.vibration.length <= 8) {
      const v = body.vibration.map((n) => Math.round(Number(n)));
      if (v.every((n) => Number.isFinite(n) && n >= 0 && n <= 2000)) vibration = v.join(",");
    }
    const now = Math.floor(Date.now() / 1000);
    this.run("INSERT INTO nudges (from_id, to_id, message, created_at) VALUES (?, ?, ?, ?)", me.id, friend.id, message, now);
    this.run(`DELETE FROM nudges WHERE id IN (SELECT id FROM nudges WHERE from_id = ? OR to_id = ?
              ORDER BY id DESC LIMIT -1 OFFSET 200)`, me.id, me.id);
    if (!friend.fcm_token) return json({ ok: true, delivered: false, reason: "Your partner has not opened APYAAR with notifications on yet" });
    const r = await sendFcm(this.env, friend.fcm_token, {
      type: "nudge", fromId: me.id, fromName: me.name, message, vibration, ts: String(now),
      nid: crypto.randomUUID().slice(0, 16), // lets the receiving phone ignore a repeat delivery
    }, isHeartbeat ? { ttlSec: 600 } : {});
    if (r.gone) this.run("UPDATE users SET fcm_token = NULL WHERE id = ?", friend.id);
    return json({ ok: true, delivered: r.ok, reason: r.ok ? undefined : "Could not reach your partner's phone right now" });
  }

  history(me) {
    const list = this.rows(
      `SELECT n.id, n.from_id, n.to_id, n.message, n.created_at, fu.name AS from_name, tu.name AS to_name
       FROM nudges n LEFT JOIN users fu ON fu.id = n.from_id LEFT JOIN users tu ON tu.id = n.to_id
       WHERE n.from_id = ? OR n.to_id = ? ORDER BY n.id DESC LIMIT 50`, me.id, me.id);
    return json({
      ok: true,
      history: list.map((n) => ({
        id: n.id, message: n.message, createdAt: n.created_at,
        direction: n.from_id === me.id ? "sent" : "received",
        otherName: (n.from_id === me.id ? n.to_name : n.from_name) || "Deleted user",
      })),
    });
  }

  // ---- Games -------------------------------------------------------------------------

  loadRoom(id) {
    const row = this.first("SELECT data FROM games WHERE id = ?", id);
    if (!row) return null;
    try { return JSON.parse(row.data); } catch { return null; }
  }
  saveRoom(room) {
    this.run(
      `INSERT OR REPLACE INTO games (id, host_id, guest_id, status, updated_at, data) VALUES (?, ?, ?, ?, ?, ?)`,
      room.id, room.hostId, room.guestId, room.status, room.updatedAt, JSON.stringify(room));
  }
  namesFor(room) {
    const names = {};
    for (const id of [room.hostId, room.guestId]) {
      const u = this.first("SELECT name FROM users WHERE id = ?", id);
      if (u) names[id] = u.name;
    }
    return names;
  }
  // The room, only if this user is one of its two players. Applies expiry.
  roomFor(me, id) {
    const room = this.loadRoom(cleanText(id, 40));
    if (!room || !Room.isMember(room, me.id)) return null;
    const now = Math.floor(Date.now() / 1000);
    if (Room.expire(room, now)) this.saveRoom(room);
    return room;
  }
  roomJson(room, me) {
    const now = Math.floor(Date.now() / 1000);
    return Room.view(room, me.id, now, this.namesFor(room));
  }
  async pushTo(userId, data) {
    const u = this.first("SELECT id, fcm_token FROM users WHERE id = ?", userId);
    if (!u || !u.fcm_token) return;
    const r = await sendFcm(this.env, u.fcm_token, data);
    if (r.gone) this.run("UPDATE users SET fcm_token = NULL WHERE id = ?", u.id);
  }

  async gameCreate(me, body) {
    if (!this.allow("gcreate:" + me.id, 3600, 30)) return fail(429, "Too many game invitations. Try again later.");
    const game = cleanText(body.game, 30);
    if (!GAMES[game]) return fail(400, "Unknown game");
    const friendId = cleanText(body.friendId, 32);
    const friend = this.first(
      `SELECT u.id, u.name FROM friends f JOIN users u ON u.id = f.friend_id
       WHERE f.user_id = ? AND f.friend_id = ?`, me.id, friendId);
    if (!friend) return fail(403, "You can only play with your partner");
    const now = Math.floor(Date.now() / 1000);
    // Rematch: if this phone is rematching a finished game, remember it so the other phone follows.
    let rematchOf = null;
    const oldId = cleanText(body.rematchOf, 40);
    if (oldId) {
      const old = this.roomFor(me, oldId);
      if (old && old.game === game && Room.isMember(old, friend.id) && !Room.isOpen(old)) {
        // Your partner already pressed Rematch: join that game instead of making a second one.
        const existing = old.nextRoomId ? this.roomFor(me, old.nextRoomId) : null;
        if (existing && Room.isOpen(existing)) return json({ ok: true, room: this.roomJson(existing, me) });
        rematchOf = old;
      }
    }
    // One open invitation per pair and game: cancel older ones.
    for (const r of this.rows("SELECT id FROM games WHERE status = 'invited' AND host_id = ? AND guest_id = ?", me.id, friend.id)) {
      const old = this.loadRoom(r.id);
      if (old && old.game === game && Room.cancel(old, me.id, now).room) this.saveRoom(old);
    }
    const made = Room.newRoom({ id: randomHex(8), game, hostId: me.id, guestId: friend.id, options: body.options, now });
    if (made.error) return fail(400, made.error);
    // If your partner has the app open, a casual game starts on both phones without asking.
    const autoStarted = GAMES[game].autoAccept === true && this.isOnline(friend.id);
    if (autoStarted) Room.respond(made.room, friend.id, true, now);
    this.saveRoom(made.room);
    if (rematchOf) {
      Room.linkRematch(rematchOf, made.room.id, now);
      this.saveRoom(rematchOf);
    }
    this.run(`DELETE FROM games WHERE id IN (SELECT id FROM games WHERE (host_id = ? OR guest_id = ?)
              AND status NOT IN ('invited','active') ORDER BY updated_at DESC LIMIT -1 OFFSET 50)`, me.id, me.id);
    if (!autoStarted) await this.pushTo(friend.id, {
      type: "game_invite", roomId: made.room.id, game, title: GAMES[game].title, fromId: me.id, fromName: me.name,
    });
    return json({ ok: true, room: this.roomJson(made.room, me) });
  }

  async gameRespond(me, body) {
    const room = this.roomFor(me, body.roomId);
    if (!room) return fail(404, "Game not found");
    const now = Math.floor(Date.now() / 1000);
    const res = Room.respond(room, me.id, body.accept === true, now);
    if (res.error) return fail(res.status, res.error);
    this.saveRoom(room);
    await this.pushTo(room.hostId, {
      type: "game_response", roomId: room.id, title: GAMES[room.game].title,
      accepted: body.accept === true ? "1" : "0", fromName: me.name,
    });
    return json({ ok: true, room: this.roomJson(room, me) });
  }

  gameCancel(me, body) {
    const room = this.roomFor(me, body.roomId);
    if (!room) return fail(404, "Game not found");
    const res = Room.cancel(room, me.id, Math.floor(Date.now() / 1000));
    if (res.error) return fail(res.status, res.error);
    this.saveRoom(room);
    return json({ ok: true, room: this.roomJson(room, me) });
  }

  async gameMove(me, body) {
    if (!this.allow("gmove:" + me.id, 60, 120)) return fail(429, "Slow down a little");
    const room = this.roomFor(me, body.roomId);
    if (!room) return fail(404, "Game not found");
    const now = Math.floor(Date.now() / 1000);
    const res = Room.move(room, me.id, body.moveId, body.baseVersion, body.move, now);
    if (res.error) {
      // A stale move gets the latest game so the app can catch up at once.
      return json({ ok: false, error: res.error, stale: !!res.stale, room: res.stale ? this.roomJson(room, me) : undefined }, res.status);
    }
    if (!res.duplicate) {
      this.saveRoom(room);
      const waiting = room.status === "active" ? GAMES[room.game].waitingOn(room.state) : null;
      const opp = Room.opponentOf(room, me.id);
      // Tell the other player it is their turn, unless they are looking at the game right now.
      if (waiting === opp && !Room.peerOnline(room, me.id, now)) {
        await this.pushTo(opp, {
          type: "game_turn", roomId: room.id, title: GAMES[room.game].title, fromName: me.name,
        });
      }
    }
    return json({ ok: true, room: this.roomJson(room, me) });
  }

  async gameLeave(me, body) {
    const room = this.roomFor(me, body.roomId);
    if (!room) return fail(404, "Game not found");
    const res = Room.leave(room, me.id, Math.floor(Date.now() / 1000));
    if (res.error) return fail(res.status, res.error);
    this.saveRoom(room);
    await this.pushTo(Room.opponentOf(room, me.id), {
      type: "game_left", roomId: room.id, title: GAMES[room.game].title, fromName: me.name,
    });
    return json({ ok: true, room: this.roomJson(room, me) });
  }

  gameState(me, url) {
    const room = this.roomFor(me, url.searchParams.get("room"));
    if (!room) return fail(404, "Game not found");
    const now = Math.floor(Date.now() / 1000);
    if (Room.touch(room, me.id, now)) this.saveRoom(room);
    const since = Number(url.searchParams.get("since") || 0);
    if (since === room.version) {
      // Nothing new: keep the answer tiny.
      return json({ ok: true, unchanged: true, version: room.version, peerOnline: Room.peerOnline(room, me.id, now) });
    }
    return json({ ok: true, room: this.roomJson(room, me) });
  }

  gameList(me) {
    const now = Math.floor(Date.now() / 1000);
    const rows = this.rows(
      "SELECT id FROM games WHERE host_id = ? OR guest_id = ? ORDER BY updated_at DESC LIMIT 40", me.id, me.id);
    const rooms = [];
    for (const r of rows) {
      const room = this.loadRoom(r.id);
      if (!room) continue;
      if (Room.expire(room, now)) this.saveRoom(room);
      rooms.push(Room.view(room, me.id, now, this.namesFor(room)));
    }
    return json({ ok: true, rooms });
  }

  // ---- Watch together ----------------------------------------------------------------
  // One shared room for each pair of partners. Times are in milliseconds.

  partnerFor(me, partnerId) {
    return this.first(
      `SELECT u.id, u.name FROM friends f JOIN users u ON u.id = f.friend_id
       WHERE f.user_id = ? AND f.friend_id = ?`, me.id, cleanText(partnerId, 32));
  }
  loadWatch(key, now) {
    const row = this.first("SELECT data FROM watch_rooms WHERE room_key = ?", key);
    if (row) { try { return Watch.normalize(JSON.parse(row.data)); } catch { /* start fresh below */ } }
    return Watch.newWatch(key, now);
  }
  saveWatch(w, now) {
    this.run("INSERT OR REPLACE INTO watch_rooms (room_key, updated_at, data) VALUES (?, ?, ?)",
      w.key, now, JSON.stringify(w));
  }
  chatLatest(key) {
    const r = this.first("SELECT MAX(id) AS m FROM watch_chat WHERE room_key = ?", key);
    return (r && r.m) || 0;
  }
  // A phone's copy of the queue is only re-sent when its queueVersion (?qv=) is out of date.
  knownQueueVersion(url) {
    const raw = url.searchParams.get("qv");
    if (raw === null || raw === "") return undefined;
    const n = Number(raw);
    return Number.isFinite(n) ? n : undefined;
  }

  // Asked about once a second by each phone: "what is the room doing?" Also says "I am here".
  watchState(me, url) {
    const partner = this.partnerFor(me, url.searchParams.get("partner"));
    if (!partner) return fail(403, "You can only watch with your partner");
    const now = Date.now();
    const key = Watch.keyFor(me.id, partner.id);
    const w = this.loadWatch(key, now);
    const changed = Watch.heartbeat(w, me.id, {
      fileName: url.searchParams.get("file"), fileSize: url.searchParams.get("size"),
    }, now);
    if (changed) this.saveWatch(w, now);
    return json({
      ok: true,
      ...Watch.view(w, me.id, partner.id, now, { knownQueueVersion: this.knownQueueVersion(url) }),
      chatLatest: this.chatLatest(key),
    });
  }

  watchQueue(me, url) {
    const partner = this.partnerFor(me, url.searchParams.get("partner"));
    if (!partner) return fail(403, "You can only watch with your partner");
    const now = Date.now();
    const w = this.loadWatch(Watch.keyFor(me.id, partner.id), now);
    const v = Watch.view(w, me.id, partner.id, now);
    return json({ ok: true, queueVersion: v.queueVersion, queue: v.queue, upNext: v.upNext, autoplay: v.autoplay });
  }

  async watchEvent(me, body) {
    if (!this.allow("wevent:" + me.id, 60, 90)) return fail(429, "Slow down a little");
    const partner = this.partnerFor(me, body.partnerId);
    if (!partner) return fail(403, "You can only watch with your partner");
    const ev = { ...body };
    // Never trust a title, link or thumbnail from the phone: for YouTube the server checks the
    // link itself and asks YouTube whether the video can be embedded. This is done BEFORE the room
    // is loaded, because waiting for the network lets another request change the room meanwhile.
    delete ev.thumb;
    const isYoutube = ev.type === "yt_play" || (ev.type === "queue_add" && ev.source === "youtube");
    if (isYoutube) {
      const id = parseYouTubeInput(ev.videoId || ev.url || "");
      if (!id) return fail(400, "That is not a valid YouTube video link");
      if (!this.allow("wlookup:" + me.id, 60, 20)) return fail(429, "Slow down a little");
      const info = await lookupYouTube(id);
      if (!info.ok && !info.unknown) return fail(422, info.reason);
      ev.source = "youtube";
      ev.videoId = id;
      ev.title = info.ok ? info.title : "YouTube video";
    } else if (ev.type !== "meta") {
      delete ev.title;
    }
    const now = Date.now();
    const w = this.loadWatch(Watch.keyFor(me.id, partner.id), now);
    const res = Watch.applyEvent(w, me.id, ev, now);
    if (res.error) return fail(400, res.error);
    if (!res.noop) this.saveWatch(w, now);
    return json({ ok: true, noop: res.noop === true, ...Watch.view(w, me.id, partner.id, now) });
  }

  // ---- Watch room chat ---------------------------------------------------------------
  // Only the two partners can read or write. The sender is always the signed-in user, never
  // something the phone claims. Every message carries a random clientId so a retry after a bad
  // connection can never post it twice.

  chatRows(rows, me) {
    return rows.map((r) => ({
      id: r.id, fromId: r.from_id, clientId: r.client_id, mine: r.from_id === me.id, text: r.text, createdAt: r.created_at,
    }));
  }

  watchChatGet(me, url) {
    const partner = this.partnerFor(me, url.searchParams.get("partner"));
    if (!partner) return fail(403, "You can only chat with your partner");
    const key = Watch.keyFor(me.id, partner.id);
    const after = Math.max(0, Math.floor(Number(url.searchParams.get("after")) || 0));
    let rows;
    if (after > 0) {
      rows = this.rows(
        `SELECT id, from_id, client_id, text, created_at FROM watch_chat WHERE room_key = ? AND id > ?
         ORDER BY id ASC LIMIT ?`, key, after, Chat.CHAT_PAGE_MAX);
    } else {
      rows = this.rows(
        `SELECT id, from_id, client_id, text, created_at FROM watch_chat WHERE room_key = ?
         ORDER BY id DESC LIMIT ?`, key, Chat.CHAT_FIRST_PAGE).reverse();
    }
    return json({ ok: true, messages: this.chatRows(rows, me), latestId: this.chatLatest(key) });
  }

  watchChatPost(me, body) {
    if (!this.allow("wchat:" + me.id, 60, 40)) return fail(429, "You are sending messages too fast");
    const partner = this.partnerFor(me, body.partnerId);
    if (!partner) return fail(403, "You can only chat with your partner");
    if (!Chat.validClientId(body.clientId)) return fail(400, "Invalid message");
    const text = Chat.cleanChat(body.text);
    if (!text) return fail(400, "Write a message first");
    const key = Watch.keyFor(me.id, partner.id);
    const before = this.first(
      "SELECT id, from_id, client_id, text, created_at FROM watch_chat WHERE room_key = ? AND from_id = ? AND client_id = ?",
      key, me.id, body.clientId);
    if (before) return json({ ok: true, duplicate: true, message: this.chatRows([before], me)[0] });
    const now = Date.now();
    this.run("INSERT INTO watch_chat (room_key, from_id, client_id, text, created_at) VALUES (?, ?, ?, ?, ?)",
      key, me.id, body.clientId, text, now);
    const saved = this.first(
      "SELECT id, from_id, client_id, text, created_at FROM watch_chat WHERE room_key = ? AND from_id = ? AND client_id = ?",
      key, me.id, body.clientId);
    // Keep the latest CHAT_KEEP messages for this room.
    this.run(
      `DELETE FROM watch_chat WHERE room_key = ? AND id <= COALESCE(
         (SELECT id FROM watch_chat WHERE room_key = ? ORDER BY id DESC LIMIT 1 OFFSET ?), 0)`,
      key, key, Chat.CHAT_KEEP);
    return json({ ok: true, message: this.chatRows([saved], me)[0] });
  }

  deleteMe(me) {
    this.run("DELETE FROM games WHERE host_id = ? OR guest_id = ?", me.id, me.id);
    this.run("DELETE FROM presence WHERE user_id = ?", me.id);
    this.run("DELETE FROM watch_rooms WHERE room_key LIKE ?", "%" + me.id + "%");
    this.run("DELETE FROM watch_chat WHERE room_key LIKE ?", "%" + me.id + "%");
    this.run("DELETE FROM friends WHERE user_id = ? OR friend_id = ?", me.id, me.id);
    this.run("DELETE FROM blocks WHERE user_id = ? OR blocked_id = ?", me.id, me.id);
    this.run("DELETE FROM pair_codes WHERE user_id = ?", me.id);
    this.run("DELETE FROM nudges WHERE from_id = ? OR to_id = ?", me.id, me.id);
    this.run("DELETE FROM users WHERE id = ?", me.id);
    return json({ ok: true });
  }
}
