// APYAAR server: accounts, friend pairing, and nudges.
// One Durable Object ("Hub") keeps everything in a small SQLite database,
// so every action is processed one at a time and the data stays consistent.
import { DurableObject } from "cloudflare:workers";
import { sendFcm } from "./fcm.js";

export default {
  async fetch(request, env) {
    const stub = env.HUB.get(env.HUB.idFromName("main"));
    return stub.fetch(request);
  },
};

const CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const CODE_TTL_SEC = 24 * 3600;
const DEFAULT_VIBRATION = "0,300,150,300";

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
      CREATE TABLE IF NOT EXISTS rate (
        key TEXT PRIMARY KEY, count INTEGER NOT NULL, expires INTEGER NOT NULL);
    `);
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
    const name = cleanText(body.name, 30) || "Friend";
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
    if (row.user_id === me.id) return fail(400, "That is your own code. Share it with a friend.");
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
    return json({ ok: true });
  }

  block(me, body) {
    const uid = cleanText(body.userId, 32);
    if (!uid || uid === me.id) return fail(400, "Cannot block that user");
    if (!this.first("SELECT id FROM users WHERE id = ?", uid)) return fail(404, "User not found");
    this.run("INSERT OR IGNORE INTO blocks (user_id, blocked_id) VALUES (?, ?)", me.id, uid);
    this.run("DELETE FROM friends WHERE (user_id = ? AND friend_id = ?) OR (user_id = ? AND friend_id = ?)",
      me.id, uid, uid, me.id);
    return json({ ok: true });
  }

  unblock(me, body) {
    this.run("DELETE FROM blocks WHERE user_id = ? AND blocked_id = ?", me.id, cleanText(body.userId, 32));
    return json({ ok: true });
  }

  async nudge(me, body) {
    if (!this.allow("nudge:" + me.id, 600, 20)) return fail(429, "Slow down - too many nudges. Try again in a few minutes.");
    const toId = cleanText(body.toId, 32);
    const message = cleanText(body.message, 100);
    if (!message) return fail(400, "Please choose or write a message");
    const friend = this.first(
      `SELECT u.id, u.name, u.fcm_token FROM friends f JOIN users u ON u.id = f.friend_id
       WHERE f.user_id = ? AND f.friend_id = ?`, me.id, toId);
    if (!friend) return fail(403, "You can only nudge your friends");
    let vibration = DEFAULT_VIBRATION;
    if (Array.isArray(body.vibration) && body.vibration.length >= 1 && body.vibration.length <= 8) {
      const v = body.vibration.map((n) => Math.round(Number(n)));
      if (v.every((n) => Number.isFinite(n) && n >= 0 && n <= 2000)) vibration = v.join(",");
    }
    const now = Math.floor(Date.now() / 1000);
    this.run("INSERT INTO nudges (from_id, to_id, message, created_at) VALUES (?, ?, ?, ?)", me.id, friend.id, message, now);
    this.run(`DELETE FROM nudges WHERE id IN (SELECT id FROM nudges WHERE from_id = ? OR to_id = ?
              ORDER BY id DESC LIMIT -1 OFFSET 200)`, me.id, me.id);
    if (!friend.fcm_token) return json({ ok: true, delivered: false, reason: "Your friend has not opened APYAAR with notifications on yet" });
    const r = await sendFcm(this.env, friend.fcm_token, {
      type: "nudge", fromId: me.id, fromName: me.name, message, vibration, ts: String(now),
    });
    if (r.gone) this.run("UPDATE users SET fcm_token = NULL WHERE id = ?", friend.id);
    return json({ ok: true, delivered: r.ok, reason: r.ok ? undefined : "Could not reach your friend's phone right now" });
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

  deleteMe(me) {
    this.run("DELETE FROM friends WHERE user_id = ? OR friend_id = ?", me.id, me.id);
    this.run("DELETE FROM blocks WHERE user_id = ? OR blocked_id = ?", me.id, me.id);
    this.run("DELETE FROM pair_codes WHERE user_id = ?", me.id);
    this.run("DELETE FROM nudges WHERE from_id = ? OR to_id = ?", me.id, me.id);
    this.run("DELETE FROM users WHERE id = ?", me.id);
    return json({ ok: true });
  }
}
