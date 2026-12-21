# Watch Together 3.0 (APYAAR 0.7.0)

This builds on Watch Together 2.0 (queue, YouTube, chat, full screen, heart button).

## What changed in 3.0

**Seeking and the black screen**
- After a jump, a phone no longer jumps again for 3 seconds. It speeds up or slows down a little instead.
- A jump aims a little ahead by how long jumps take on that phone, so it lands on the right moment.
- Small corrections use a faster kind of jump. Jumps you ask for stay exact.
- The last picture stays on screen while the new moment loads, and a spinner shows only while the video is really loading.
- The video view is handed the player cleanly when the screen changes.

**Queue**
- Drag the handle on a row to reorder. The new order is sent once, when you let go.

**Who controls the video**
- A line under the room title says things like "You paused" or "Anu moved the video".

**Safer commands**
- Play, pause, seek, next, previous, play-from-queue and play-YouTube carry a one-time id. If the connection drops and the app repeats one, the server does it only once.

**Reconnecting**
- When the connection returns, the phone says "Back online" and lines up with the room straight away.

**Heart button**
- Each heartbeat has its own id, so a repeat delivery by Firebase buzzes only once.
- The buzz follows the phone's own vibration settings (notification vibration, Do Not Disturb).
- If notifications are switched off for the app, a heartbeat still buzzes but shows no notification.

## What was checked, and what was not
- Server: 99 automated tests pass (including 5 new ones for "who controls" and repeat-safe commands).
- NOT checked: the Android app has not been compiled here and nothing has been tried on real phones. The first build on GitHub may report a few errors. Send the "SHORT ERROR SUMMARY" to fix them.
- The heart's confirmation means "Firebase accepted it for delivery". It does not mean the partner's phone has buzzed yet.

## Two-phone test list
Use the same video file on both phones (A and B).
1. A and B open the room, both pick the same file. A presses play. B starts too.
2. A pauses. B pauses. B plays. A plays.
3. A drags the bar forward. B follows, picture stays visible. Then back. Then B does the same.
4. Seek forward and back quickly many times on both phones. Picture must never stay black.
5. Turn Wi-Fi off on B for 20 seconds while A seeks and plays. Turn it on. B shows "Back online" and catches up.
6. YouTube: A pastes a normal video link and presses Play now. B sees it. Pause and seek from both sides.
7. YouTube live stream: add a live link. Play and pause are shared. Exact position is not.
8. Queue: add 3 videos. Drag to change the order on A. B must show the same order. Let one finish: both phones move on once.
9. Chat: send messages both ways while the video plays. The video must not stutter.
10. Full screen: go full screen, seek, open chat, close it, leave full screen. Playback continues.
11. Heart: tap the heart on A. B buzzes. Nothing opens on A. Tap twice quickly: only one buzz.
