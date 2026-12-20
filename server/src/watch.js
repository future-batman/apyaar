// Watch together: one shared room for each pair of partners. Pure functions, like room.js:
// no database and no network. The server stores what these functions return.
//
// The room is the single source of truth. It says which video, whether it is playing,
// and where it was at a moment of the SERVER clock (updatedAt, in milliseconds).
// Each phone plays its own copy of the video and keeps itself in step with this.

export const ONLINE_MS = 8000; // a partner counts as "in the room" if seen in the last 8 seconds
const HEARTBEAT_MS = 3000;     // how often we bother to write "still here" to the database

export function keyFor(a, b) {
  return [a, b].sort().join(":");
}

export function newWatch(key, now) {
  return {
    key,
    version: 0,
    fileName: "",
    fileSize: 0,
    durationMs: 0,
    playing: false,
    positionMs: 0,
    updatedAt: now,
    rate: 1,
    lastActor: "",
    members: {}, // userId -> { seen, fileName, fileSize }
  };
}

function cleanName(value) {
  if (typeof value !== "string") return "";
  return value.replace(/[\u0000-\u001f\u007f]/g, " ").trim().slice(0, 200);
}
function wholeNumber(value, max) {
  const n = Math.round(Number(value));
  if (!Number.isFinite(n) || n < 0) return 0;
  return Math.min(n, max);
}
const MAX_SIZE = 2 ** 50;
const MAX_MS = 48 * 3600 * 1000;

// "I'm still here, and this is the file I picked." Returns true when something changed.
export function heartbeat(w, userId, file, now) {
  const name = cleanName(file && file.fileName);
  const size = wholeNumber(file && file.fileSize, MAX_SIZE);
  const m = w.members[userId];
  if (m && now - m.seen < HEARTBEAT_MS && m.fileName === name && m.fileSize === size) return false;
  w.members[userId] = { seen: now, fileName: name, fileSize: size };
  return true;
}

// ev.type: file | play | pause | seek. Returns { watch } or { error }.
export function applyEvent(w, userId, ev, now) {
  if (!ev || typeof ev !== "object") return { error: "Invalid request" };
  switch (ev.type) {
    case "file": {
      const name = cleanName(ev.fileName);
      if (!name) return { error: "Choose a video first" };
      w.fileName = name;
      w.fileSize = wholeNumber(ev.fileSize, MAX_SIZE);
      w.durationMs = wholeNumber(ev.durationMs, MAX_MS);
      w.playing = false;
      w.positionMs = 0;
      break;
    }
    case "play":
    case "pause":
    case "seek": {
      if (!w.fileName) return { error: "Choose a video first" };
      const top = w.durationMs > 0 ? w.durationMs : MAX_MS;
      w.positionMs = wholeNumber(ev.positionMs, top);
      if (ev.type === "play") w.playing = true;
      if (ev.type === "pause") w.playing = false;
      break;
    }
    default:
      return { error: "Unknown action" };
  }
  w.version += 1;
  w.updatedAt = now;
  w.lastActor = userId;
  const m = w.members[userId] || { seen: now, fileName: "", fileSize: 0 };
  m.seen = now;
  if (ev.type === "file") { m.fileName = w.fileName; m.fileSize = w.fileSize; }
  w.members[userId] = m;
  return { watch: w };
}

// What a phone is sent. Also carries the server clock so the phone can line its clock up.
export function view(w, userId, partnerId, now) {
  const p = w.members[partnerId];
  return {
    serverTime: now,
    version: w.version,
    fileName: w.fileName,
    fileSize: w.fileSize,
    durationMs: w.durationMs,
    playing: w.playing,
    positionMs: w.positionMs,
    updatedAt: w.updatedAt,
    rate: w.rate,
    lastActor: w.lastActor,
    partner: {
      online: !!p && now - p.seen <= ONLINE_MS,
      fileName: p ? p.fileName : "",
      fileSize: p ? p.fileSize : 0,
    },
  };
}
