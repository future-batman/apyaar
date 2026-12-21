package com.apyaar.app

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueReorderTest {
    private val list = listOf("a", "b", "c", "d")

    @Test fun movesAnItemDown() = assertEquals(listOf("b", "c", "a", "d"), QueueReorder.move(list, 0, 2))

    @Test fun movesAnItemUp() = assertEquals(listOf("a", "d", "b", "c"), QueueReorder.move(list, 3, 1))

    @Test fun movingToTheSamePlaceChangesNothing() = assertEquals(list, QueueReorder.move(list, 2, 2))

    @Test fun positionsOutsideTheListAreClamped() {
        assertEquals(listOf("b", "c", "d", "a"), QueueReorder.move(list, 0, 99))
        assertEquals(listOf("d", "a", "b", "c"), QueueReorder.move(list, 3, -5))
    }

    @Test fun badStartOrEmptyListIsLeftAlone() {
        assertEquals(list, QueueReorder.move(list, 9, 0))
        assertEquals(emptyList<String>(), QueueReorder.move(emptyList<String>(), 0, 0))
    }
}
