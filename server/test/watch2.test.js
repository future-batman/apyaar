import { test } from "node:test";
import assert from "node:assert/strict";
import * as W from "../src/watch.js";

const T0 = 1_700_000_000_000;
const A = "A", B = "B";
const ID1 = "aaaaaaaaaaa", ID2 = "bbbbbbbbbbb", ID3 = "ccccccccccc", ID4 = "ddddddddddd";
let t = T0;
const tick = () => (t += 10);
const mk = () => { t = T0; return W.newWatch(W.keyFor(A, B), T0); };
const yt = (w, who, id, title = "Video " + id) =>
  W.applyEvent(w, who, { type: "yt_play", videoId: id, title }, tick());
const add = (w, who, id, extra = {}) =>
  W.applyEvent(w, who, { type: "queue_add", source: "youtube", videoId: id, title: "Video " + id, ...extra }, tick());
const ids = (w) => w.queue.map((q) => q.videoId);

// ------------------------------------------------------------------ YouTube source

test("playing a YouTube video sets the room to that video, playing, with a new session", () => {
  const w = mk();
  const r = yt(w, A, ID1);
  assert.ok(r.watch);
  assert.equal(w.source, "youtube");
  assert.equal(w.videoId, ID1);
  assert.equal(w.playing, true);
  assert.equal(w.positionMs, 0);
  assert.equal(w.sessionId, 1);
  const v = W.view(w, B, A, t);
  assert.equal(v.thumb, "https://i.ytimg.com/vi/" + ID1 + "/mqdefault.jpg");
  assert.equal(v.title, "Video " + ID1);
});

test("an invalid YouTube id is refused and changes nothing", () => {
  const w = mk();
  assert.ok(yt(w, A, "not-an-id").error);
  assert.ok(W.applyEvent(w, A, { type: "queue_add", source: "youtube", videoId: "../x" }, T0).error);
  assert.equal(w.version, 0);
});

test("pause and seek work for YouTube; position is clamped to the known length", () => {
  const w = mk();
  yt(w, A, ID1);
  W.applyEvent(w, B, { type: "meta", sessionId: w.sessionId, durationMs: 120000 }, tick());
  W.applyEvent(w, B, { type: "seek", positionMs: 999999999, baseSession: w.sessionId }, tick());
  assert.equal(w.positionMs, 120000);
  W.applyEvent(w, A, { type: "pause", positionMs: 5000, baseSession: w.sessionId }, tick());
  assert.equal(w.playing, false);
  assert.equal(w.positionMs, 5000);
});

// ------------------------------------------------------------------ live streams

test("live streams: play and pause are shared, seeking is refused, position stays 0", () => {
  const w = mk();
  yt(w, A, ID1);
  W.applyEvent(w, A, { type: "meta", sessionId: w.sessionId, isLive: true, durationMs: 777 }, tick());
  assert.equal(w.isLive, true);
  assert.equal(w.durationMs, 0);
  assert.ok(W.applyEvent(w, B, { type: "seek", positionMs: 1000 }, tick()).error);
  W.applyEvent(w, B, { type: "pause", positionMs: 123456 }, tick());
  assert.equal(w.playing, false);
  assert.equal(w.positionMs, 0);
  W.applyEvent(w, A, { type: "play", positionMs: 98765 }, tick());
  assert.equal(w.playing, true);
  assert.equal(W.view(w, A, B, t).isLive, true);
});

// ------------------------------------------------------------------ queue

test("adding to an empty room loads the first video (paused); the next ones queue up", () => {
  const w = mk();
  add(w, A, ID1);
  assert.equal(w.videoId, ID1);
  assert.equal(w.playing, false);
  assert.equal(w.queue.length, 0);
  add(w, B, ID2);
  add(w, A, ID3);
  assert.deepEqual(ids(w), [ID2, ID3]);
  assert.equal(w.queue[0].addedBy, B);
  assert.equal(w.queue[1].addedBy, A);
});

