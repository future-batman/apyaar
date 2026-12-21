import { test } from "node:test";
import assert from "node:assert/strict";
import * as W from "../src/watch.js";

const T0 = 1_700_000_000_000;
const A = "A", B = "B";
let t = T0;
const tick = () => (t += 10);
const mk = () => {
  t = T0;
  const w = W.newWatch(W.keyFor(A, B), T0);
  W.applyEvent(w, A, { type: "file", fileName: "movie.mp4", fileSize: 100, durationMs: 600000 }, tick());
  return w;
};

test("the room remembers who did what last, and tells both phones", () => {
  const w = mk();
  W.applyEvent(w, A, { type: "play", positionMs: 0 }, tick());
  assert.equal(W.view(w, B, A, t).lastActor, A);
  assert.equal(W.view(w, B, A, t).lastAction, "play");
  W.applyEvent(w, B, { type: "pause", positionMs: 5000 }, tick());
  assert.equal(W.view(w, A, B, t).lastActor, B);
  assert.equal(W.view(w, A, B, t).lastAction, "pause");
  W.applyEvent(w, A, { type: "seek", positionMs: 90000 }, tick());
  assert.equal(W.view(w, B, A, t).lastAction, "seek");
});

test("editing the queue does not change who is shown as controlling playback", () => {
  const w = mk();
  W.applyEvent(w, A, { type: "play", positionMs: 0 }, tick());
  W.applyEvent(w, B, { type: "queue_add", source: "youtube", videoId: "aaaaaaaaaaa", title: "x" }, tick());
  assert.equal(W.view(w, A, B, t).lastAction, "play");
});

test("a repeated pause (bad connection retry) cannot undo a later play", () => {
  const w = mk();
  const pause = { type: "pause", positionMs: 5000, opId: "op-pause-1" };
  W.applyEvent(w, A, { type: "play", positionMs: 0 }, tick());
  W.applyEvent(w, A, pause, tick());
  W.applyEvent(w, B, { type: "play", positionMs: 5000 }, tick());
  assert.equal(w.playing, true);
  const again = W.applyEvent(w, A, pause, tick()); // the retry arrives late
  assert.equal(again.noop, true);
  assert.equal(w.playing, true);
});

test("a repeated seek is applied only once and does not move the video again", () => {
  const w = mk();
  const seek = { type: "seek", positionMs: 30000, opId: "op-seek-1" };
  W.applyEvent(w, A, seek, tick());
  W.applyEvent(w, B, { type: "seek", positionMs: 60000 }, tick());
  const again = W.applyEvent(w, A, seek, tick());
  assert.equal(again.noop, true);
  assert.equal(w.positionMs, 60000);
});

test("a repeated Next skips only one video", () => {
  const w = mk();
  for (const id of ["aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc"]) {
    W.applyEvent(w, A, { type: "queue_add", source: "youtube", videoId: id, title: id }, tick());
  }
  const next = { type: "next", baseSession: w.sessionId, opId: "op-next-1" };
  W.applyEvent(w, A, next, tick());
  const after = w.videoId;
  const again = W.applyEvent(w, A, next, tick());
  assert.equal(again.noop, true);
  assert.equal(w.videoId, after);
  assert.equal(w.queue.length, 2); // three were queued, only one was used
});
