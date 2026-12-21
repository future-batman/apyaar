// End-to-end tests of the REAL server code (src/index.js) running on a real SQLite database,
// with the Cloudflare pieces stubbed. Two paired partners (A, B) and one outsider (C).
import { register } from "node:module";
import { test, before } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";

register("./helpers/cf-hooks.mjs", import.meta.url);
const { Hub } = await import("../src/index.js");

// A tiny stand-in for Cloudflare's SQL storage.
function makeCtx(db) {
  return {
    storage: {
      sql: {
        exec(query, ...binds) {
          if (/^\s*(SELECT|WITH)/i.test(query)) {
            const st = db.prepare(query);
            return { toArray: () => st.all(...binds) };
          }
          if (binds.length === 0) db.exec(query); else db.prepare(query).run(...binds);
          return { toArray: () => [] };
        },
      },
    },
  };
}

// YouTube's oEmbed answers, faked.
const realFetch = globalThis.fetch;
globalThis.fetch = async (url) => {
  const u = String(url);
  if (!u.includes("youtube.com/oembed")) throw new Error("unexpected network call: " + u);
  const id = decodeURIComponent(u).match(/v=([^&]+)/)[1];
  const status = id === "privateVid1" ? 401 : id === "missingVid1" ? 404 : id === "downVideo11" ? 503 : 200;
  return { status, ok: status === 200, json: async () => ({ title: "Title of " + id }) };
};

const db = new DatabaseSync(":memory:");
const hub = new Hub(makeCtx(db), { FCM_DRY_RUN: "1" });

let fakeIp = 0;
async function call(method, path, token, body) {
  // every test account signs up from its own fake network address, so the sign-up limit
  // (10 per hour per address) does not get in the way of the tests
  const headers = { "Content-Type": "application/json", "CF-Connecting-IP": "10.0.0." + (path === "/register" ? ++fakeIp : 0) };
  if (token) headers.Authorization = "Bearer " + token;
  const res = await hub.fetch(new Request("https://x.test" + path, {
    method, headers, body: body === undefined ? undefined : JSON.stringify(body),
  }));
  return { status: res.status, ...(await res.json()) };
}

let A, B, C;
async function signUp(name, fcmToken) {
  const r = await call("POST", "/register", null, { name, fcmToken });
  assert.equal(r.status, 200);
  return { id: r.userId, token: r.authToken };
}
const V1 = "aaaaaaaaaaa", V2 = "bbbbbbbbbbb", V3 = "ccccccccccc";
const ev = (u, partner, body) => call("POST", "/watch/event", u.token, { partnerId: partner.id, ...body });
const state = (u, partner, qs = "") => call("GET", "/watch/state?partner=" + partner.id + qs, u.token);

before(async () => {
  A = await signUp("Asha", "fcm-token-A");
  B = await signUp("Bilal"); // has no notification address yet
  C = await signUp("Chris");
  const code = await call("POST", "/pair/code", A.token);
  const paired = await call("POST", "/pair", B.token, { code: code.code });
  assert.equal(paired.status, 200);
});

// ---------------------------------------------------------------- security

test("nothing in the watch room works without signing in", async () => {
  for (const [m, p] of [["GET", "/watch/state?partner=x"], ["GET", "/watch/queue?partner=x"],
    ["GET", "/watch/chat?partner=x"], ["POST", "/watch/chat"], ["POST", "/watch/event"]]) {
    const r = await call(m, p, null, m === "POST" ? {} : undefined);
    assert.equal(r.status, 401, m + " " + p);
  }
  assert.equal((await call("GET", "/watch/chat?partner=" + A.id, "0123456789abcdef.bad")).status, 401);
});

test("someone who is not the partner cannot see or change the room, queue or chat", async () => {
  assert.equal((await state(C, A)).status, 403);
  assert.equal((await call("GET", "/watch/queue?partner=" + A.id, C.token)).status, 403);
  assert.equal((await call("GET", "/watch/chat?partner=" + A.id, C.token)).status, 403);
  assert.equal((await call("POST", "/watch/chat", C.token, { partnerId: A.id, text: "hi", clientId: "client-0001" })).status, 403);
  assert.equal((await ev(C, A, { type: "queue_add", source: "youtube", videoId: V1 })).status, 403);
  assert.equal((await ev(C, B, { type: "queue_clear" })).status, 403);
  // and A cannot pretend to be someone else: the sender is always the signed-in user
  await call("POST", "/watch/chat", A.token, { partnerId: B.id, text: "mine", clientId: "client-spoof", fromId: C.id });
  const msgs = (await call("GET", "/watch/chat?partner=" + A.id, B.token)).messages;
  assert.equal(msgs.find((m) => m.text === "mine").fromId, A.id);
});

