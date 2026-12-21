package com.apyaar.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeartRoutingTest {
    @Test fun nobodyPairedMeansNoTarget() = assertNull(HeartRouting.targetId(emptyList(), null))

    @Test fun onePartnerIsUsedDirectly() {
        assertEquals("a", HeartRouting.targetId(listOf("a"), null))
        assertEquals("a", HeartRouting.targetId(listOf("a"), "a"))
    }

    @Test fun severalPartnersNeedAChoice() {
        assertNull(HeartRouting.targetId(listOf("a", "b"), null))
        assertEquals("b", HeartRouting.targetId(listOf("a", "b"), "b"))
    }

    @Test fun aStaleSelectionIsNeverUsed() {
        assertNull(HeartRouting.targetId(listOf("a", "b"), "gone"))
        assertEquals("a", HeartRouting.targetId(listOf("a"), "gone"))
    }
}
