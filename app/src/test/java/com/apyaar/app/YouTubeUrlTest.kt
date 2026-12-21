package com.apyaar.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeUrlTest {
    private val id = "dQw4w9WgXcQ"

    @Test fun standardAndMobileLinks() {
        assertEquals(id, YouTubeUrl.parse("https://www.youtube.com/watch?v=$id"))
        assertEquals(id, YouTubeUrl.parse("https://youtube.com/watch?v=$id&t=42s&list=PL123"))
        assertEquals(id, YouTubeUrl.parse("https://m.youtube.com/watch?v=$id"))
        assertEquals(id, YouTubeUrl.parse("https://www.youtube.com/watch?feature=share&v=$id"))
    }

    @Test fun shortShortsLiveAndEmbedLinks() {
        assertEquals(id, YouTubeUrl.parse("https://youtu.be/$id?si=abc"))
        assertEquals(id, YouTubeUrl.parse("https://www.youtube.com/shorts/$id"))
        assertEquals(id, YouTubeUrl.parse("https://www.youtube.com/live/$id?feature=share"))
        assertEquals(id, YouTubeUrl.parse("https://www.youtube.com/embed/$id"))
    }

    @Test fun linkWithoutSchemeAndBareId() {
        assertEquals(id, YouTubeUrl.parse("youtu.be/$id"))
        assertEquals(id, YouTubeUrl.parse("  $id  "))
    }

    @Test fun otherSitesPlaylistsAndJunkAreRefused() {
        assertNull(YouTubeUrl.parse("https://evil.com/watch?v=$id"))
        assertNull(YouTubeUrl.parse("https://www.youtube.com.evil.com/watch?v=$id"))
        assertNull(YouTubeUrl.parse("https://www.youtube.com/playlist?list=PL123"))
        assertNull(YouTubeUrl.parse("https://www.youtube.com/@channel"))
        assertNull(YouTubeUrl.parse("https://www.youtube.com/watch?v=short"))
        assertNull(YouTubeUrl.parse("javascript:alert(1)"))
        assertNull(YouTubeUrl.parse("file:///etc/passwd"))
        assertNull(YouTubeUrl.parse(""))
        assertNull(YouTubeUrl.parse(null))
        assertNull(YouTubeUrl.parse("x".repeat(500)))
        assertNull(YouTubeUrl.parse("not a link at all"))
    }

    @Test fun idValidation() {
        assertTrue(YouTubeUrl.isValidId(id))
        assertFalse(YouTubeUrl.isValidId("$id!"))
        assertFalse(YouTubeUrl.isValidId("'; alert(1);//"))
        assertFalse(YouTubeUrl.isValidId(null))
    }
}
