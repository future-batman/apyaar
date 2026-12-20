package com.apyaar.app

import kotlin.math.abs

/** Pure sync logic, no Android classes, so it is easy to unit test. */
object SyncMath {
    const val HARD_SEEK_MS = 2000L      // drift bigger than this: jump
    const val SOFT_START_MS = 300L      // drift bigger than this: speed up / slow down
    const val SOFT_STOP_MS = 120L       // stop speed correction once drift is below this
    const val EXPLICIT_SEEK_MS = 600L   // after a play/pause/seek event, jump if off by more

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
