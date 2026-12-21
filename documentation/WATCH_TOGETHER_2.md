# Watch Together 2.0 and the heartbeat button (APYAAR 0.6.0)

## What changed

**Watch room** (`WatchTogetherScreen`, `WatchTogetherViewModel`)
- Downloaded videos (as before) **and YouTube** videos / Shorts / eligible live streams, in one room.
- Shared queue (add, remove, reorder with up/down arrows, play now, clear), autoplay on/off.
- Full screen that reuses the same player (nothing is rebuilt, so nothing restarts).
- Live chat in a bottom sheet (portrait) or a side panel over the video (full screen).
- Top heart is now an instant heartbeat (see below). The Nudge tab and the Home "Send a nudge" tile still open the full composer.

**Server** (`server/src`)
- `watch.js`: YouTube source, queue, history, autoplay, `sessionId`, once-only "ended" handling.
- `youtube.js`: link parsing + embeddability check (YouTube's public oEmbed endpoint, no API key).
- `chat.js` + new routes in `index.js`: chat.
- `/nudge` accepts `kind: "heartbeat"`.

## Routes

| Route | Purpose |
|---|---|
| `GET /watch/state?partner=&qv=` | Existing poll. Now also returns source, videoId, sessionId, autoplay, `upNext`, `chatLatest`, and the queue only when `qv` is out of date. |
| `POST /watch/event` | Existing. New `type`s: `yt_play`, `queue_add`, `queue_remove`, `queue_move`, `queue_clear`, `queue_play`, `next`, `prev`, `ended`, `autoplay`, `meta`. |
| `GET /watch/queue?partner=` | New. Read the queue on its own. |
| `GET /watch/chat?partner=&after=` | New. `after=0` gives the last 50; otherwise only newer messages. |
| `POST /watch/chat` | New. `{partnerId, text, clientId}`. |
| `POST /nudge` | Existing. `kind:"heartbeat"` needs no message. |

Queue changes go through the existing `/watch/event` instead of separate `POST/DELETE /watch/queue` routes. That keeps one rate limit, one conflict check and one place that bumps the version.

## Why two phones can't fight each other
- Every change bumps `version`; phones ignore older answers.
- Every video gets a `sessionId`. Pause/seek/next/prev carry the one the phone was looking at; if the room has moved on, the server answers `noop` and nothing changes.
- A phone only reports "my video ended" (with the sessionId). The server accepts the first report per video; the second is ignored. Phones never advance the queue themselves.
- Queue edits never touch `positionMs`/`updatedAt`, so editing the queue cannot make a playing video jump.
- Queue adds carry an `opId`, so a retry after a bad connection is applied once. Chat messages carry a `clientId` for the same reason.

Queue rule: the queue holds only what is *up next*. When a video finishes it moves to history; the next one leaves the queue and becomes current. "Previous" returns to the last video and puts the current one back at the front of the queue.

## Database migration
None to run by hand. Nothing existing is altered or deleted.
- New table `watch_chat` (+ two indexes) is created by `CREATE TABLE IF NOT EXISTS` the first time the Worker starts.
- Rooms saved by the old server are upgraded in memory when loaded (`normalize`) and saved in the new shape the next time they change.
- No new Durable Object class, so **no** new `[[migrations]]` tag in `wrangler.toml`.

## Deploy the Worker
Your repo already deploys on every push that touches `server/**` (workflow *APYAAR server*), and it runs the server tests first; a failing test stops the deploy.
1. Copy the changed project into your GitHub repo and push to `main`.
2. Open **Actions → APYAAR server**; wait for green. The log prints your server address.

Manual alternative:
```
cd server
node --test test/*.test.js        # needs Node 22 or newer
npx wrangler@4.169.1 deploy
```
No new secrets or paid services are needed.

## Build the APK
Push to `main`; **Actions → APYAAR build** builds `app-debug.apk` and publishes it as a release (needs your existing `GOOGLE_SERVICES_JSON` secret). The build also runs the new app unit tests (a test failure does not block the APK). Install the APK on both phones.
Locally: `gradle assembleDebug` (Gradle 8.9, JDK 17), with `app/google-services.json` in place.

## Not changed
No new Android permissions. No new libraries except `junit` for tests. The YouTube player uses the system WebView.

## Honest status

Verified in this environment:
- Server: 94 automated tests pass, including end-to-end tests of the real Worker code on a real SQLite database with two partners and an outsider (membership checks, queue, ended-once, chat, retries, spam limits, heartbeat, old-data compatibility). Deliberately breaking two safeguards made the tests fail, as they should.

**Not verified here (no Android SDK or network in the build environment):**
- The Android code has **not been compiled**. I reviewed it carefully and ran structural checks, but expect that the first CI build may report a few compile errors. Send me the "SHORT ERROR SUMMARY" from the build log and I'll fix them.
- The Kotlin unit tests are written but have **not been run**.
- Nothing has been tested on two real phones. Use the checklist below.

## Two-phone test checklist (your Part I)
Local video: both pick the same file; A plays; B follows; A pauses; B seeks.
YouTube: A pastes a link, Play now; B sees it start. Pause/seek from either side. Add 3 videos, reorder, remove one, play one now, let one finish: both phones must move on **exactly once**.
Autoplay OFF: finish a video, the banner "Up next" appears, Play next works.
Chat: send both ways; close/reopen; turn Wi-Fi off on one phone, send 2 messages from the other, turn it on: they appear.
Full screen: enter, rotate, open chat and queue, exit: the video must not restart. Back exits full screen first.
Heart: tap it: partner buzzes the heartbeat pattern, no sheet opens. Partner offline: the sender sees an error if the server cannot hand it to Firebase; otherwise Firebase holds it for 10 minutes. No partner paired: a short message appears.

## Platform limits you should know about
- **Error 153:** YouTube now rejects embeds that send no Referer. The player page is loaded with a base URL (`PLAYER_ORIGIN` in `YouTubePlayer.kt`). If a video shows "YouTube could not start its player", that constant is the first thing to check on a real device.
- **Embedding:** only videos whose owners allow embedding play. The server checks this when a link is added; private/removed/no-embed videos are refused with a clear message. Age- and region-restricted videos may also be refused. If YouTube's check is unreachable, the video is accepted and the phone's own player reports any error.
- **Ads and controls:** the player runs YouTube's own ads; nothing is blocked or downloaded. Each phone may see different ads, which can cause brief pauses. YouTube's own controls are hidden (a supported option) and replaced by shared controls. In full screen, the first tap on a YouTube video shows APYAAR's controls; later taps reach YouTube (so ad buttons work).
- **Sync accuracy:** YouTube cannot change speed in fine steps, so it is only corrected by a jump when more than ~2.5 s off (at most every 8 s). Expect roughly 1–2 s difference, not frame-perfect.
- **Live streams:** there is no shared position. Play/pause and the stream are shared and each phone is nudged back to the live edge when 15 s behind. Live detection uses the player's `isLive` flag (undocumented but widely used) plus "length 0 while playing". The UI says exact sync is not possible.
- **Local videos in a queue:** each of you must choose your own copy. A phone remembers files it opened in the current session and loads them automatically when their turn comes; otherwise it asks.
- **Chat** has no push notification when the partner is away from the room; messages are saved and appear the next time the room is opened. Unread counts are remembered on the phone.
- **Heartbeat when the partner is offline:** Firebase keeps it for 10 minutes (so a heartbeat is never delivered hours late).

## Heads-up about `.github/workflows/apyaar-update-4 (1).yml`
It is a one-off "Ludo / heartbeat" installer that was never applied (there is no `.apyaar-update-4` marker file). If someone runs it by hand it will overwrite `Navigation.kt`, `NudgeViewModel.kt` and others with older versions and undo this upgrade. Don't run it, or delete it.
