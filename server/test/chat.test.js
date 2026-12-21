import { test } from "node:test";
import assert from "node:assert/strict";
import { cleanChat, validClientId, MAX_CHAT_CHARS } from "../src/chat.js";
import { sendFcm } from "../src/fcm.js";

test("chat text is trimmed, cleaned and limited", () => {
  assert.equal(cleanChat("  hello \u0007 world  "), "hello   world");
  assert.equal(cleanChat("a\r\nb"), "a\nb");
  assert.equal(cleanChat("a\n\n\n\n\nb"), "a\n\nb");
  assert.equal(cleanChat(""), "");
  assert.equal(cleanChat("   "), "");
  assert.equal(cleanChat(null), "");
  assert.equal(cleanChat(12), "");
  assert.equal(Array.from(cleanChat("x".repeat(900))).length, MAX_CHAT_CHARS);
});
test("emojis are never cut in half by the length limit", () => {
  const out = cleanChat("\u{1F495}".repeat(900));
  assert.equal(Array.from(out).length, MAX_CHAT_CHARS);
  assert.ok(!/[\ud800-\udbff](?![\udc00-\udfff])/.test(out));
  assert.equal(cleanChat("I love you \u2764\uFE0F"), "I love you \u2764\uFE0F");
});
test("client ids must look like random ids", () => {
  assert.ok(validClientId("abcd1234-EFGH"));
  assert.ok(!validClientId("short"));
  assert.ok(!validClientId("has space in it"));
  assert.ok(!validClientId("x".repeat(41)));
  assert.ok(!validClientId(null));
});
test("push time-to-live is limited and defaults to one day", async () => {
  assert.equal((await sendFcm({ FCM_DRY_RUN: "1" }, "t", {})).ttl, 86400);
  assert.equal((await sendFcm({ FCM_DRY_RUN: "1" }, "t", {}, { ttlSec: 600 })).ttl, 600);
  assert.equal((await sendFcm({ FCM_DRY_RUN: "1" }, "t", {}, { ttlSec: 999999 })).ttl, 86400);
});