// ---------------------------------------------------------------- YouTube + queue

test("adding YouTube links: links are parsed, titles come from the server's check, bad ones are refused", async () => {
  const bad = await ev(A, B, { type: "queue_add", source: "youtube", url: "https://evil.com/watch?v=" + V1 });
  assert.equal(bad.status, 400);
  const priv = await ev(A, B, { type: "queue_add", source: "youtube", videoId: "privateVid1" });
  assert.equal(priv.status, 422);
  assert.match(priv.error, /private|allow/i);
  const gone = await ev(A, B, { type: "queue_add", source: "youtube", videoId: "missingVid1" });
  assert.equal(gone.status, 422);

  // first video: straight into the room; a lie about the title from the phone is ignored
  const r1 = await ev(A, B, { type: "queue_add", source: "youtube", url: "https://youtu.be/" + V1 + "?si=x", title: "FAKE TITLE" });
  assert.equal(r1.status, 200);
  assert.equal(r1.videoId, V1);
  assert.equal(r1.title, "Title of " + V1);
  assert.equal(r1.playing, false);

  await ev(B, A, { type: "queue_add", source: "youtube", url: "https://www.youtube.com/shorts/" + V2 });
  await ev(A, B, { type: "queue_add", source: "youtube", videoId: V3 });
  // YouTube's check is down: the video is still accepted, with a generic title
  const unk = await ev(A, B, { type: "queue_add", source: "youtube", videoId: "downVideo11" });
  assert.equal(unk.status, 200);
  assert.equal(unk.queue.at(-1).title, "YouTube video");
});

test("both partners see the same queue and only get it again when it changed", async () => {
  const a = await state(A, B);
  const b = await state(B, A);
  assert.deepEqual(a.queue.map((q) => q.videoId), [V2, V3, "downVideo11"]);
  assert.deepEqual(b.queue, a.queue);
  assert.equal(a.queue[0].addedBy, B.id);
  assert.equal(a.queue[0].thumb, "https://i.ytimg.com/vi/" + V2 + "/mqdefault.jpg");
  const same = await state(A, B, "&qv=" + a.queueVersion);
  assert.equal(same.queue, undefined);
  const stale = await state(A, B, "&qv=" + (a.queueVersion - 1));
  assert.ok(stale.queue);
  const q = await call("GET", "/watch/queue?partner=" + B.id, A.token);
  assert.equal(q.queue.length, 3);
});

test("reorder, remove and play-now are shared", async () => {
  let s = await state(A, B);
  const last = s.queue[2].id;
  await ev(B, A, { type: "queue_move", itemId: last, toIndex: 0 });
  s = await state(A, B);
  assert.equal(s.queue[0].id, last);
  await ev(A, B, { type: "queue_remove", itemId: last });
  s = await state(B, A);
  assert.deepEqual(s.queue.map((q) => q.videoId), [V2, V3]);
  const r = await ev(B, A, { type: "queue_play", itemId: s.queue[1].id });
  assert.equal(r.videoId, V3);
  assert.equal(r.playing, true);
  assert.equal((await state(A, B)).videoId, V3);
});

test("the end of a video advances the queue once, even when both phones report it at once", async () => {
  await ev(A, B, { type: "queue_add", source: "youtube", videoId: V1 });
  let s = await state(A, B);
  const sid = s.sessionId;
  const first = s.queue[0].videoId;
  const [r1, r2] = await Promise.all([
    ev(A, B, { type: "ended", sessionId: sid }),
    ev(B, A, { type: "ended", sessionId: sid }),
  ]);
  assert.equal(r1.status, 200); assert.equal(r2.status, 200);
  s = await state(A, B);
  assert.equal(s.videoId, first);
  assert.equal(s.sessionId, sid + 1);
  assert.equal(s.queue.some((q) => q.videoId === first), false);
});

