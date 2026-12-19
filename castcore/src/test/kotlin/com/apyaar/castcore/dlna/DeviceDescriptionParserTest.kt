package com.apyaar.castcore.dlna

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceDescriptionParserTest {
    private val location = "http://192.168.1.20:9197/dmr/desc.xml"

    private fun description(
        urlBase: String = "",
        avControl: String = "/upnp/control/AVTransport1",
        rcControl: String = "/upnp/control/RenderingControl1",
        includeAv: Boolean = true,
    ) = """<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  $urlBase
  <device>
    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
    <friendlyName>[TV] Living Room</friendlyName>
    <manufacturer>Samsung Electronics</manufacturer>
    <modelName>QN90</modelName>
    <UDN>uuid:1234-abcd</UDN>
    <serviceList>
      ${if (includeAv) """<service>
        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
        <controlURL>$avControl</controlURL>
        <eventSubURL>/upnp/event/AVTransport1</eventSubURL>
      </service>""" else ""}
      <service>
        <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
        <controlURL>$rcControl</controlURL>
      </service>
    </serviceList>
  </device>
</root>"""

    @Test
    fun parsesATypicalTv() {
        val d = DeviceDescriptionParser.parse(description(), location)
        assertNotNull(d)
        d!!
        assertEquals("[TV] Living Room", d.name)
        assertEquals("Samsung Electronics", d.manufacturer)
        assertEquals("QN90", d.model)
        assertEquals("uuid:1234-abcd", d.id)
        assertEquals("urn:schemas-upnp-org:service:AVTransport:1", d.avTransport.serviceType)
        assertEquals("http://192.168.1.20:9197/upnp/control/AVTransport1", d.avTransport.controlUrl)
        assertEquals("http://192.168.1.20:9197/upnp/control/RenderingControl1", d.renderingControl!!.controlUrl)
    }

    @Test
    fun handlesNestedDevicesAndPrefixes() {
        val xml = """<root xmlns:d="urn:schemas-upnp-org:device-1-0">
          <d:device><d:friendlyName>Box</d:friendlyName><d:UDN>uuid:x</d:UDN>
            <d:deviceList><d:device><d:serviceList><d:service>
              <d:serviceType>urn:schemas-upnp-org:service:AVTransport:1</d:serviceType>
              <d:controlURL>/ctl</d:controlURL>
            </d:service></d:serviceList></d:device></d:deviceList>
          </d:device></root>"""
        val d = DeviceDescriptionParser.parse(xml, location)
        assertNotNull(d)
        assertEquals("Box", d!!.name)
        assertNull(d.renderingControl)
    }

    @Test
    fun relativeAndOddControlAddressesAreResolved() {
        val d = DeviceDescriptionParser.parse(
            description(avControl = "_urn:schemas-upnp-org:service:AVTransport_control"),
            location,
        )
        assertEquals(
            "http://192.168.1.20:9197/dmr/_urn:schemas-upnp-org:service:AVTransport_control",
            d!!.avTransport.controlUrl,
        )
    }

    @Test
    fun urlBaseOnTheSameHostIsUsed() {
        val d = DeviceDescriptionParser.parse(
            description(urlBase = "<URLBase>http://192.168.1.20:7676/</URLBase>"),
            location,
        )
        assertEquals("http://192.168.1.20:7676/upnp/control/AVTransport1", d!!.avTransport.controlUrl)
    }

    @Test
    fun urlBaseOnAnotherHostIsIgnored() {
        val d = DeviceDescriptionParser.parse(
            description(urlBase = "<URLBase>http://evil.example/</URLBase>"),
            location,
        )
        assertEquals("http://192.168.1.20:9197/upnp/control/AVTransport1", d!!.avTransport.controlUrl)
    }

    @Test
    fun controlAddressOnAnotherHostIsRejected() {
        assertNull(DeviceDescriptionParser.parse(description(avControl = "http://evil.example/ctl"), location))
    }

    @Test
    fun deviceWithoutAvTransportIsNotATv() {
        assertNull(DeviceDescriptionParser.parse(description(includeAv = false), location))
    }

    @Test
    fun badXmlGivesNull() {
        assertNull(DeviceDescriptionParser.parse("", location))
        assertNull(DeviceDescriptionParser.parse("not xml", location))
        assertNull(DeviceDescriptionParser.parse("<root><device>", location))
    }

    @Test
    fun externalEntitiesAreNotLoaded() {
        val xxe = """<?xml version="1.0"?><!DOCTYPE r [<!ENTITY x SYSTEM "file:///etc/passwd">]><root>&x;</root>"""
        assertNull(DeviceDescriptionParser.parse(xxe, location))
    }

    @Test
    fun namesAreCleanedAndLimited() {
        val xml = description().replace("[TV] Living Room", "A".repeat(300))
        assertEquals(100, DeviceDescriptionParser.parse(xml, location)!!.name.length)
    }

    @Test
    fun readsSoapAnswers() {
        val body = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>
          <u:GetPositionInfoResponse xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
          <Track>1</Track><TrackDuration>0:10:00</TrackDuration><RelTime>0:00:05</RelTime>
          </u:GetPositionInfoResponse></s:Body></s:Envelope>"""
        assertEquals("0:00:05", SoapParsers.value(body, "RelTime"))
        assertEquals("0:10:00", SoapParsers.value(body, "TrackDuration"))
        assertNull(SoapParsers.value(body, "Nothing"))
        assertNull(SoapParsers.value("junk", "RelTime"))
    }

    @Test
    fun readsUpnpErrors() {
        val body = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault>
          <faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring>
          <detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>714</errorCode>
          <errorDescription>Illegal MIME-type</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"""
        val (code, text) = SoapParsers.upnpError(body)
        assertEquals(714, code)
        assertEquals("Illegal MIME-type", text)
        assertEquals(null to null, SoapParsers.upnpError("not xml"))
    }

    @Test
    fun summaryListsWhatTheDeviceOffers() {
        val summary = DeviceSummary.of(description())
        assertTrue(summary, summary.contains("name=[TV] Living Room"))
        assertTrue(summary, summary.contains("model=QN90"))
        assertTrue(summary, summary.contains("devices=MediaRenderer"))
        assertTrue(summary, summary.contains("services=AVTransport,RenderingControl"))
        assertEquals("description is not valid XML", DeviceSummary.of("nope"))
    }
}
