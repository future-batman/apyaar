// Watch together: one shared room for each pair of partners. Pure functions, like room.js:
// no database and no network. The server stores what these functions return.
//
// The room is the single source of truth. It says which video, whether it is playing,
// and where it was at a moment of the SERVER clock (updatedAt, in milliseconds).
// Each phone plays its own copy of the video (or the same YouTube video) and keeps itself in step.
//
// Version 2 adds: a YouTube source, a shared queue, a short play history, an autoplay switch,
// and a server-side "advance to the next video" that can only happen once per video.
//
// Rules that keep two phones from fighting each other:
//  - Every change bumps `version`. Phones ignore answers older than what they already have.
//  - Every video that starts gets a new `sessionId`. Play/pause/seek/next/prev carry the sessionId
//    the phone was looking at (`baseSession`). If the room has moved on, the action is a harmless
//    no-op ("noop") and the phone just receives the current state.
//  - "ended" carries the sessionId too, so when both phones report the end of the same video,
//    only the first one advances the queue.
//  - `updatedAt` / `positionMs` only change when playback itself changes. Queue edits never touch
//    them, so editing the queue can never make a playing video jump.

import { isValidVideoId, thumbnailFor } from "./youtube.js";

export const ONLINE_MS = 8000; // a partner counts as "in the room" if seen in the last 8 seconds
const HEARTBEAT_MS = 3000;     // how often we bother to write "still here" to the database
export const MAX_QUEUE = 30;
export const MAX_HISTORY = 20;
const MAX_OPS = 30;

export function keyFor(a, b) {
  return [a, b].sort().join(":");
}

// Fills in anything a room saved by an older server version does not have yet.
export function normalize(w) {
  w.source = w.source === "youtube" ? "youtube" : "local";
  w.videoId = typeof w.videoId === "string" ? w.videoId : "";
  w.title = typeof w.title === "string" ? w.title : "";
  w.isLive = w.isLive === true;
  w.addedBy = typeof w.addedBy === "string" ? w.addedBy : "";
  w.sessionId = Number(w.sessionId) || 0;
  w.ended = w.ended === true;
  w.autoplay = w.autoplay !== false;
  w.queue = Array.isArray(w.queue) ? w.queue : [];
  w.queueVersion = Number(w.queueVersion) || 0;
  w.history = Array.isArray(w.history) ? w.history : [];
  w.recentOps = Array.isArray(w.recentOps) ? w.recentOps : [];
  w.nextItemId = Number(w.nextItemId) || 0;
  if (!w.members || typeof w.members !== "object") w.members = {};
  return w;
}

