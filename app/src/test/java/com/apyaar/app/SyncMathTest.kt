package com.apyaar.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMathTest {
    @Test fun expectedPositionWhilePlayingAdvancesWithTheServerClock() {
        val s = WatchState(playing = true, positionMs = 10_000, updatedAtServerMs = 1_000)
        assertEquals(15_000L, SyncMath.expectedPositionMs(s, 6_000))
    }

    @Test fun expectedPositionWhilePausedStaysPut() {
        val s = WatchState(playing = false, positionMs = 10_000, updatedAtServerMs = 1_000)
        assertEquals(10_000L, SyncMath.expectedPositionMs(s, 60_000))
    }

    @Test fun youtubeOnlyJumpsWhenFarOff() {
        assertNull(SyncMath.youtubeSeekTarget(10_000, 11_000, 60_000))   // 1 s off: leave it
        assertNull(SyncMath.youtubeSeekTarget(10_000, 12_400, 60_000))   // 2.4 s off: still fine
        assertEquals(15_000L, SyncMath.youtubeSeekTarget(10_000, 15_000, 60_000))
        assertEquals(0L, SyncMath.youtubeSeekTarget(10_000, -500, 60_000))
    }

    @Test fun youtubeNeverJumpsTwiceInARow() {
        assertNull(SyncMath.youtubeSeekTarget(10_000, 30_000, 1_000))
        assertNull(SyncMath.youtubeSeekTarget(10_000, 30_000, SyncMath.YT_SEEK_COOLDOWN_MS - 1))
        assertEquals(30_000L, SyncMath.youtubeSeekTarget(10_000, 30_000, SyncMath.YT_SEEK_COOLDOWN_MS))
    }

    @Test fun liveStreamJumpsToTheEdgeOnlyWhenFarBehind() {
        assertFalse(SyncMath.liveEdgeSeekNeeded(95_000, 100_000, 60_000))   // 5 s behind
        assertTrue(SyncMath.liveEdgeSeekNeeded(60_000, 100_000, 60_000))    // 40 s behind
        assertFalse(SyncMath.liveEdgeSeekNeeded(60_000, 100_000, 1_000))    // jumped a moment ago
        assertFalse(SyncMath.liveEdgeSeekNeeded(0, 0, 60_000))              // length unknown
    }

    @Test fun existingLocalVideoCorrectionIsUnchanged() {
        assertEquals(SyncMath.Correction.None, SyncMath.correction(10_000, 10_100, false))
        assertTrue(SyncMath.correction(10_000, 12_500, false) is SyncMath.Correction.Seek)
        val slow = SyncMath.correction(11_000, 10_500, false) as SyncMath.Correction.Speed
        assertEquals(0.94f, slow.rate, 0.0001f)
    }

    @Test fun noSecondJumpRightAfterAJump() {
        // 5 s off would normally mean "jump", but we jumped 1 s ago: only speed up / slow down.
        val c = SyncMath.localCorrection(10_000, 15_000, false, 1_000, 800)
        assertTrue(c is SyncMath.Correction.Speed)
        assertEquals(1.06f, (c as SyncMath.Correction.Speed).rate, 0.0001f)
        val ahead = SyncMath.localCorrection(20_000, 15_000, false, 1_000, 800) as SyncMath.Correction.Speed
        assertEquals(0.94f, ahead.rate, 0.0001f)
    }

    @Test fun jumpAimsAheadByHowLongAJumpTakes() {
        val c = SyncMath.localCorrection(10_000, 15_000, false, 60_000, 1_200) as SyncMath.Correction.Seek
        assertEquals(16_200L, c.toMs)
    }

    @Test fun jumpLeadIsCappedAndNeverNegative() {
        val big = SyncMath.localCorrection(0, 15_000, false, 60_000, 99_000) as SyncMath.Correction.Seek
        assertEquals(15_000L + SyncMath.MAX_SEEK_LEAD_MS, big.toMs)
        val neg = SyncMath.localCorrection(30_000, 0, false, 60_000, -5) as SyncMath.Correction.Seek
        assertEquals(0L, neg.toMs)
    }

    @Test fun smallDriftIsNotAffectedByTheJumpRule() {
        assertEquals(SyncMath.Correction.None, SyncMath.localCorrection(10_000, 10_100, false, 100, 500))
    }
}
