package com.apyaar.castcore.dlna

import com.apyaar.castcore.detection.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpnpProtocolTest {

    // ---- SSDP -----------------------------------------------------------------

    @Test
    fun parsesAnSsdpAnswer() {
        val text = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLocation: http://192.168.1.20:9197/dmr\r\n" +
            "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\nUSN: uuid:abc::urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
        val r = SsdpParser.parseResponse(text)
        assertNotNull(r)
        assertEquals("http://192.168.1.20:9197/dmr", r!!.location)
        assertEquals("urn:schemas-upnp-org:device:MediaRenderer:1", r.st)
        assertTrue(r.usn!!.startsWith("uuid:abc"))
    }

    @Test
    fun keepsTheServerHeaderForReports() {
        val r = SsdpParser.parseResponse("HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.20/d.xml\r\nSERVER: Linux/4.1 UPnP/1.0 Samsung\u0000\r\n\r\n")
        assertEquals("Linux/4.1 UPnP/1.0 Samsung", r!!.server)
        assertNull(SsdpParser.parseResponse("HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.20/d.xml\r\n\r\n")!!.server)
    }

    @Test
    fun rejectsOtherSsdpMessages() {
        assertNull(SsdpParser.parseResponse(""))
        assertNull(SsdpParser.parseResponse("garbage"))
        assertNull(SsdpParser.parseResponse("NOTIFY * HTTP/1.1\r\nLOCATION: http://192.168.1.20/d.xml\r\n\r\n"))
        assertNull(SsdpParser.parseResponse("HTTP/1.1 200 OK\r\nST: x\r\n\r\n"))
        assertNull(SsdpParser.parseResponse("HTTP/1.1 200 OK\r\nLOCATION: file:///etc/passwd\r\n\r\n"))
        assertNull(SsdpParser.parseResponse("HTTP/1.1 404 Not Found\r\nLOCATION: http://192.168.1.20/d.xml\r\n\r\n"))
        assertNull(SsdpParser.parseResponse("HTTP/1.1 200 OK\r\nLOCATION: http://a/" + "x".repeat(5000)))
    }

    @Test
    fun searchMessageHasRequiredHeaders() {
        val m = SsdpParser.searchMessage("urn:schemas-upnp-org:device:MediaRenderer:1")
        assertTrue(m.startsWith("M-SEARCH * HTTP/1.1\r\n"))
        assertTrue(m.contains("HOST: 239.255.255.250:1900\r\n"))
        assertTrue(m.contains("MAN: \"ssdp:discover\"\r\n"))
        assertTrue(m.contains("ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n"))
        assertTrue(m.endsWith("\r\n\r\n"))
    }

    // ---- addresses ----------------------------------------------------------------

    @Test
    fun hostAndSameHost() {
        assertEquals("192.168.1.20", UpnpUrl.host("http://192.168.1.20:9197/dmr"))
        assertEquals("tv.local", UpnpUrl.host("HTTP://TV.local/x"))
        assertEquals("[::1]", UpnpUrl.host("http://[::1]:80/x"))
        assertNull(UpnpUrl.host("ftp://x/y"))
        assertTrue(UpnpUrl.sameHost("http://192.168.1.20:9197/a", "http://192.168.1.20:8080/b"))
        assertFalse(UpnpUrl.sameHost("http://192.168.1.20/a", "http://192.168.1.21/a"))
        assertFalse(UpnpUrl.sameHost("http://evil.example/a", "http://192.168.1.20/a"))
        assertFalse(UpnpUrl.sameHost("nonsense", "nonsense"))
    }

    @Test
    fun resolvesControlAddresses() {
        val base = "http://192.168.1.20:9197/dmr/desc.xml"
        assertEquals("http://192.168.1.20:9197/upnp/control/AVTransport1", UpnpUrl.resolve(base, "/upnp/control/AVTransport1"))
        assertEquals("http://192.168.1.20:9197/dmr/ctl", UpnpUrl.resolve(base, "ctl"))
        assertEquals("http://10.0.0.5/x", UpnpUrl.resolve(base, "http://10.0.0.5/x"))
        assertEquals(
            "http://192.168.1.20:9197/dmr/_urn:schemas-upnp-org:service:AVTransport_control",
            UpnpUrl.resolve(base, "_urn:schemas-upnp-org:service:AVTransport_control"),
        )
        assertNull(UpnpUrl.resolve(base, "  "))
        assertNull(UpnpUrl.resolve("not a url", "/x"))
    }

    // ---- SOAP and DIDL --------------------------------------------------------------

    @Test
    fun soapEnvelopeKeepsArgumentOrderAndEscapes() {
        val xml = Soap.envelope(
            "urn:schemas-upnp-org:service:AVTransport:1",
            "SetAVTransportURI",
            listOf("InstanceID" to "0", "CurrentURI" to "http://a/b?x=1&y=<2>"),
        )
        assertTrue(xml.contains("<u:SetAVTransportURI xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">"))
        assertTrue(xml.indexOf("<InstanceID>0</InstanceID>") < xml.indexOf("<CurrentURI>"))
        assertTrue(xml.contains("<CurrentURI>http://a/b?x=1&amp;y=&lt;2&gt;</CurrentURI>"))
        assertTrue(xml.endsWith("</u:SetAVTransportURI></s:Body></s:Envelope>"))
        assertNotNull(Xml.parse(xml))
    }

    @Test
    fun actionHeaderIsQuoted() {
        assertEquals(
            "\"urn:schemas-upnp-org:service:AVTransport:1#Play\"",
            Soap.actionHeader("urn:schemas-upnp-org:service:AVTransport:1", "Play"),
        )
    }

    @Test
    fun didlDescribesTheVideo() {
        val mp4 = Didl.build("https://e.com/a.mp4?x=1&y=2", "Tom & <Jerry>", MediaType.MP4)
        assertTrue(mp4.contains("<dc:title>Tom &amp; &lt;Jerry&gt;</dc:title>"))
        assertTrue(mp4.contains("http-get:*:video/mp4:"))
        assertTrue(mp4.contains(">https://e.com/a.mp4?x=1&amp;y=2</res>"))
        assertNotNull(Xml.parse(mp4))
        val hls = Didl.build("https://e.com/live.m3u8", null, MediaType.HLS)
        assertTrue(hls.contains("application/vnd.apple.mpegurl"))
        assertTrue(hls.contains("<dc:title>Video</dc:title>"))
    }

    @Test
    fun escapeRemovesControlCharacters() {
        assertEquals("ab&amp;", XmlEscape.escape("a\u0000b&"))
        assertEquals("a\nb", XmlEscape.escape("a\nb"))
    }

    // ---- time ---------------------------------------------------------------------------

    @Test
    fun formatsAndParsesTimes() {
        assertEquals("0:00:00", UpnpTime.format(0))
        assertEquals("0:01:05", UpnpTime.format(65_999))
        assertEquals("1:00:00", UpnpTime.format(3_600_000))
        assertEquals("0:00:00", UpnpTime.format(-5))
        assertEquals(65_000L, UpnpTime.parse("0:01:05"))
        assertEquals(3_723_000L, UpnpTime.parse("01:02:03.500"))
    }

    @Test
    fun badTimesAreNull() {
        assertNull(UpnpTime.parse(null))
        assertNull(UpnpTime.parse(""))
        assertNull(UpnpTime.parse("NOT_IMPLEMENTED"))
        assertNull(UpnpTime.parse("1:2"))
        assertNull(UpnpTime.parse("-0:00:01"))
        assertNull(UpnpTime.parse("a:b:c"))
    }

    // ---- states and errors ---------------------------------------------------------------

    @Test
    fun parsesTransportStates() {
        assertEquals(TransportState.PLAYING, TransportState.parse("PLAYING"))
        assertEquals(TransportState.PAUSED, TransportState.parse("PAUSED_PLAYBACK"))
        assertEquals(TransportState.STOPPED, TransportState.parse(" stopped "))
        assertEquals(TransportState.TRANSITIONING, TransportState.parse("TRANSITIONING"))
        assertEquals(TransportState.NO_MEDIA, TransportState.parse("NO_MEDIA_PRESENT"))
        assertEquals(TransportState.UNKNOWN, TransportState.parse("???"))
        assertEquals(TransportState.UNKNOWN, TransportState.parse(null))
    }

    @Test
    fun errorTextsAreReadable() {
        assertTrue(UpnpErrors.describe(714, null, 500).contains("does not support"))
        assertTrue(UpnpErrors.describe(716, null, 500).contains("could not open"))
        assertEquals("The TV said: Odd thing", UpnpErrors.describe(999, "Odd\u0000 thing", 500))
        assertEquals("The TV returned an error (HTTP 500).", UpnpErrors.describe(null, null, 500))
    }
}
