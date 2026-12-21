package com.apyaar.app

import kotlin.math.abs

/** Pure sync logic, no Android classes, so it is easy to unit test. */
object SyncMath {
    const val HARD_SEEK_MS = 2000L      // drift bigger than this: jump
    const val SOFT_START_MS = 300L      // drift bigger than this: speed up / slow down
    const val SOFT_STOP_MS = 120L       // stop speed correction once drift is below this
    const val EXPLICIT_SEEK_MS = 600L   // after a play/pause/seek event, jump if off by more

    // YouTube's player cannot change speed in small steps and may show ads, so it is only ever
    // corrected by an occasional jump, and never more often than the cooldown allows.
    const val YT_EXPLICIT_SEEK_MS = 1500L   // after a play/pause/seek event, jump if off by more
    const val YT_HARD_SEEK_MS = 2500L       // while playing, jump if off by more than this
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
        return if (abs(playerMs - expectedMs) > YT_HARD_SEEK_MS) expectedMs.coerceAtLeast(0L) else null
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
     * [msSinceLastSeek] is the time since this phone last jumped; [seekLeadMs] is how long a jump takes here.
     */
    fun localCorrection(
        playerMs: Long,
        expectedMs: Long,
        alreadyAdjusting: Boolean,
        msSinceLastSeek: Long,
        seekLeadMs: Long
    ): Correction {
        val c = correction(playerMs, expectedMs, alreadyAdjusting)
        if (c !is Correction.Seek) return c
        if (msSinceLastSeek < SEEK_SETTLE_MS) {
            return Correction.Speed(if (playerMs > expectedMs) 0.94f else 1.06f)
        }
        val lead = seekLeadMs.coerceIn(0L, MAX_SEEK_LEAD_MS)
        return Correction.Seek((expectedMs + lead).coerceAtLeast(0L))
    }

    fun correction(playerMs: Long, expectedMs: Long, alreadyAdjusting: Boolean): Correction {
        val drift = playerMs - expectedMs // positive = this phone is ahead
        val size = abs(drift)
        return when {
            size > HARD_SEEK_MS -> Correction.Seek(expectedMs.coerceAtLeast(0L))
            size > SOFT_START_MS || (alreadyAdjusting && size > SOFT_STOP_MS) ->
                Correction.Speed(if (drift > 0) 0.94f else 1.06f)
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
