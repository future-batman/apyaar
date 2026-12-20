import { test } from "node:test";
import assert from "node:assert/strict";
import * as W from "../src/watch.js";

const T0 = 1_700_000_000_000;
const mk = () => W.newWatch(W.keyFor("B", "A"), T0);
const withFile = () => {
  const w = mk();
  W.applyEvent(w, "A", { type: "file", fileName: "movie.mp4", fileSize: 1000, durationMs: 60000 }, T0 + 1);
  return w;
};

test("the room key is the same for both partners", () => {
  assert.equal(W.keyFor("A", "B"), W.keyFor("B", "A"));
});

test("play, pause and seek need a video first", () => {
  const w = mk();
  assert.ok(W.applyEvent(w, "A", { type: "play", positionMs: 0 }, T0).error);
  assert.equal(w.version, 0);
});

test("choosing a video resets the room and bumps the version", () => {
  const w = withFile();
  assert.equal(w.fileName, "movie.mp4");
  assert.equal(w.playing, false);
  assert.equal(w.positionMs, 0);
  assert.equal(w.version, 1);
  assert.equal(w.lastActor, "A");
});

test("an empty or missing file name is refused", () => {
  const w = mk();
  assert.ok(W.applyEvent(w, "A", { type: "file", fileName: "   " }, T0).error);
  assert.ok(W.applyEvent(w, "A", { type: "file" }, T0).error);
});

test("play, pause and seek change the shared state", () => {
  const w = withFile();
  W.applyEvent(w, "B", { type: "play", positionMs: 5000 }, T0 + 10);
  assert.equal(w.playing, true);
  assert.equal(w.positionMs, 5000);
  assert.equal(w.updatedAt, T0 + 10);
  W.applyEvent(w, "A", { type: "seek", positionMs: 30000 }, T0 + 20);
  assert.equal(w.playing, true);
  assert.equal(w.positionMs, 30000);
  W.applyEvent(w, "A", { type: "pause", positionMs: 31000 }, T0 + 30);
  assert.equal(w.playing, false);
  assert.equal(w.positionMs, 31000);
  assert.equal(w.version, 4);
});

test("positions are clamped to the video length and never negative", () => {
  const w = withFile();
  W.applyEvent(w, "A", { type: "seek", positionMs: 9_999_999 }, T0 + 5);
  assert.equal(w.positionMs, 60000);
  W.applyEvent(w, "A", { type: "seek", positionMs: -50 }, T0 + 6);
  assert.equal(w.positionMs, 0);
  W.applyEvent(w, "A", { type: "seek", positionMs: "abc" }, T0 + 7);
  assert.equal(w.positionMs, 0);
});

test("unknown actions are refused", () => {
  const w = withFile();
  assert.ok(W.applyEvent(w, "A", { type: "explode" }, T0).error);
  assert.ok(W.applyEvent(w, "A", null, T0).error);
});

test("partner shows as online only while recently seen", () => {
  const w = withFile();
  assert.equal(W.view(w, "A", "B", T0 + 100).partner.online, false);
  W.heartbeat(w, "B", { fileName: "movie.mp4", fileSize: 1000 }, T0 + 100);
  const v = W.view(w, "A", "B", T0 + 2000);
  assert.equal(v.partner.online, true);
  assert.equal(v.partner.fileName, "movie.mp4");
  assert.equal(W.view(w, "A", "B", T0 + 100 + W.ONLINE_MS + 1).partner.online, false);
});

test("heartbeat only asks for a database write when needed", () => {
  const w = mk();
  assert.equal(W.heartbeat(w, "B", { fileName: "a.mp4", fileSize: 1 }, T0), true);
  assert.equal(W.heartbeat(w, "B", { fileName: "a.mp4", fileSize: 1 }, T0 + 1000), false);
  assert.equal(W.heartbeat(w, "B", { fileName: "a.mp4", fileSize: 1 }, T0 + 4000), true);
  assert.equal(W.heartbeat(w, "B", { fileName: "b.mp4", fileSize: 1 }, T0 + 4100), true);
});

test("the view carries the server clock", () => {
  const w = withFile();
  assert.equal(W.view(w, "A", "B", T0 + 777).serverTime, T0 + 777);
});
