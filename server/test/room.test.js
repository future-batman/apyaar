import { test } from "node:test";
import assert from "node:assert/strict";
import * as R from "../src/games/room.js";

const NOW = 1_000_000;
const mk = () => R.newRoom({ id: "r1", game: "tictactoe", hostId: "A", guestId: "B", options: {}, now: NOW }).room;
const active = () => { const r = mk(); R.respond(r, "B", true, NOW + 1); return r; };

test("rooms need a known game and two different players", () => {
  assert.ok(R.newRoom({ id: "x", game: "chess", hostId: "A", guestId: "B", now: NOW }).error);
  assert.ok(R.newRoom({ id: "x", game: "tictactoe", hostId: "A", guestId: "A", now: NOW }).error);
});

test("only the invited player can accept; the game starts", () => {
  const r = mk();
  assert.equal(R.respond(r, "A", true, NOW).status, 403);
  assert.equal(R.respond(r, "C", true, NOW).status, 403);
  assert.ok(R.respond(r, "B", true, NOW + 5).room);
  assert.equal(r.status, "active");
  assert.equal(r.state.game, "tictactoe");
  assert.equal(R.respond(r, "B", false, NOW + 6).status, 409);
});

test("declining ends the invitation", () => {
  const r = mk();
  R.respond(r, "B", false, NOW);
  assert.equal(r.status, "declined");
});

test("host can cancel an open invitation only", () => {
  const r = mk();
  assert.equal(R.cancel(r, "B", NOW).status, 403);
  assert.ok(R.cancel(r, "A", NOW).room);
  assert.equal(R.cancel(r, "A", NOW).status, 409);
});

test("a move needs the current version; stale moves are refused", () => {
  const r = active();
  const v = r.version;
  const ok = R.move(r, "A", "move-0001", v, { type: "place", cell: 4 }, NOW + 2);
  assert.ok(ok.room);
  assert.equal(r.version, v + 1);
  const stale = R.move(r, "B", "move-0002", v, { type: "place", cell: 0 }, NOW + 3);
  assert.equal(stale.status, 409);
  assert.equal(stale.stale, true);
  assert.equal(r.state.board[0], "");
});

test("the same move id twice is applied once", () => {
  const r = active();
  const v = r.version;
  R.move(r, "A", "move-aaaa", v, { type: "place", cell: 4 }, NOW + 2);
  const again = R.move(r, "A", "move-aaaa", v, { type: "place", cell: 4 }, NOW + 2);
  assert.equal(again.duplicate, true);
  assert.equal(r.version, v + 1);
  assert.equal(r.state.board.filter((c) => c).length, 1);
});

test("strangers cannot move or leave; bad ids are refused", () => {
  const r = active();
  assert.equal(R.move(r, "C", "move-cccc", r.version, { type: "place", cell: 0 }, NOW).status, 403);
  assert.equal(R.move(r, "A", "x", r.version, { type: "place", cell: 0 }, NOW).status, 400);
  assert.equal(R.leave(r, "C", NOW).status, 403);
});

test("moves are refused before the game starts", () => {
  const r = mk();
  assert.equal(R.move(r, "A", "move-0001", r.version, { type: "place", cell: 0 }, NOW).status, 409);
});

test("illegal moves are refused without changing the room", () => {
  const r = active();
  const before = JSON.stringify(r);
  const res = R.move(r, "B", "move-bbbb", r.version, { type: "place", cell: 0 }, NOW + 2);
  assert.equal(res.status, 400);
  assert.equal(JSON.stringify(r), before);
});

test("a finished match closes the room with a winner", () => {
  const r = active();
  const go = (who, mv, id) => {
    const res = R.move(r, who, "move-" + id, r.version, mv, NOW + 2);
    assert.ok(res.room, res.error);
  };
  const place = (who, cell, id) => go(who, { type: "place", cell }, id);
  // Player A wins two rounds, whoever starts.
  for (let round = 0; round < 2; round++) {
    let n = 0;
    const id = () => `${round}-${n++}`;
    if (r.state.turnId === "A") {
      place("A", 0, id()); place("B", 3, id()); place("A", 1, id()); place("B", 4, id()); place("A", 2, id());
    } else {
      place("B", 3, id()); place("A", 0, id()); place("B", 4, id()); place("A", 1, id());
      place("B", 8, id()); place("A", 2, id());
    }
    if (round === 0) go("B", { type: "next" }, "next-0");
  }
  assert.equal(r.status, "finished");
  assert.equal(r.result.winnerId, "A");
});

test("leaving abandons the game and the other player wins", () => {
  const r = active();
  assert.ok(R.leave(r, "A", NOW + 9).room);
  assert.equal(r.status, "abandoned");
  assert.equal(r.result.winnerId, "B");
  assert.equal(R.leave(r, "A", NOW + 10).status, 409);
});

test("rooms expire", () => {
  const r = mk();
  assert.equal(R.expire(r, NOW + R.INVITE_TTL_SEC + 1), true);
  assert.equal(r.status, "expired");
  assert.equal(R.expire(r, NOW + R.INVITE_TTL_SEC + 2), false);
});

test("presence: online only if seen recently; touches are throttled", () => {
  const r = active();
  r.seen.B = NOW + 100;
  assert.equal(R.peerOnline(r, "A", NOW + 110), true);
  assert.equal(R.peerOnline(r, "A", NOW + 100 + R.ONLINE_WINDOW_SEC + 1), false);
  assert.equal(R.touch(r, "A", r.seen.A + 1), false);
  assert.equal(R.touch(r, "A", r.seen.A + 6), true);
});

test("view never exposes more than needed and includes both names", () => {
  const r = active();
  const v = R.view(r, "A", NOW + 3, { A: "Asha", B: "Ben" });
  assert.equal(v.hostName, "Asha");
  assert.equal(v.guestName, "Ben");
  assert.equal(v.you, "A");
  assert.equal("seen" in v, false);
  assert.equal("lastMoveId" in v, false);
});

test("a rematch is linked to the finished game so the other phone can follow it", () => {
  const old = active();
  R.leave(old, "A", NOW + 5); // any finished state will do
  assert.equal(R.isOpen(old), false);
  const v = old.version;
  R.linkRematch(old, "r2", NOW + 6);
  assert.equal(old.nextRoomId, "r2");
  assert.equal(old.version, v + 1); // the version changes, so polling phones pick it up
  assert.equal(R.view(old, "B", NOW + 7).nextRoomId, "r2");
});

test("a game with no rematch has no nextRoomId", () => {
  assert.equal(R.view(mk(), "A", NOW).nextRoomId, null);
});
