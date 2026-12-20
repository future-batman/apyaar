// A game room between exactly two players. Pure functions; the server stores the result.
import { GAMES } from "./engine.js";

export const INVITE_TTL_SEC = 24 * 3600;
export const ACTIVE_TTL_SEC = 7 * 24 * 3600;
export const ONLINE_WINDOW_SEC = 20;

export function newRoom({ id, game, hostId, guestId, options, now }) {
  const g = GAMES[game];
  if (!g) return { error: "Unknown game" };
  if (!hostId || !guestId || hostId === guestId) return { error: "A game needs two different players" };
  return {
    room: {
      id, game, hostId, guestId,
      options: g.cleanOptions(options),
      status: "invited", // invited | active | finished | declined | cancelled | abandoned | expired
      version: 1,
      state: null,
      lastMoveId: null,
      result: null, // { winnerId } when finished
      createdAt: now, updatedAt: now,
      expiresAt: now + INVITE_TTL_SEC,
      seen: { [hostId]: now, [guestId]: 0 },
    },
  };
}

export function isMember(room, userId) {
  return room.hostId === userId || room.guestId === userId;
}
export function opponentOf(room, userId) {
  return room.hostId === userId ? room.guestId : room.hostId;
}

// Marks a room expired if its time ran out. Returns true when it changed.
export function expire(room, now) {
  if ((room.status === "invited" || room.status === "active") && room.expiresAt <= now) {
    room.status = "expired";
    room.version += 1;
    room.updatedAt = now;
    return true;
  }
  return false;
}

export function touch(room, userId, now) {
  if (now - (room.seen[userId] || 0) >= 5) {
    room.seen[userId] = now;
    return true;
  }
  return false;
}

export function peerOnline(room, userId, now) {
  return now - (room.seen[opponentOf(room, userId)] || 0) <= ONLINE_WINDOW_SEC;
}

export function respond(room, userId, accept, now) {
  if (room.guestId !== userId) return { error: "Only the invited player can answer", status: 403 };
  if (room.status !== "invited") return { error: "This invitation is no longer open", status: 409 };
  if (accept) {
    room.status = "active";
    room.state = GAMES[room.game].init(room.hostId, room.guestId, room.options);
    room.expiresAt = now + ACTIVE_TTL_SEC;
  } else {
    room.status = "declined";
  }
  room.version += 1;
  room.updatedAt = now;
  room.seen[userId] = now;
  return { room };
}

// Cancel an invitation (host) before it is answered.
export function cancel(room, userId, now) {
  if (room.hostId !== userId) return { error: "Only the host can cancel", status: 403 };
  if (room.status !== "invited") return { error: "This invitation is no longer open", status: 409 };
  room.status = "cancelled";
  room.version += 1;
  room.updatedAt = now;
  return { room };
}

export function move(room, userId, moveId, baseVersion, mv, now) {
  if (!isMember(room, userId)) return { error: "You are not in this game", status: 403 };
  if (typeof moveId !== "string" || moveId.length < 6 || moveId.length > 64) {
    return { error: "Invalid move id", status: 400 };
  }
  // A repeated tap or a network retry: same move id means "already done", not an error.
  if (room.lastMoveId === moveId) return { room, duplicate: true };
  if (room.status !== "active") return { error: "This game is not active", status: 409 };
  if (baseVersion !== room.version) {
    return { error: "The game changed. Showing the latest board.", status: 409, stale: true };
  }
  const result = GAMES[room.game].apply(room.state, userId, mv);
  if (result.error) return { error: result.error, status: 400 };
  room.state = result.state;
  room.lastMoveId = moveId;
  room.version += 1;
  room.updatedAt = now;
  room.expiresAt = now + ACTIVE_TTL_SEC;
  room.seen[userId] = now;
  if (result.finished) {
    room.status = "finished";
    room.result = { winnerId: result.winnerId || null };
  }
  return { room };
}

// Remember which game was started as the rematch of this one, so the OTHER phone,
// still looking at the finished game, can jump to the new game by itself.
export function linkRematch(oldRoom, newRoomId, now) {
  oldRoom.nextRoomId = newRoomId;
  oldRoom.version += 1;
  oldRoom.updatedAt = now;
  return oldRoom;
}

export function isOpen(room) {
  return room.status === "invited" || room.status === "active";
}

export function leave(room, userId, now) {
  if (!isMember(room, userId)) return { error: "You are not in this game", status: 403 };
  if (room.status !== "active") return { error: "This game is not active", status: 409 };
  room.status = "abandoned";
  room.result = { winnerId: opponentOf(room, userId), leftId: userId };
  room.version += 1;
  room.updatedAt = now;
  return { room };
}

// What a player is sent. Both players see the same board, so nothing is hidden here.
export function view(room, userId, now, names = {}) {
  return {
    id: room.id,
    game: room.game,
    title: GAMES[room.game].title,
    status: room.status,
    version: room.version,
    hostId: room.hostId,
    guestId: room.guestId,
    hostName: names[room.hostId] || "Player",
    guestName: names[room.guestId] || "Player",
    options: room.options,
    state: room.state,
    result: room.result,
    you: userId,
    peerOnline: peerOnline(room, userId, now),
    updatedAt: room.updatedAt,
    expiresAt: room.expiresAt,
    nextRoomId: room.nextRoomId || null,
  };
}
