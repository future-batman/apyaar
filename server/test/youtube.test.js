import { test } from "node:test";
import assert from "node:assert/strict";
import { parseYouTubeInput, isValidVideoId, thumbnailFor, lookupYouTube } from "../src/youtube.js";

const ID = "dQw4w9WgXcQ";

test("standard, short, shorts, live and embed links all give the video id", () => {
  assert.equal(parseYouTubeInput("https://www.youtube.com/watch?v=" + ID), ID);
  assert.equal(parseYouTubeInput("https://youtube.com/watch?v=" + ID + "&t=42s&list=PL123"), ID);
  assert.equal(parseYouTubeInput("https://m.youtube.com/watch?v=" + ID), ID);
  assert.equal(parseYouTubeInput("https://youtu.be/" + ID + "?si=abc"), ID);
  assert.equal(parseYouTubeInput("https://www.youtube.com/shorts/" + ID), ID);
  assert.equal(parseYouTubeInput("https://www.youtube.com/live/" + ID + "?feature=share"), ID);
  assert.equal(parseYouTubeInput("https://www.youtube.com/embed/" + ID), ID);
  assert.equal(parseYouTubeInput("youtu.be/" + ID), ID);
  assert.equal(parseYouTubeInput("  " + ID + "  "), ID);
});

test("other sites, playlists, channels and junk are refused", () => {
  assert.equal(parseYouTubeInput("https://evil.com/watch?v=" + ID), null);
  assert.equal(parseYouTubeInput("https://www.youtube.com.evil.com/watch?v=" + ID), null);
  assert.equal(parseYouTubeInput("https://www.youtube.com/playlist?list=PL123"), null);
  assert.equal(parseYouTubeInput("https://www.youtube.com/@somechannel"), null);
  assert.equal(parseYouTubeInput("https://www.youtube.com/watch?v=short"), null);
  assert.equal(parseYouTubeInput("javascript:alert(1)"), null);
  assert.equal(parseYouTubeInput("file:///etc/passwd"), null);
  assert.equal(parseYouTubeInput(""), null);
  assert.equal(parseYouTubeInput(null), null);
  assert.equal(parseYouTubeInput(42), null);
  assert.equal(parseYouTubeInput("x".repeat(500)), null);
});

test("video ids are exactly 11 safe characters", () => {
  assert.ok(isValidVideoId(ID));
  assert.ok(!isValidVideoId(ID + "x"));
  assert.ok(!isValidVideoId("../../etc/p"));
  assert.ok(!isValidVideoId("abc def ghi"));
  assert.equal(thumbnailFor(ID), "https://i.ytimg.com/vi/" + ID + "/mqdefault.jpg");
  assert.equal(thumbnailFor("nope"), "");
});

const reply = (status, body) => async () => ({ status, ok: status >= 200 && status < 300, json: async () => body });

test("lookup: embeddable video gives its title", async () => {
  const r = await lookupYouTube(ID, reply(200, { title: "  Nice\nsong " }));
  assert.deepEqual(r, { ok: true, title: "Nice song" });
});
test("lookup: removed, private and no-embedding videos are refused with a reason", async () => {
  const gone = await lookupYouTube(ID, reply(404, {}));
  assert.equal(gone.ok, false); assert.ok(!gone.unknown); assert.match(gone.reason, /not found/i);
  const priv = await lookupYouTube(ID, reply(401, {}));
  assert.equal(priv.ok, false); assert.ok(!priv.unknown); assert.match(priv.reason, /private|allow/i);
  assert.equal((await lookupYouTube(ID, reply(403, {}))).ok, false);
});
test("lookup: a network failure or server error is 'unknown', not a refusal", async () => {
  const down = await lookupYouTube(ID, async () => { throw new Error("offline"); });
  assert.equal(down.ok, false); assert.equal(down.unknown, true);
  const five = await lookupYouTube(ID, reply(503, {}));
  assert.equal(five.unknown, true);
});
test("lookup: a bad id never reaches the network", async () => {
  let called = false;
  const r = await lookupYouTube("bad", async () => { called = true; });
  assert.equal(r.ok, false); assert.equal(called, false);
});
