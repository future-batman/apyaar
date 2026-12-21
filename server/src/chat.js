// Watch-room chat helpers. Pure functions: no database, no network.

export const MAX_CHAT_CHARS = 500;     // longest message
export const CHAT_KEEP = 500;          // messages kept per room; older ones are deleted
export const CHAT_FIRST_PAGE = 50;     // sent when a phone opens the chat for the first time
export const CHAT_PAGE_MAX = 100;      // most messages sent in one answer

// Cleans a message: no control characters (a single line break is kept), no runs of blank lines,
// and at most MAX_CHAT_CHARS characters (counted as characters, so an emoji is never cut in half).
export function cleanChat(value) {
  if (typeof value !== "string") return "";
  const text = value
    .replace(/\r\n?/g, "\n")
    .replace(/[\u0000-\u0009\u000b-\u001f\u007f]/g, " ")
    .replace(/\n{3,}/g, "\n\n")
    .trim();
  return Array.from(text).slice(0, MAX_CHAT_CHARS).join("");
}

// The phone makes a random id for every message it sends, so a retry after a bad connection
// cannot post the same message twice.
export function validClientId(id) {
  return typeof id === "string" && /^[A-Za-z0-9_-]{8,40}$/.test(id);
}
