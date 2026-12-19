package com.apyaar.castcore.local

import org.junit.Assert.assertEquals
import org.junit.Test

class HttpRangeTest {
    private fun partial(h: String?, size: Long) = (HttpRange.parse(h, size) as HttpRange.Result.Partial).range

    @Test fun noHeaderMeansWholeFile() = assertEquals(HttpRange.Result.Whole, HttpRange.parse(null, 100))

    @Test fun normalRange() = assertEquals(ByteRange(0, 49), partial("bytes=0-49", 100))

    @Test fun openEnded() = assertEquals(ByteRange(10, 99), partial("bytes=10-", 100))

    @Test fun lastBytes() = assertEquals(ByteRange(90, 99), partial("bytes=-10", 100))

    @Test fun endIsClamped() = assertEquals(ByteRange(50, 99), partial("bytes=50-9999", 100))

    @Test fun lengthIsInclusive() = assertEquals(50L, ByteRange(0, 49).length)

    @Test fun badRangesAreRejected() {
        for (h in listOf("bytes=100-", "bytes=5-2", "bytes=a-b", "items=0-1", "bytes=0-1,5-6", "bytes=-0", "bytes=")) {
            assertEquals(h, HttpRange.Result.Invalid, HttpRange.parse(h, 100))
        }
    }

    @Test fun emptyFileIsRejected() = assertEquals(HttpRange.Result.Invalid, HttpRange.parse("bytes=0-1", 0))
}