test("an old pause (for a video that is gone) does not stop the new one", async () => {
  const s = await state(A, B);
  const r = await ev(B, A, { type: "pause", positionMs: 100, baseSession: s.sessionId - 1 });
  assert.equal(r.status, 200);
  assert.equal(r.noop, true);
  assert.equal((await state(A, B)).playing, s.playing);
});

test("autoplay can be switched off for both", async () => {
  await ev(A, B, { type: "autoplay", enabled: false });
  assert.equal((await state(B, A)).autoplay, false);
  await ev(B, A, { type: "autoplay", enabled: true });
  assert.equal((await state(A, B)).autoplay, true);
});

test("local video events from the existing app still work", async () => {
  const r = await ev(A, B, { type: "file", fileName: "movie.mp4", fileSize: 1000, durationMs: 60000 });
  assert.equal(r.source, "local");
  assert.equal(r.fileName, "movie.mp4");
  const p = await ev(B, A, { type: "play", positionMs: 5000 });
  assert.equal(p.playing, true);
  assert.equal(p.positionMs, 5000);
});

test("a room saved before this update still loads", async () => {
  const D = await signUp("Dana"); const E = await signUp("Eli");
  const code = await call("POST", "/pair/code", D.token);
  await call("POST", "/pair", E.token, { code: code.code });
  const key = [D.id, E.id].sort().join(":");
  db.prepare("INSERT INTO watch_rooms (room_key, updated_at, data) VALUES (?, ?, ?)").run(key, 1,
    JSON.stringify({ key, version: 4, fileName: "old.mp4", fileSize: 9, durationMs: 1000, playing: false,
      positionMs: 0, updatedAt: 1, rate: 1, lastActor: D.id, members: {} }));
  const s = await state(E, D);
  assert.equal(s.status, 200);
  assert.equal(s.fileName, "old.mp4");
  assert.equal(s.version, 4);
  assert.equal(s.autoplay, true);
  assert.deepEqual(s.queue, []);
});

// ---------------------------------------------------------------- chat

test("chat: messages go both ways, in order, with the right 'mine' flag", async () => {
  const send = (u, p, text, id) => call("POST", "/watch/chat", u.token, { partnerId: p.id, text, clientId: id });
  assert.equal((await send(A, B, "hello \u2764\uFE0F", "msg-a-0001")).status, 200);
  assert.equal((await send(B, A, "hi love", "msg-b-0001")).status, 200);
  assert.equal((await send(A, B, "movie night?", "msg-a-0002")).status, 200);
  const forA = (await call("GET", "/watch/chat?partner=" + B.id, A.token)).messages.filter((m) => /hello|hi love|movie/.test(m.text));
  assert.deepEqual(forA.map((m) => m.text), ["hello \u2764\uFE0F", "hi love", "movie night?"]);
  assert.deepEqual(forA.map((m) => m.mine), [true, false, true]);
  const forB = (await call("GET", "/watch/chat?partner=" + A.id, B.token)).messages.filter((m) => /hello|hi love|movie/.test(m.text));
  assert.deepEqual(forB.map((m) => m.mine), [false, true, false]);
  assert.ok(forA[0].id < forA[1].id && forA[1].id < forA[2].id);
  assert.deepEqual(forA.map((m) => m.clientId), ["msg-a-0001", "msg-b-0001", "msg-a-0002"]);
});

test("chat: a retried message is not posted twice", async () => {
  const body = { partnerId: B.id, text: "only once", clientId: "retry-0001" };
  const one = await call("POST", "/watch/chat", A.token, body);
  const two = await call("POST", "/watch/chat", A.token, body);
  assert.equal(two.duplicate, true);
  assert.equal(two.message.id, one.message.id);
  const all = (await call("GET", "/watch/chat?partner=" + B.id, A.token)).messages;
  assert.equal(all.filter((m) => m.text === "only once").length, 1);
});

test("chat: a phone that was offline fetches only what it missed", async () => {
  const before = await call("GET", "/watch/chat?partner=" + A.id, B.token);
  const seen = before.latestId;
  await call("POST", "/watch/chat", A.token, { partnerId: B.id, text: "while you were away 1", clientId: "away-0001" });
  await call("POST", "/watch/chat", A.token, { partnerId: B.id, text: "while you were away 2", clientId: "away-0002" });
  const missed = await call("GET", "/watch/chat?partner=" + A.id + "&after=" + seen, B.token);
  assert.deepEqual(missed.messages.map((m) => m.text), ["while you were away 1", "while you were away 2"]);
  const none = await call("GET", "/watch/chat?partner=" + A.id + "&after=" + missed.latestId, B.token);
  assert.deepEqual(none.messages, []);
});

