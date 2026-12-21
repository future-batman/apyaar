package com.apyaar.app

import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeErrorTest {
    @Test fun everyKnownErrorHasAFriendlySentence() {
        for (code in listOf(2, 5, 100, 101, 150, 153)) {
            assertTrue(code.toString(), youtubeErrorMessage(code).length > 20)
        }
    }

    @Test fun embeddingAndRestrictionErrorsSayWhy() {
        assertTrue(youtubeErrorMessage(101).contains("does not allow", ignoreCase = true))
        assertTrue(youtubeErrorMessage(150).contains("restricted", ignoreCase = true))
        assertTrue(youtubeErrorMessage(100).contains("private", ignoreCase = true))
    }

    @Test fun unknownCodesStillGetAMessage() = assertTrue(youtubeErrorMessage(999).contains("999"))
}
