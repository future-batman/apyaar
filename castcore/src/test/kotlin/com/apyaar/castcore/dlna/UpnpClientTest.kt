package com.apyaar.castcore.dlna

import com.apyaar.castcore.detection.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UpnpClientTest {

    private class Recorded(val url: String, val headers: Map<String, String>, val body: String)

    private class FakeTransport(
        private val reply: (String) -> HttpResult = { HttpResult(200, "<ok/>") },
        private val fail: Boolean = false,
    ) : HttpTransport {
        val posts = ArrayList<Recorded>()

        override fun get(url: String, maxBytes: Int): HttpResult = throw UnsupportedOperationException()

        override fun post(url: String, headers: Map<String, String>, body: String): HttpResult {
            posts.add(Recorded(url, headers, body))
            if (fail) throw IOException("no route")
            return reply(headers["SOAPACTION"] ?: "")
        }
    }

    private val av = UpnpService("urn:schemas-upnp-org:service:AVTransport:1", "http://192.168.1.20:9197/av")
    private val rc = UpnpService("urn:schemas-upnp-org:service:RenderingControl:1", "http://192.168.1.20:9197/rc")

    private fun device(withVolume: Boolean = true) = DlnaDevice(
        id = "uuid:1", name = "TV", manufacturer = null, model = null,
        location = "http://192.168.1.20:9197/d.xml", avTransport = av, renderingControl = if (withVolume) rc else null,
    )

    @Test
    fun setUriSendsAddressAndMetadata() {
        val t = FakeTransport()
        val r = UpnpClient(device(), t).setUri("https://e.com/a.mp4?x=1&y=2", "Cats & Dogs", MediaType.MP4)
        assertTrue(r.ok)
        val post = t.posts.single()
        assertEquals("http://192.168.1.20:9197/av", post.url)
        assertEquals("\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"", post.headers["SOAPACTION"])
        assertTrue(post.headers["Content-Type"]!!.startsWith("text/xml"))
        assertTrue(post.body.contains("<CurrentURI>https://e.com/a.mp4?x=1&amp;y=2</CurrentURI>"))
        // The metadata is XML inside XML, so it is escaped a second time.
        assertTrue(post.body.contains("&lt;dc:title&gt;Cats &amp;amp; Dogs&lt;/dc:title&gt;"))
    }

    @Test
    fun playPauseStopSeekSendTheRightActions() {
        val t = FakeTransport()
        val c = UpnpClient(device(), t)
        c.play()
        c.pause()
        c.stop()
        c.seek(65_000)
        val actions = t.posts.map { it.headers["SOAPACTION"]!!.substringAfter('#').trimEnd('"') }
        assertEquals(listOf("Play", "Pause", "Stop", "Seek"), actions)
        assertTrue(t.posts[0].body.contains("<Speed>1</Speed>"))
        assertTrue(t.posts[3].body.contains("<Unit>REL_TIME</Unit><Target>0:01:05</Target>"))
    }

    @Test
    fun readsTransportState() {
        val t = FakeTransport({ """<r><CurrentTransportState>PLAYING</CurrentTransportState></r>""".let { b -> HttpResult(200, b) } })
        assertEquals(TransportState.PLAYING, UpnpClient(device(), t).transportState())
    }

    @Test
    fun readsPositionAndDuration() {
        val t = FakeTransport({ HttpResult(200, "<r><RelTime>0:00:05</RelTime><TrackDuration>0:10:00</TrackDuration></r>") })
        val p = UpnpClient(device(), t).positionInfo()!!
        assertEquals(5_000L, p.positionMs)
        assertEquals(600_000L, p.durationMs)
    }

    @Test
    fun unknownPositionIsZero() {
        val t = FakeTransport({ HttpResult(200, "<r><RelTime>NOT_IMPLEMENTED</RelTime></r>") })
        val p = UpnpClient(device(), t).positionInfo()!!
        assertEquals(0L, p.positionMs)
        assertEquals(0L, p.durationMs)
    }

    @Test
    fun volumeUsesRenderingControl() {
        val t = FakeTransport({ HttpResult(200, "<r><CurrentVolume>37</CurrentVolume></r>") })
        val c = UpnpClient(device(), t)
        assertEquals(37, c.volume())
        assertTrue(c.setVolume(250).ok)
        assertEquals("http://192.168.1.20:9197/rc", t.posts.last().url)
        assertTrue(t.posts.last().body.contains("<DesiredVolume>100</DesiredVolume>"))
        assertTrue(t.posts.last().body.contains("<Channel>Master</Channel>"))
    }

    @Test
    fun volumeWithoutRenderingControl() {
        val c = UpnpClient(device(withVolume = false), FakeTransport())
        assertNull(c.volume())
        val r = c.setVolume(10)
        assertFalse(r.ok)
        assertTrue(r.error!!.contains("volume"))
    }

    @Test
    fun tvErrorsBecomeSentences() {
        val body = "<Fault><detail><UPnPError><errorCode>714</errorCode></UPnPError></detail></Fault>"
        val r = UpnpClient(device(), FakeTransport({ HttpResult(500, body) })).play()
        assertFalse(r.ok)
        assertEquals(714, r.errorCode)
        assertTrue(r.error!!.contains("does not support"))
    }

    @Test
    fun networkFailureIsReportedNotThrown() {
        val c = UpnpClient(device(), FakeTransport(fail = true))
        val r = c.play()
        assertFalse(r.ok)
        assertTrue(r.error!!.contains("Could not reach the TV"))
        assertNull(c.transportState())
        assertNull(c.positionInfo())
    }

    @Test
    fun failedStateQueryIsNull() {
        val c = UpnpClient(device(), FakeTransport({ HttpResult(500, "") }))
        assertNull(c.transportState())
    }
}