test("chat: the room state announces the newest message so phones only fetch when needed", async () => {
  const s = await state(B, A);
  const latest = (await call("GET", "/watch/chat?partner=" + A.id, B.token)).latestId;
  assert.equal(s.chatLatest, latest);
});

test("chat: empty, overlong and badly-identified messages", async () => {
  const post = (b) => call("POST", "/watch/chat", A.token, { partnerId: B.id, ...b });
  assert.equal((await post({ text: "   ", clientId: "empty-0001" })).status, 400);
  assert.equal((await post({ text: "hi", clientId: "x" })).status, 400);
  assert.equal((await post({ text: "hi" })).status, 400);
  const long = await post({ text: "y".repeat(2000), clientId: "long-0001" });
  assert.equal(long.status, 200);
  assert.equal(Array.from(long.message.text).length, 500);
});

test("chat: spamming is limited", async () => {
  const E = await signUp("Spammer"); const F = await signUp("Target");
  const code = await call("POST", "/pair/code", E.token);
  await call("POST", "/pair", F.token, { code: code.code });
  let blocked = 0;
  for (let i = 0; i < 45; i++) {
    const r = await call("POST", "/watch/chat", E.token, { partnerId: F.id, text: "spam " + i, clientId: "spam-" + String(i).padStart(4, "0") });
    if (r.status === 429) blocked++;
  }
  assert.equal(blocked, 5);
});

test("chat is deleted when the pair is split", async () => {
  const G = await signUp("Gus"); const H = await signUp("Hana");
  const code = await call("POST", "/pair/code", G.token);
  await call("POST", "/pair", H.token, { code: code.code });
  await call("POST", "/watch/chat", G.token, { partnerId: H.id, text: "secret", clientId: "secret-0001" });
  await call("POST", "/unfriend", G.token, { friendId: H.id });
  const key = [G.id, H.id].sort().join(":");
  assert.equal(db.prepare("SELECT COUNT(*) AS n FROM watch_chat WHERE room_key = ?").get(key).n, 0);
  assert.equal((await call("GET", "/watch/chat?partner=" + G.id, H.token)).status, 403);
});

// ---------------------------------------------------------------- heartbeat

test("heartbeat: reaches a partner whose phone is registered, and is saved in the nudge history", async () => {
  const r = await call("POST", "/nudge", B.token, { toId: A.id, kind: "heartbeat", vibration: [0, 120, 100, 120, 500, 120, 100, 120] });
  assert.equal(r.status, 200);
  assert.equal(r.delivered, true);
  const h = await call("GET", "/history", A.token);
  assert.ok(h.history.some((n) => n.direction === "received" && /Heartbeat/.test(n.message)));
});

test("heartbeat: if the partner's phone has no notification address the sender is told it was NOT delivered", async () => {
  const r = await call("POST", "/nudge", A.token, { toId: B.id, kind: "heartbeat" });
  assert.equal(r.status, 200);
  assert.equal(r.delivered, false);
  assert.ok(r.reason);
});

test("heartbeat: only to your own partner; the normal nudge still needs a message", async () => {
  assert.equal((await call("POST", "/nudge", C.token, { toId: A.id, kind: "heartbeat" })).status, 403);
  assert.equal((await call("POST", "/nudge", B.token, { toId: A.id })).status, 400);
  assert.equal((await call("POST", "/nudge", B.token, { toId: A.id, message: "MISS YOU" })).status, 200);
});

test("heartbeat: taps are rate limited", async () => {
  const P = await signUp("Pia", "fcm-P"); const Q = await signUp("Quin", "fcm-Q");
  const code = await call("POST", "/pair/code", P.token);
  await call("POST", "/pair", Q.token, { code: code.code });
  const statuses = [];
  for (let i = 0; i < 14; i++) statuses.push((await call("POST", "/nudge", P.token, { toId: Q.id, kind: "heartbeat" })).status);
  assert.equal(statuses.filter((s) => s === 200).length, 12);
  assert.equal(statuses.filter((s) => s === 429).length, 2);
});
