package com.apyaar.castcore.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaUrlTest {
    @Test
    fun classifiesMp4AndHls() {
        assertEquals(MediaType.MP4, MediaUrl.classify("https://cdn.example.com/a/movie.mp4"))
        assertEquals(MediaType.MP4, MediaUrl.classify("http://example.com/MOVIE.MP4?token=abc"))
        assertEquals(MediaType.HLS, MediaUrl.classify("https://example.com/live/index.m3u8"))
        assertEquals(MediaType.HLS, MediaUrl.classify("https://example.com/index.m3u8?x=1#t=5"))
    }

    @Test
    fun ignoresOtherFilesAndMisleadingQueries() {
        assertNull(MediaUrl.classify("https://example.com/page.html"))
        assertNull(MediaUrl.classify("https://example.com/seg1.ts"))
        assertNull(MediaUrl.classify("https://example.com/watch?file=movie.mp4"))
        assertNull(MediaUrl.classify("https://example.com/video"))
        assertNull(MediaUrl.classify("https://example.com/"))
    }

    @Test
    fun rejectsNonWebAddresses() {
        assertNull(MediaUrl.classify("blob:https://example.com/1234-5678"))
        assertNull(MediaUrl.classify("data:video/mp4;base64,AAAA"))
        assertNull(MediaUrl.classify("file:///sdcard/movie.mp4"))
        assertNull(MediaUrl.classify("javascript:alert(1)//a.mp4"))
        assertNull(MediaUrl.classify("ftp://example.com/a.mp4"))
    }

    @Test
    fun rejectsTooLongAddresses() {
        val longUrl = "https://example.com/" + "a".repeat(MediaUrl.MAX_URL_LENGTH) + ".mp4"
        assertNull(MediaUrl.classify(longUrl))
    }

    @Test
    fun elementWithMimeType() {
        assertEquals(
            ClassifiedMedia(MediaType.MP4, false),
            MediaUrl.classifyElement("https://e.com/v?id=1", "video/mp4"),
        )
        assertEquals(
            ClassifiedMedia(MediaType.HLS, false),
            MediaUrl.classifyElement("https://e.com/v?id=1", "application/x-mpegURL"),
        )
        assertEquals(
            ClassifiedMedia(MediaType.HLS, false),
            MediaUrl.classifyElement("https://e.com/v?id=1", "application/vnd.apple.mpegurl"),
        )
    }

    @Test
    fun elementWithKnownExtensionIgnoresMime() {
        assertEquals(
            ClassifiedMedia(MediaType.MP4, false),
            MediaUrl.classifyElement("https://e.com/a.mp4", ""),
        )
    }

    @Test
    fun elementWithoutHintsIsAGuess() {
        assertEquals(
            ClassifiedMedia(MediaType.MP4, true),
            MediaUrl.classifyElement("https://e.com/stream?id=7", ""),
        )
    }

    @Test
    fun unsupportedElementFormatsAreDropped() {
        assertNull(MediaUrl.classifyElement("https://e.com/a.webm", ""))
        assertNull(MediaUrl.classifyElement("https://e.com/a.mpd", ""))
        assertNull(MediaUrl.classifyElement("https://e.com/v?id=1", "video/webm"))
        assertNull(MediaUrl.classifyElement("blob:https://e.com/abc", ""))
        assertNull(MediaUrl.classifyElement("data:video/mp4;base64,AAAA", "video/mp4"))
    }

    @Test
    fun dedupeKeyIgnoresFragmentAndHostCase() {
        assertEquals(
            MediaUrl.dedupeKey("https://CDN.Example.com/a.mp4#t=10"),
            MediaUrl.dedupeKey("https://cdn.example.com/a.mp4"),
        )
    }

    @Test
    fun dedupeKeyKeepsPathAndQuery() {
        assertNotEquals(
            MediaUrl.dedupeKey("https://e.com/a.mp4?id=1"),
            MediaUrl.dedupeKey("https://e.com/a.mp4?id=2"),
        )
        assertNotEquals(
            MediaUrl.dedupeKey("https://e.com/a.mp4"),
            MediaUrl.dedupeKey("https://e.com/b.mp4"),
        )
        assertNotEquals(
            MediaUrl.dedupeKey("http://e.com/a.mp4"),
            MediaUrl.dedupeKey("https://e.com/a.mp4"),
        )
    }

    @Test
    fun hostAndFileNameForDisplay() {
        assertEquals("cdn.example.com:8080", MediaUrl.host("https://cdn.example.com:8080/a/b.mp4?x=1"))
        assertEquals("b.mp4", MediaUrl.fileName("https://cdn.example.com/a/b.mp4?x=1"))
        assertNull(MediaUrl.fileName("https://cdn.example.com/"))
        assertEquals("evil.com", MediaUrl.host("https://trusted.com@evil.com/x.mp4"))
    }

    @Test
    fun displayNamePrefersTitleThenPageTitleThenFile() {
        val base = DetectedVideo(
            url = "https://cdn.example.com/a/b.mp4",
            type = MediaType.MP4,
            source = DetectionSource.NETWORK,
        )
        assertEquals("My video", base.copy(title = "My video").displayName("Page"))
        assertEquals("Page", base.displayName("Page"))
        assertEquals("b.mp4", base.displayName(""))
    }

    @Test
    fun typeLabels() {
        val v = DetectedVideo("https://e.com/a", MediaType.MP4, source = DetectionSource.HTML5_ELEMENT)
        assertEquals("MP4", v.typeLabel)
        assertEquals("MP4 (guess)", v.copy(typeGuessed = true).typeLabel)
        assertEquals("HLS", v.copy(type = MediaType.HLS).typeLabel)
    }
}