test("both partners can remove, reorder and clear", () => {
  const w = mk();
  yt(w, A, ID1);
  add(w, A, ID2); add(w, B, ID3); add(w, A, ID4);
  const idOf = (vid) => w.queue.find((q) => q.videoId === vid).id;
  W.applyEvent(w, B, { type: "queue_move", itemId: idOf(ID4), toIndex: 0 }, tick());
  assert.deepEqual(ids(w), [ID4, ID2, ID3]);
  W.applyEvent(w, A, { type: "queue_move", itemId: idOf(ID4), toIndex: 99 }, tick());
  assert.deepEqual(ids(w), [ID2, ID3, ID4]);
  W.applyEvent(w, B, { type: "queue_remove", itemId: idOf(ID3) }, tick());
  assert.deepEqual(ids(w), [ID2, ID4]);
  W.applyEvent(w, A, { type: "queue_clear" }, tick());
  assert.deepEqual(ids(w), []);
});

test("removing an item the partner already removed is a harmless no-op", () => {
  const w = mk();
  yt(w, A, ID1); add(w, A, ID2);
  const id = w.queue[0].id;
  assert.ok(!W.applyEvent(w, A, { type: "queue_remove", itemId: id }, tick()).noop);
  const v = w.version;
  const again = W.applyEvent(w, B, { type: "queue_remove", itemId: id }, tick());
  assert.equal(again.noop, true);
  assert.equal(w.version, v);
});

test("queue edits never move the playing video", () => {
  const w = mk();
  yt(w, A, ID1);
  W.applyEvent(w, A, { type: "seek", positionMs: 42000, baseSession: w.sessionId }, tick());
  const before = { pos: w.positionMs, at: w.updatedAt, playing: w.playing, session: w.sessionId };
  add(w, B, ID2); add(w, B, ID3);
  W.applyEvent(w, A, { type: "queue_move", itemId: w.queue[1].id, toIndex: 0 }, tick());
  W.applyEvent(w, A, { type: "autoplay", enabled: false }, tick());
  W.applyEvent(w, A, { type: "queue_clear" }, tick());
  assert.deepEqual({ pos: w.positionMs, at: w.updatedAt, playing: w.playing, session: w.sessionId }, before);
});

test("the queue has a size limit", () => {
  const w = mk();
  yt(w, A, ID1);
  for (let i = 0; i < W.MAX_QUEUE; i++) {
    assert.ok(!add(w, A, String(i).padStart(11, "q")).error);
  }
  assert.match(add(w, A, ID2).error, /full/);
  assert.equal(w.queue.length, W.MAX_QUEUE);
});

test("play now from the queue starts that video for both and removes it from the queue", () => {
  const w = mk();
  yt(w, A, ID1); add(w, A, ID2); add(w, A, ID3);
  const s = w.sessionId;
  W.applyEvent(w, B, { type: "queue_play", itemId: w.queue[1].id }, tick());
  assert.equal(w.videoId, ID3);
  assert.equal(w.playing, true);
  assert.equal(w.sessionId, s + 1);
  assert.deepEqual(ids(w), [ID2]);
});

test("a retry with the same opId is applied only once", () => {
  const w = mk();
  yt(w, A, ID1);
  const ev = { type: "queue_add", source: "youtube", videoId: ID2, title: "x", opId: "op-1" };
  assert.ok(!W.applyEvent(w, A, ev, tick()).noop);
  assert.equal(W.applyEvent(w, A, ev, tick()).noop, true);
  assert.equal(w.queue.length, 1);
});

test("local videos can be queued too, and keep their file name and size for matching", () => {
  const w = mk();
  yt(w, A, ID1);
  W.applyEvent(w, B, { type: "queue_add", source: "local", fileName: "movie.mp4", fileSize: 1234, durationMs: 60000 }, tick());
  const q = W.view(w, A, B, t).queue[0];
  assert.equal(q.source, "local");
  assert.equal(q.fileName, "movie.mp4");
  assert.equal(q.fileSize, 1234);
  assert.equal(q.thumb, "");
  W.applyEvent(w, A, { type: "next", baseSession: w.sessionId }, tick());
  assert.equal(w.source, "local");
  assert.equal(w.fileName, "movie.mp4");
  assert.equal(w.fileSize, 1234);
  assert.equal(w.durationMs, 60000);
});

