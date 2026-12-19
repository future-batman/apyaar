package com.apyaar.castcore.dlna

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** TVs never send a DOCTYPE, so the parser must refuse one (protects against "entity bomb" answers). */
class XmlSafetyTest {
    @Test
    fun doctypeWithEntitiesIsRefused() {
        val bomb = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY a \"aaaa\"><!ENTITY b \"&a;&a;&a;&a;\">]><r>&b;</r>"
        assertNull(Xml.parse(bomb))
    }

    @Test
    fun lowerCaseDoctypeIsRefused() {
        assertNull(Xml.parse("<!doctype r><r/>"))
    }

    @Test
    fun spacedEntityDeclarationIsRefused() {
        assertNull(Xml.parse("<r><! ENTITY x \"y\"></r>"))
    }

    @Test
    fun normalXmlStillParses() {
        assertNotNull(Xml.parse("<r><a>1</a><!-- note --></r>"))
    }
}
