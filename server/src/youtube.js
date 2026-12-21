// YouTube helpers for Watch together. Pure except lookupYouTube, which takes the fetch function
// as a parameter so it can be tested without a network.
//
// We never download or proxy any video. The server only (1) checks that a link really is a
// YouTube video, (2) asks YouTube's public oEmbed endpoint whether the video can be embedded and
// what it is called. Playback itself happens inside YouTube's own IFrame player on each phone.

const ID_RE = /^[A-Za-z0-9_-]{11}$/;

export function isValidVideoId(id) {
  return typeof id === "string" && ID_RE.test(id);
}

const HOSTS = new Set([
  "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com",
  "youtube-nocookie.com", "www.youtube-nocookie.com", "youtu.be", "www.youtu.be",
]);

// Accepts a pasted link or a bare 11-character video id. Returns the id, or null.
// Supports: watch?v=, youtu.be/, /shorts/, /live/, /embed/, /v/. Playlists and channels are refused.
export function parseYouTubeInput(input) {
  if (typeof input !== "string") return null;
  const text = input.trim();
  if (!text || text.length > 300) return null;
  if (isValidVideoId(text)) return text;
  let url;
  try {
    url = new URL(/^https?:\/\//i.test(text) ? text : "https://" + text);
  } catch {
    return null;
  }
  if (url.protocol !== "https:" && url.protocol !== "http:") return null;
  const host = url.hostname.toLowerCase();
  if (!HOSTS.has(host)) return null;
  const parts = url.pathname.split("/").filter(Boolean);
  let id = null;
  if (host === "youtu.be" || host === "www.youtu.be") {
    id = parts[0] || null;
  } else if (parts[0] === "watch") {
    id = url.searchParams.get("v");
  } else if (["shorts", "live", "embed", "v"].includes(parts[0])) {
    id = parts[1] || null;
  }
  return isValidVideoId(id) ? id : null;
}

export function thumbnailFor(videoId) {
  return isValidVideoId(videoId) ? "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg" : "";
}

// Asks YouTube whether this video exists and allows embedding.
// Returns { ok: true, title } or { ok: false, reason, unknown? }.
//  - 404: no such video.            - 401/403: private, or the owner disabled embedding.
//  - any other failure (network, timeout, 5xx): unknown = true. The caller decides what to do;
//    the phone's own player still reports the real error if the video cannot be played.
export async function lookupYouTube(videoId, fetchImpl = fetch) {
  if (!isValidVideoId(videoId)) return { ok: false, reason: "That is not a valid YouTube video link" };
  const watchUrl = "https://www.youtube.com/watch?v=" + videoId;
  const api = "https://www.youtube.com/oembed?format=json&url=" + encodeURIComponent(watchUrl);
  try {
    const res = await fetchImpl(api, { signal: AbortSignal.timeout(4000) });
    if (res.status === 404) return { ok: false, reason: "That video was not found. It may have been removed." };
    if (res.status === 401 || res.status === 403) {
      return { ok: false, reason: "That video is private or the owner does not allow it to play outside YouTube." };
    }
    if (!res.ok) return { ok: false, unknown: true, reason: "Could not check that video right now" };
    const j = await res.json();
    const title = typeof j.title === "string" ? j.title.replace(/[\u0000-\u001f\u007f]/g, " ").trim().slice(0, 200) : "";
    return { ok: true, title: title || "YouTube video" };
  } catch {
    return { ok: false, unknown: true, reason: "Could not check that video right now" };
  }
}