test("the poll only carries the queue when the phone's copy is out of date", () => {
  const w = mk();
  yt(w, A, ID1); add(w, A, ID2);
  assert.ok(W.view(w, A, B, t).queue);
  assert.ok(W.view(w, A, B, t, { knownQueueVersion: 0 }).queue);
  assert.equal(W.view(w, A, B, t, { knownQueueVersion: w.queueVersion }).queue, undefined);
  assert.equal(W.view(w, A, B, t).upNext.videoId, ID2);
});

// ------------------------------------------------------------------ ended / autoplay

test("when the video ends with autoplay on, the next one starts for both, exactly once", () => {
  const w = mk();
  yt(w, A, ID1); add(w, A, ID2); add(w, A, ID3);
  const s = w.sessionId;
  const first = W.applyEvent(w, A, { type: "ended", sessionId: s }, tick());
  assert.ok(!first.noop);
  assert.equal(w.videoId, ID2);
  assert.equal(w.playing, true);
  assert.equal(w.sessionId, s + 1);
  assert.deepEqual(ids(w), [ID3]);
  // the partner's phone reports the same end a moment later
  const second = W.applyEvent(w, B, { type: "ended", sessionId: s }, tick());
  assert.equal(second.noop, true);
  assert.equal(w.videoId, ID2);
  assert.deepEqual(ids(w), [ID3]);
  assert.equal(w.sessionId, s + 1);
});

test("duplicate ended events for the same video never skip two videos", () => {
  const w = mk();
  yt(w, A, ID1); add(w, A, ID2); add(w, A, ID3);
  const s = w.sessionId;
  for (let i = 0; i < 5; i++) W.applyEvent(w, i % 2 ? A : B, { type: "ended", sessionId: s }, tick());
  assert.equal(w.videoId, ID2);
  assert.deepEqual(ids(w), [ID3]);
});

test("with autoplay off the room waits: ended, not playing, next video is shown as 'up next'", () => {
  const w = mk();
  yt(w, A, ID1); add(w, A, ID2);
  W.applyEvent(w, B, { type: "autoplay", enabled: false }, tick());
  const s = w.sessionId;
  W.applyEvent(w, A, { type: "ended", sessionId: s }, tick());
  assert.equal(w.videoId, ID1);
  assert.equal(w.ended, true);
  assert.equal(w.playing, false);
  const v = W.view(w, B, A, t);
  assert.equal(v.ended, true);
  assert.equal(v.autoplay, false);
  assert.equal(v.upNext.videoId, ID2);
  // someone presses Next
  W.applyEvent(w, B, { type: "next", baseSession: s }, tick());
  assert.equal(w.videoId, ID2);
  assert.equal(w.playing, true);
  assert.equal(w.ended, false);
});

test("an empty queue at the end leaves the finished video and no up-next", () => {
  const w = mk();
  yt(w, A, ID1);
  W.applyEvent(w, A, { type: "ended", sessionId: w.sessionId }, tick());
  assert.equal(w.ended, true);
  assert.equal(w.playing, false);
  assert.equal(W.view(w, A, B, t).upNext, null);
  assert.ok(W.applyEvent(w, A, { type: "next", baseSession: w.sessionId }, tick()).error);
});

test("an ended report for an old video is ignored", () => {
  const w = mk();
  yt(w, A, ID1); add(w, A, ID2); add(w, A, ID3);
  const old = w.sessionId;
  W.applyEvent(w, A, { type: "next", baseSession: old }, tick());
  const r = W.applyEvent(w, B, { type: "ended", sessionId: old }, tick());
  assert.equal(r.noop, true);
  assert.equal(w.videoId, ID2);
});

test("pressing play on a finished video starts it from the beginning", () => {
  const w = mk();
  yt(w, A, ID1);
  W.applyEvent(w, A, { type: "ended", sessionId: w.sessionId }, tick());
  W.applyEvent(w, B, { type: "play", positionMs: 99999, baseSession: w.sessionId }, tick());
  assert.equal(w.ended, false);
  assert.equal(w.playing, true);
  assert.equal(w.positionMs, 0);
});

