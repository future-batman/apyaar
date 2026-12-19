package com.apyaar.castcore.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlUtilsTest {
    @Test
    fun emptyInputGoesHome() {
        assertEquals(UrlUtils.HOME_URL, UrlUtils.toUrl(""))
        assertEquals(UrlUtils.HOME_URL, UrlUtils.toUrl("   "))
    }

    @Test
    fun fullWebUrlsAreKept() {
        assertEquals("https://example.com/a?b=1", UrlUtils.toUrl("https://example.com/a?b=1"))
        assertEquals("http://example.com", UrlUtils.toUrl("  http://example.com  "))
    }

    @Test
    fun bareDomainsGetHttps() {
        assertEquals("https://example.com", UrlUtils.toUrl("example.com"))
        assertEquals("https://example.com/video.mp4", UrlUtils.toUrl("example.com/video.mp4"))
        assertEquals("https://sub.example.co.uk", UrlUtils.toUrl("sub.example.co.uk"))
    }

    @Test
    fun localAddressesGetHttps() {
        assertEquals("https://localhost:8080", UrlUtils.toUrl("localhost:8080"))
        assertEquals("https://192.168.1.5:8000/x", UrlUtils.toUrl("192.168.1.5:8000/x"))
    }

    @Test
    fun plainTextBecomesSearch() {
        assertEquals(
            "https://duckduckgo.com/?q=funny+cat+videos",
            UrlUtils.toUrl("funny cat videos"),
        )
        assertTrue(UrlUtils.toUrl("hello").startsWith("https://duckduckgo.com/?q="))
    }

    @Test
    fun dangerousSchemesAreNeverLoadedDirectly() {
        for (input in listOf("javascript:alert(1)", "file:///etc/passwd", "data:text/html,hi", "ftp://x.com/a")) {
            val url = UrlUtils.toUrl(input)
            assertTrue("$input -> $url", url.startsWith("https://duckduckgo.com/?q="))
        }
    }

    @Test
    fun httpUrlWithSpacesIsSearch() {
        assertTrue(UrlUtils.toUrl("http://exa mple.com").startsWith("https://duckduckgo.com/?q="))
    }

    @Test
    fun isWebUrlOnlyAcceptsHttpAndHttps() {
        assertTrue(UrlUtils.isWebUrl("HTTP://example.com"))
        assertTrue(UrlUtils.isWebUrl("https://example.com"))
        assertFalse(UrlUtils.isWebUrl("javascript:alert(1)"))
        assertFalse(UrlUtils.isWebUrl("intent://scan/#Intent;end"))
        assertFalse(UrlUtils.isWebUrl("about:blank"))
    }
}
