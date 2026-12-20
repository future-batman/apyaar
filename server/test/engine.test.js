import { test } from "node:test";
import assert from "node:assert/strict";
import { GAMES, winnerOf } from "../src/games/engine.js";

const T = GAMES.tictactoe;
const fresh = (opts) => T.init("A", "B", opts);
const place = (s, who, cell) => {
  const r = T.apply(s, who, { type: "place", cell });
  assert.ok(!r.error, r.error);
  return r;
};

test("winnerOf finds every line", () => {
  for (const line of [[0,1,2],[3,4,5],[6,7,8],[0,3,6],[1,4,7],[2,5,8],[0,4,8],[2,4,6]]) {
    const b = Array(9).fill("");
    line.forEach((i) => (b[i] = "O"));
    assert.deepEqual(winnerOf(b), { mark: "O", line });
  }
  assert.equal(winnerOf(Array(9).fill("")), null);
});

test("X starts and turns alternate", () => {
  let s = fresh();
  assert.equal(s.turnId, "A");
  s = place(s, "A", 0).state;
  assert.equal(s.turnId, "B");
  assert.equal(s.board[0], "X");
  s = place(s, "B", 4).state;
  assert.equal(s.board[4], "O");
});

test("host can pick O and then the guest starts", () => {
  const s = fresh({ hostMark: "O" });
  assert.equal(s.marks.A, "O");
  assert.equal(s.marks.B, "X");
  assert.equal(s.turnId, "B");
});

test("rejects wrong turn, taken square, bad square, stranger", () => {
  let s = fresh();
  assert.match(T.apply(s, "B", { type: "place", cell: 0 }).error, /not your turn/);
  s = place(s, "A", 0).state;
  assert.match(T.apply(s, "B", { type: "place", cell: 0 }).error, /taken/);
  assert.match(T.apply(s, "B", { type: "place", cell: 9 }).error, /Invalid square/);
  assert.match(T.apply(s, "B", { type: "place", cell: 1.5 }).error, /Invalid square/);
  assert.match(T.apply(s, "B", { type: "place", cell: "1" }).error, /Invalid square/);
  assert.match(T.apply(s, "Z", { type: "place", cell: 1 }).error, /not in this game/);
  assert.match(T.apply(s, "B", { type: "fly" }).error, /Unknown/);
  assert.match(T.apply(s, "B", null).error, /Invalid/);
});

function winRound(s, winner, loser) {
  // winner takes 0,1,2 ; loser takes 3,4. Starter of the round may be either player.
  const order = s.turnId === winner ? [[winner,0],[loser,3],[winner,1],[loser,4],[winner,2]]
                                    : [[loser,3],[winner,0],[loser,4],[winner,1],[loser,8],[winner,2]];
  let last;
  for (const [who, cell] of order) { last = place(s, who, cell); s = last.state; }
  return last;
}

test("a win ends the round, scores, and blocks more moves until next", () => {
  const r = winRound(fresh(), "A", "B");
  assert.equal(r.state.phase, "round_over");
  assert.equal(r.state.scores.A, 1);
  assert.deepEqual(r.state.roundResult.line, [0, 1, 2]);
  assert.match(T.apply(r.state, "B", { type: "place", cell: 8 }).error, /next round/);
});

test("next round resets the board and alternates the starter", () => {
  let s = winRound(fresh(), "A", "B").state;
  s = T.apply(s, "B", { type: "next" }).state;
  assert.equal(s.round, 2);
  assert.equal(s.phase, "playing");
  assert.equal(s.board.every((c) => c === ""), true);
  assert.equal(s.turnId, "B");
  assert.match(T.apply(s, "A", { type: "next" }).error, /not finished/);
});

test("draw is detected and does not score", () => {
  // X O X / X O O / O X X  -> draw, X starts
  const moves = [[ "A",0],["B",1],["A",2],["B",4],["A",3],["B",5],["A",7],["B",6],["A",8]];
  let s = fresh(), last;
  for (const [who, cell] of moves) { last = place(s, who, cell); s = last.state; }
  assert.equal(s.phase, "round_over");
  assert.equal(s.roundResult.winnerId, null);
  assert.equal(s.draws, 1);
  assert.equal(s.scores.A + s.scores.B, 0);
});

test("best of three: first to two wins the match", () => {
  let s = winRound(fresh(), "A", "B").state;
  s = T.apply(s, "A", { type: "next" }).state;
  const r = winRound(s, "A", "B");
  assert.equal(r.finished, true);
  assert.equal(r.winnerId, "A");
  assert.equal(r.state.phase, "match_over");
  assert.match(T.apply(r.state, "B", { type: "next" }).error, /over/);
});

test("best of five needs three wins", () => {
  let s = fresh({ bestOf: 5 });
  assert.equal(s.winsNeeded, 3);
  for (let i = 0; i < 2; i++) {
    s = winRound(s, "A", "B").state;
    s = T.apply(s, "A", { type: "next" }).state;
  }
  assert.equal(winRound(s, "A", "B").finished, true);
});

test("options are cleaned", () => {
  assert.deepEqual(T.cleanOptions({ bestOf: 99, hostMark: "Z" }), { bestOf: 3, hostMark: "X" });
  assert.deepEqual(T.cleanOptions(null), { bestOf: 3, hostMark: "X" });
});

test("tic-tac-toe starts by itself when the partner is online; consent games must not", () => {
  assert.equal(T.autoAccept, true);
});
