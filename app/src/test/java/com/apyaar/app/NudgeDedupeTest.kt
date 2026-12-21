package com.apyaar.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NudgeDedupeTest {
    @Test fun aNewNudgeIsShownAndRemembered() {
        val (isNew, seen) = NudgeDedupe.check(emptyList(), "n1")
        assertTrue(isNew)
        assertEquals(listOf("n1"), seen)
    }

    @Test fun theSameNudgeTwiceIsShownOnce() {
        val (_, seen) = NudgeDedupe.check(emptyList(), "n1")
        val (isNew, after) = NudgeDedupe.check(seen, "n1")
        assertFalse(isNew)
        assertEquals(seen, after)
    }

    @Test fun aDifferentNudgeIsStillShown() {
        val (_, seen) = NudgeDedupe.check(emptyList(), "n1")
        assertTrue(NudgeDedupe.check(seen, "n2").first)
    }

    @Test fun onlyTheLastFewAreRemembered() {
        var seen = emptyList<String>()
        for (i in 1..25) seen = NudgeDedupe.check(seen, "n$i").second
        assertEquals(NudgeDedupe.KEEP, seen.size)
        assertEquals("n25", seen.last())
    }

    @Test fun aNudgeWithNoIdIsAlwaysShown() {
        assertTrue(NudgeDedupe.check(listOf("x"), "").first)
    }
}