// ------------------------------------------------------------------ conflicts

test("both press Next at once: the second press does not skip another video", () => {
  const w = mk();
  yt(w, A, ID1); add(w, A, ID2); add(w, A, ID3);
  const s = w.sessionId;
  W.applyEvent(w, A, { type: "next", baseSession: s }, tick());
  const second = W.applyEvent(w, B, { type: "next", baseSession: s }, tick());
  assert.equal(second.noop, true);
  assert.equal(w.videoId, ID2);
  assert.deepEqual(ids(w), [ID3]);
});

test("pause/seek aimed at a video that is no longer playing are ignored", () => {
  const w = mk();
  yt(w, A, ID1);
  const old = w.sessionId;
  yt(w, B, ID2);
  const v = w.version;
  assert.equal(W.applyEvent(w, A, { type: "pause", positionMs: 5, baseSession: old }, tick()).noop, true);
  assert.equal(W.applyEvent(w, A, { type: "seek", positionMs: 5, baseSession: old }, tick()).noop, true);
  assert.equal(w.playing, true);
  assert.equal(w.version, v);
});

test("old apps that send no baseSession still work", () => {
  const w = mk();
  W.applyEvent(w, A, { type: "file", fileName: "m.mp4", fileSize: 10, durationMs: 1000 }, tick());
  assert.ok(!W.applyEvent(w, A, { type: "play", positionMs: 0 }, tick()).noop);
  assert.equal(w.playing, true);
});

test("meta never overwrites a known title or length and does not bump the version", () => {
  const w = mk();
  yt(w, A, ID1, "Real title");
  const v = w.version;
  W.applyEvent(w, B, { type: "meta", sessionId: w.sessionId, title: "Other", durationMs: 5000 }, tick());
  assert.equal(w.title, "Real title");
  assert.equal(w.durationMs, 5000);
  W.applyEvent(w, A, { type: "meta", sessionId: w.sessionId, durationMs: 9999 }, tick());
  assert.equal(w.durationMs, 5000);
  assert.equal(w.version, v);
  assert.equal(W.applyEvent(w, A, { type: "meta", sessionId: 999, durationMs: 1 }, tick()).noop, true);
});

// ------------------------------------------------------------------ previous / history

test("previous goes back to the last video and puts the current one back at the front of the queue", () => {
  const w = mk();
  yt(w, A, ID1); add(w, A, ID2);
  W.applyEvent(w, A, { type: "next", baseSession: w.sessionId }, tick());
  assert.equal(w.videoId, ID2);
  assert.equal(W.view(w, A, B, t).hasPrevious, true);
  W.applyEvent(w, B, { type: "prev", baseSession: w.sessionId }, tick());
  assert.equal(w.videoId, ID1);
  assert.deepEqual(ids(w), [ID2]);
  assert.equal(w.playing, true);
  assert.equal(W.view(w, A, B, t).hasPrevious, false);
  assert.ok(W.applyEvent(w, A, { type: "prev", baseSession: w.sessionId }, tick()).error);
});

// ------------------------------------------------------------------ old data

test("a room saved by the old server (no queue, no source) still loads and behaves", () => {
  const old = {
    key: "A:B", version: 7, fileName: "movie.mp4", fileSize: 5, durationMs: 60000, playing: true,
    positionMs: 1000, updatedAt: T0, rate: 1, lastActor: "A", members: { A: { seen: T0, fileName: "movie.mp4", fileSize: 5 } },
  };
  const w = W.normalize(JSON.parse(JSON.stringify(old)));
  assert.equal(w.source, "local");
  assert.equal(w.autoplay, true);
  assert.deepEqual(w.queue, []);
  const v = W.view(w, B, A, T0 + 500);
  assert.equal(v.fileName, "movie.mp4");
  assert.equal(v.version, 7);
  assert.equal(v.partner.online, true);
  assert.ok(!W.applyEvent(w, B, { type: "pause", positionMs: 2000 }, T0 + 600).error);
  assert.equal(w.version, 8);
});
