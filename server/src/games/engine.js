// Game rules for APYAAR two-player games. Pure functions: no database, no network.
// The server is the referee: every move is checked here before it changes the game.

export const LINES = [
  [0, 1, 2], [3, 4, 5], [6, 7, 8],
  [0, 3, 6], [1, 4, 7], [2, 5, 8],
  [0, 4, 8], [2, 4, 6],
];

export function winnerOf(board) {
  for (const line of LINES) {
    const [a, b, c] = line;
    if (board[a] && board[a] === board[b] && board[a] === board[c]) return { mark: board[a], line };
  }
  return null;
}

const other = (state, id) => state.players.find((p) => p !== id);

// ---- Tic-Tac-Toe -----------------------------------------------------------------------

const tictactoe = {
  title: "Tic-Tac-Toe",
  // A casual game: if your partner has the app open, the game starts on both phones at once.
  // (Games that need personal consent, such as the 18+ ones, must keep this false.)
  autoAccept: true,

  cleanOptions(options) {
    const o = options && typeof options === "object" ? options : {};
    return {
      bestOf: o.bestOf === 5 ? 5 : 3,
      hostMark: o.hostMark === "O" ? "O" : "X",
    };
  },

  init(hostId, guestId, options) {
    const o = tictactoe.cleanOptions(options);
    const hostMark = o.hostMark;
    return {
      game: "tictactoe",
      players: [hostId, guestId],
      bestOf: o.bestOf,
      winsNeeded: o.bestOf === 5 ? 3 : 2,
      marks: { [hostId]: hostMark, [guestId]: hostMark === "X" ? "O" : "X" },
      board: Array(9).fill(""),
      starterId: hostMark === "X" ? hostId : guestId, // X always starts the first round
      turnId: hostMark === "X" ? hostId : guestId,
      phase: "playing", // playing | round_over | match_over
      round: 1,
      scores: { [hostId]: 0, [guestId]: 0 },
      draws: 0,
      roundResult: null, // { winnerId, line } when the round ended
      matchWinnerId: null,
    };
  },

  // Returns { state } or { error }. Also { finished, winnerId } when the match ended.
  apply(state, userId, move) {
    if (!state.players.includes(userId)) return { error: "You are not in this game" };
    if (!move || typeof move !== "object") return { error: "Invalid move" };
    if (state.phase === "match_over") return { error: "The match is over" };

    if (move.type === "place") {
      if (state.phase !== "playing") return { error: "Start the next round first" };
      if (state.turnId !== userId) return { error: "It is not your turn" };
      const cell = move.cell;
      if (!Number.isInteger(cell) || cell < 0 || cell > 8) return { error: "Invalid square" };
      if (state.board[cell] !== "") return { error: "That square is taken" };
      const next = structuredClone(state);
      next.board[cell] = state.marks[userId];
      const win = winnerOf(next.board);
      if (win) {
        next.scores[userId] += 1;
        next.roundResult = { winnerId: userId, line: win.line };
        if (next.scores[userId] >= next.winsNeeded) {
          next.phase = "match_over";
          next.matchWinnerId = userId;
          return { state: next, finished: true, winnerId: userId };
        }
        next.phase = "round_over";
      } else if (next.board.every((c) => c !== "")) {
        next.draws += 1;
        next.roundResult = { winnerId: null, line: null };
        next.phase = "round_over";
      } else {
        next.turnId = other(state, userId);
      }
      return { state: next };
    }

    if (move.type === "next") {
      if (state.phase !== "round_over") return { error: "The round is not finished" };
      const next = structuredClone(state);
      next.round += 1;
      next.board = Array(9).fill("");
      next.starterId = other(state, state.starterId);
      next.turnId = next.starterId;
      next.roundResult = null;
      next.phase = "playing";
      return { state: next };
    }

    return { error: "Unknown move" };
  },

  // Who should be told it is their turn (or null)
  waitingOn(state) {
    return state.phase === "playing" ? state.turnId : null;
  },
};

export const GAMES = { tictactoe };
