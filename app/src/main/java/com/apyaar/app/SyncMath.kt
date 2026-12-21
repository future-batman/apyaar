package com.apyaar.app

import kotlin.math.abs

/** Pure sync logic, no Android classes, so it is easy to unit test. */
object SyncMath {
    // The rules below are ported from SyncPlay (https://github.com/Syncplay/syncplay, Apache License 2.0),
    // see syncplay/constants.py and syncplay/client.py. Numbers are SyncPlay's, converted to milliseconds.
    const val REWIND_MS = 4000L              // SyncPlay DEFAULT_REWIND_THRESHOLD: ahead by more than this -> jump back
    const val FASTFORWARD_MS = 5000L         // SyncPlay DEFAULT_FASTFORWARD_THRESHOLD: behind by more than this -> jump forward
    const val FASTFORWARD_EXTRA_MS = 250L    // SyncPlay FASTFORWARD_EXTRA_TIME: land a little ahead
    const val FASTFORWARD_BEHIND_MS = 1750L  // SyncPlay FASTFORWARD_BEHIND_THRESHOLD: slightly behind...
    const val FASTFORWARD_RESET_MS = 3000L   // SyncPlay FASTFORWARD_RESET_THRESHOLD: ...for this long -> jump forward
    const val SLOWDOWN_KICKIN_MS = 1500L     // SyncPlay DEFAULT_SLOWDOWN_KICKIN_THRESHOLD: ahead by more -> slow down
    const val SLOWDOWN_RESET_MS = 100L       // SyncPlay SLOWDOWN_RESET_THRESHOLD: back to normal speed below this
    const val SLOWDOWN_RATE = 0.95f          // SyncPlay SLOWDOWN_RATE
    const val EXPLICIT_SEEK_MS = 1000L       // SyncPlay SEEK_THRESHOLD: after a play/pause/seek event, jump if off by more

    // YouTube's player cannot change speed in small steps and may show ads, so it is only ever
    // corrected by an occasional jump, and never more often than the cooldown allows.
    const val YT_EXPLICIT_SEEK_MS = 1500L   // after a play/pause/seek event, jump if off by more
    const val YT_HARD_SEEK_MS = FASTFORWARD_MS  // while playing, jump forward if behind by more than this (SyncPlay)
    const val YT_REWIND_MS = REWIND_MS          // while playing, jump back if ahead by more than this (SyncPlay)
    const val YT_SEEK_COOLDOWN_MS = 8000L   // ...but not more often than this
    const val LIVE_EDGE_TOLERANCE_MS = 15000L // live stream: jump to the live edge if this far behind
    const val LIVE_EDGE_COOLDOWN_MS = 20000L

    /** Where the video should be right now according to the room. */
    fun expectedPositionMs(s: WatchState, serverNowMs: Long): Long {
        if (!s.playing) return s.positionMs
        val elapsed = (serverNowMs - s.updatedAtServerMs).coerceAtLeast(0L)
        return s.positionMs + (elapsed * s.rate).toLong()
    }

    sealed class Correction {
        object None : Correction()
        data class Speed(val rate: Float) : Correction()
        data class Seek(val toMs: Long) : Correction()
    }

    /** Where a YouTube video should jump to, or null if it is close enough (or jumped very recently). */
    fun youtubeSeekTarget(playerMs: Long, expectedMs: Long, msSinceLastSeek: Long): Long? {
        if (msSinceLastSeek < YT_SEEK_COOLDOWN_MS) return null
        val drift = playerMs - expectedMs // positive = ahead
        return when {
            drift > YT_REWIND_MS -> expectedMs.coerceAtLeast(0L)
            -drift > YT_HARD_SEEK_MS -> (expectedMs + FASTFORWARD_EXTRA_MS).coerceAtLeast(0L)
            else -> null
        }
    }

    /** True when a live stream has fallen far enough behind the live edge to be worth jumping forward. */
    fun liveEdgeSeekNeeded(positionMs: Long, durationMs: Long, msSinceLastSeek: Long): Boolean {
        if (durationMs <= 0L || msSinceLastSeek < LIVE_EDGE_COOLDOWN_MS) return false
        return durationMs - positionMs > LIVE_EDGE_TOLERANCE_MS
    }

    // After a jump the video needs a moment to load and draw. Jumping again before it has settled is what
    // used to leave the screen black, so nothing may jump again for this long.
    const val SEEK_SETTLE_MS = 3000L
    // A jump takes time to finish. We aim a little ahead by that time so we land on the right moment.
    const val MAX_SEEK_LEAD_MS = 3000L

    /**
     * Same as [correction], with the "do not jump again right after a jump" rule.
     * [msSinceLastSeek] is the time since this phone last jumped; [seekLeadMs] is how long a jump takes here;
     * [behindForMs] is how long this phone has been slightly behind (0 if it is not).
     */
    fun localCorrection(
        playerMs: Long,
        expectedMs: Long,
        alreadyAdjusting: Boolean,
        msSinceLastSeek: Long,
        seekLeadMs: Long,
        behindForMs: Long = 0L
    ): Correction {
        val c = correction(playerMs, expectedMs, alreadyAdjusting, behindForMs)
        if (c !is Correction.Seek) return c
        if (msSinceLastSeek < SEEK_SETTLE_MS) {
            // Still settling after the last jump: only slow down if ahead, otherwise just wait.
            return if (playerMs > expectedMs) Correction.Speed(SLOWDOWN_RATE) else Correction.None
        }
        val lead = seekLeadMs.coerceIn(0L, MAX_SEEK_LEAD_MS)
        return Correction.Seek((c.toMs + lead).coerceAtLeast(0L))
    }

    /** SyncPlay's rules: ahead a lot -> jump back; ahead a little -> slow down; far behind (or behind for a while) -> jump forward. */
    fun correction(playerMs: Long, expectedMs: Long, alreadyAdjusting: Boolean, behindForMs: Long = 0L): Correction {
        val drift = playerMs - expectedMs // positive = this phone is ahead
        return when {
            drift > REWIND_MS -> Correction.Seek(expectedMs.coerceAtLeast(0L))
            -drift > FASTFORWARD_MS -> Correction.Seek((expectedMs + FASTFORWARD_EXTRA_MS).coerceAtLeast(0L))
            -drift > FASTFORWARD_BEHIND_MS && behindForMs >= FASTFORWARD_RESET_MS ->
                Correction.Seek((expectedMs + FASTFORWARD_EXTRA_MS).coerceAtLeast(0L))
            drift > SLOWDOWN_KICKIN_MS || (alreadyAdjusting && drift > SLOWDOWN_RESET_MS) ->
                Correction.Speed(SLOWDOWN_RATE)
            else -> Correction.None
        }
    }
}

/** Estimates (server clock - phone clock) using the lowest-latency recent samples. */
class ClockSync {
    private data class Sample(val rtt: Long, val offset: Long)

    private val samples = ArrayDeque<Sample>()

    @Volatile
    var offsetMs: Long = 0L
        private set

    fun addSample(sentAtMs: Long, receivedAtMs: Long, serverTimeMs: Long) {
        val rtt = receivedAtMs - sentAtMs
        if (rtt < 0) return
        val offset = serverTimeMs - (sentAtMs + receivedAtMs) / 2
        samples.addLast(Sample(rtt, offset))
        if (samples.size > 8) samples.removeFirst()
        offsetMs = samples.minByOrNull { it.rtt }!!.offset
    }

    fun serverNow(): Long = System.currentTimeMillis() + offsetMs
}