export function newWatch(key, now) {
  return normalize({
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
    lastAction: "", // what the last person did to the playback: play | pause | seek | file | yt_play | next | prev | queue_play | ended
    members: {}, // userId -> { seen, fileName, fileSize }
  });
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

export function hasCurrent(w) {
  return w.source === "youtube" ? !!w.videoId : !!w.fileName;
}

// ---- items (queue entries) ---------------------------------------------------------------

function makeItem(w, f) {
  w.nextItemId += 1;
  return {
    id: "i" + w.nextItemId,
    source: f.source === "youtube" ? "youtube" : "local",
    videoId: f.videoId || "",
    fileName: f.fileName || "",
    fileSize: f.fileSize || 0,
    title: f.title || f.fileName || "",
    durationMs: f.durationMs || 0,
    isLive: f.isLive === true,
    addedBy: f.addedBy || "",
    addedAt: f.addedAt || 0,
  };
}

function currentAsItem(w, now) {
  return makeItem(w, {
    source: w.source, videoId: w.videoId, fileName: w.fileName, fileSize: w.fileSize,
    title: w.title, durationMs: w.durationMs, isLive: w.isLive, addedBy: w.addedBy, addedAt: now,
  });
}

// Reads and checks the video a phone wants to add. Returns { item } or { error }.
function itemFromEvent(w, userId, ev, now) {
  if (ev.source === "youtube") {
    if (!isValidVideoId(ev.videoId)) return { error: "That is not a valid YouTube video" };
    return {
      item: makeItem(w, {
        source: "youtube", videoId: ev.videoId, title: cleanName(ev.title) || "YouTube video",
        addedBy: userId, addedAt: now,
      }),
    };
  }
  const name = cleanName(ev.fileName);
  if (!name) return { error: "Choose a video first" };
  return {
    item: makeItem(w, {
      source: "local", fileName: name, fileSize: wholeNumber(ev.fileSize, MAX_SIZE),
      durationMs: wholeNumber(ev.durationMs, MAX_MS), addedBy: userId, addedAt: now,
    }),
  };
}

function pushHistory(w, now) {
  if (!hasCurrent(w)) return;
  w.history.push(currentAsItem(w, now));
  while (w.history.length > MAX_HISTORY) w.history.shift();
}

// Makes `item` the video everyone is watching. A new sessionId marks it as a new video.
function setCurrent(w, item, playing) {
  w.source = item.source;
  w.videoId = item.videoId || "";
  w.fileName = item.fileName || "";
  w.fileSize = item.fileSize || 0;
  w.title = item.title || item.fileName || "";
  w.durationMs = item.durationMs || 0;
  w.isLive = item.isLive === true;
  w.addedBy = item.addedBy || "";
  w.sessionId += 1;
  w.ended = false;
  w.playing = playing;
  w.positionMs = 0;
}

// Moves the first queued video into the player. Returns false if the queue is empty.
function advance(w, now) {
  const next = w.queue.shift();
  if (!next) return false;
  pushHistory(w, now);
  w.queueVersion += 1;
  setCurrent(w, next, true);
  return true;
}

function isStale(w, ev) {
  return ev.baseSession !== undefined && ev.baseSession !== null && Number(ev.baseSession) !== w.sessionId;
}

// "I'm still here, and this is the file I picked." Returns true when something changed.
export function heartbeat(w, userId, file, now) {
  const name = cleanName(file && file.fileName);
  const size = wholeNumber(file && file.fileSize, MAX_SIZE);
  const m = w.members[userId];
  if (m && now - m.seen < HEARTBEAT_MS && m.fileName === name && m.fileSize === size) return false;
  w.members[userId] = { seen: now, fileName: name, fileSize: size };
  return true;
}

// ev.type: file | yt_play | play | pause | seek | ended | next | prev | autoplay | meta |
//          queue_add | queue_remove | queue_move | queue_clear | queue_play
// Returns { watch } (changed), { watch, noop: true } (nothing to do / out of date) or { error }.
// For YouTube videos the caller must already have checked the video and put the real title in ev.title.
export function applyEvent(w, userId, ev, now) {
  if (!ev || typeof ev !== "object") return { error: "Invalid request" };
  normalize(w);

  // A retry of something already done (same opId) changes nothing.
  const opId = typeof ev.opId === "string" ? ev.opId.slice(0, 40) : "";
  if (opId && w.recentOps.includes(opId)) return { watch: w, noop: true };

  let playback = false; // true when this event changes what is playing or where
  switch (ev.type) {
    case "file": {
      const name = cleanName(ev.fileName);
      if (!name) return { error: "Choose a video first" };
      const size = wholeNumber(ev.fileSize, MAX_SIZE);
      if (!(w.source === "local" && w.fileName === name && w.fileSize === size)) pushHistory(w, now);
      setCurrent(w, makeItem(w, {
        source: "local", fileName: name, fileSize: size,
        durationMs: wholeNumber(ev.durationMs, MAX_MS), addedBy: userId, addedAt: now,
      }), false);
      playback = true;
      break;
    }
    case "yt_play": {
      if (!isValidVideoId(ev.videoId)) return { error: "That is not a valid YouTube video" };
      pushHistory(w, now);
      setCurrent(w, makeItem(w, {
        source: "youtube", videoId: ev.videoId, title: cleanName(ev.title) || "YouTube video",
        addedBy: userId, addedAt: now,
      }), true);
      playback = true;
      break;
    }
    case "play":
    case "pause":
    case "seek": {
      if (!hasCurrent(w)) return { error: "Choose a video first" };
      if (isStale(w, ev)) return { watch: w, noop: true };
      if (w.isLive && ev.type === "seek") return { error: "Live streams cannot be seeked" };
      const top = !w.isLive && w.durationMs > 0 ? w.durationMs : MAX_MS;
      let pos = w.isLive ? 0 : wholeNumber(ev.positionMs, top);
      if (ev.type === "play") {
        // Pressing play on a finished video starts it again from the beginning.
        if (w.ended) pos = 0;
        w.playing = true;
        w.ended = false;
      }
      if (ev.type === "pause") w.playing = false;
      if (ev.type === "seek") w.ended = false;
      w.positionMs = pos;
      playback = true;
      break;
    }
    case "ended": {
      // Both phones report the end of a video. Only the first report for this sessionId counts.
      if (!hasCurrent(w) || Number(ev.sessionId) !== w.sessionId || w.ended) return { watch: w, noop: true };
      w.ended = true;
      w.playing = false;
      if (!w.isLive && w.durationMs > 0) w.positionMs = w.durationMs;
      if (w.autoplay && w.queue.length > 0) advance(w, now);
      playback = true;
      break;
    }
    case "next": {
      if (isStale(w, ev)) return { watch: w, noop: true };
      if (w.queue.length === 0) return { error: "Nothing is queued after this video" };
      advance(w, now);
      playback = true;
      break;
    }
    case "prev": {
      if (isStale(w, ev)) return { watch: w, noop: true };
      const prev = w.history.pop();
      if (!prev) return { error: "There is no earlier video" };
      // The video we leave goes back to the front of the queue, so "next" returns to it.
      if (hasCurrent(w)) {
        w.queue.unshift(currentAsItem(w, now));
        while (w.queue.length > MAX_QUEUE) w.queue.pop();
      }
      w.queueVersion += 1;
      setCurrent(w, prev, true);
      playback = true;
      break;
    }
    case "autoplay": {
      const on = ev.enabled === true;
      if (w.autoplay === on) return { watch: w, noop: true };
      w.autoplay = on;
      break;
    }
    case "meta": {
      // A phone reports what its player learned (real title, length, "this is a live stream").
      // Fills gaps only, never overwrites a known value, and does not count as a change.
      if (!hasCurrent(w) || Number(ev.sessionId) !== w.sessionId) return { watch: w, noop: true };
      const title = cleanName(ev.title);
      if (title && (!w.title || w.title === "YouTube video")) w.title = title;
      const dur = wholeNumber(ev.durationMs, MAX_MS);
      if (dur > 0 && w.durationMs === 0 && ev.isLive !== true) w.durationMs = dur;
      if (ev.isLive === true && !w.isLive) { w.isLive = true; w.durationMs = 0; w.positionMs = 0; }
      return { watch: w, meta: true };
    }
    case "queue_add": {
      const made = itemFromEvent(w, userId, ev, now);
      if (made.error) return { error: made.error };
      if (!hasCurrent(w)) {
        // Nothing is loaded yet: the first video goes straight into the player (paused).
        setCurrent(w, made.item, false);
        playback = true;
      } else {
        if (w.queue.length >= MAX_QUEUE) return { error: "The queue is full (" + MAX_QUEUE + " videos)" };
        w.queue.push(made.item);
        w.queueVersion += 1;
      }
      break;
    }
    case "queue_remove": {
      const i = w.queue.findIndex((q) => q.id === ev.itemId);
      if (i < 0) return { watch: w, noop: true };
      w.queue.splice(i, 1);
      w.queueVersion += 1;
      break;
    }
    case "queue_move": {
      const from = w.queue.findIndex((q) => q.id === ev.itemId);
      if (from < 0) return { watch: w, noop: true };
      const to = Math.min(Math.max(wholeNumber(ev.toIndex, MAX_QUEUE), 0), w.queue.length - 1);
      if (to === from) return { watch: w, noop: true };
      const [item] = w.queue.splice(from, 1);
      w.queue.splice(to, 0, item);
      w.queueVersion += 1;
      break;
    }
    case "queue_clear": {
      if (w.queue.length === 0) return { watch: w, noop: true };
      w.queue = [];
      w.queueVersion += 1;
      break;
    }
    case "queue_play": {
      const i = w.queue.findIndex((q) => q.id === ev.itemId);
      if (i < 0) return { watch: w, noop: true };
      const [item] = w.queue.splice(i, 1);
      pushHistory(w, now);
      w.queueVersion += 1;
      setCurrent(w, item, true);
      playback = true;
      break;
    }
    default:
      return { error: "Unknown action" };
  }

  if (opId) {
    w.recentOps.push(opId);
    while (w.recentOps.length > MAX_OPS) w.recentOps.shift();
  }
  w.version += 1;
  if (playback) w.updatedAt = now;
  w.lastActor = userId;
  if (playback) w.lastAction = typeof ev.type === "string" ? ev.type : "";
  const m = w.members[userId] || { seen: now, fileName: "", fileSize: 0 };
  m.seen = now;
  if (playback && w.source === "local") { m.fileName = w.fileName; m.fileSize = w.fileSize; }
  w.members[userId] = m;
  return { watch: w };
}

function publicItem(q) {
  return {
    id: q.id,
    source: q.source,
    videoId: q.videoId,
    fileName: q.fileName,
    fileSize: q.fileSize,
    title: q.title || q.fileName,
    thumb: q.source === "youtube" ? thumbnailFor(q.videoId) : "",
    durationMs: q.durationMs,
    isLive: q.isLive,
    addedBy: q.addedBy,
    addedAt: q.addedAt,
  };
}

// What a phone is sent. Also carries the server clock so the phone can line its clock up.
// The queue is only included when the phone's copy is out of date (opts.knownQueueVersion),
// so the once-a-second poll stays tiny.
export function view(w, userId, partnerId, now, opts = {}) {
  normalize(w);
  const p = w.members[partnerId];
  const out = {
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
    lastAction: w.lastAction || "",
    source: w.source,
    videoId: w.videoId,
    title: w.title || w.fileName,
    thumb: w.source === "youtube" ? thumbnailFor(w.videoId) : "",
    isLive: w.isLive,
    addedBy: w.addedBy,
    sessionId: w.sessionId,
    ended: w.ended,
    autoplay: w.autoplay,
    queueVersion: w.queueVersion,
    queueLength: w.queue.length,
    hasPrevious: w.history.length > 0,
    upNext: w.queue.length > 0 ? publicItem(w.queue[0]) : null,
    partner: {
      online: !!p && now - p.seen <= ONLINE_MS,
      fileName: p ? p.fileName : "",
      fileSize: p ? p.fileSize : 0,
    },
  };
  if (opts.knownQueueVersion !== w.queueVersion) out.queue = w.queue.map(publicItem);
  return out;
}
