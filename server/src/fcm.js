// Sends push notifications through Firebase Cloud Messaging (HTTP v1 API).
// The Firebase service-account key lives only in a Cloudflare secret, never in the app.

const enc = new TextEncoder();

function b64url(input) {
  const bytes = typeof input === "string" ? enc.encode(input) : new Uint8Array(input);
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function pemToDer(pem) {
  const body = pem.replace(/-----[A-Z ]+-----/g, "").replace(/\s+/g, "");
  const bin = atob(body);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out.buffer;
}

export async function buildJwt(sa, nowSec) {
  const header = b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = b64url(JSON.stringify({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: nowSec,
    exp: nowSec + 3600,
  }));
  const key = await crypto.subtle.importKey(
    "pkcs8", pemToDer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, enc.encode(header + "." + claim));
  return header + "." + claim + "." + b64url(sig);
}

let cache = { token: null, exp: 0 };

async function getAccessToken(sa) {
  const now = Math.floor(Date.now() / 1000);
  if (cache.token && cache.exp - 60 > now) return cache.token;
  const jwt = await buildJwt(sa, now);
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: jwt,
    }),
  });
  if (!res.ok) throw new Error("Google token request failed: " + res.status + " " + (await res.text()));
  const j = await res.json();
  cache = { token: j.access_token, exp: now + (j.expires_in || 3000) };
  return cache.token;
}

// Returns { ok, gone, reason }. gone = true means the phone's token is no longer valid.
// opts.ttlSec: how long Firebase keeps the message for a phone that is off (default one day).
export async function sendFcm(env, deviceToken, data, opts = {}) {
  const ttl = Math.max(1, Math.min(Math.round(Number(opts.ttlSec)) || 86400, 86400));
  if (env.FCM_DRY_RUN === "1") return { ok: true, dry: true, ttl, data };
  if (!env.FIREBASE_SERVICE_ACCOUNT) return { ok: false, reason: "server_not_configured" };
  try {
    const sa = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT);
    const accessToken = await getAccessToken(sa);
    const res = await fetch(
      "https://fcm.googleapis.com/v1/projects/" + sa.project_id + "/messages:send",
      {
        method: "POST",
        headers: { Authorization: "Bearer " + accessToken, "Content-Type": "application/json" },
        body: JSON.stringify({
          message: { token: deviceToken, data, android: { priority: "HIGH", ttl: ttl + "s" } },
        }),
      });
    if (res.ok) return { ok: true };
    const text = await res.text();
    console.log("FCM error", res.status, text);
    const gone = res.status === 404 || /UNREGISTERED/.test(text);
    return { ok: false, gone, reason: "fcm_" + res.status };
  } catch (e) {
    console.log("FCM exception", String(e));
    return { ok: false, reason: "fcm_exception" };
  }
}
