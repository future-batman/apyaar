package com.apyaar.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ControlLabelTest {
    @Test fun yourOwnActionSaysYou() =
        assertEquals("You paused", ControlLabel.describe("me", "pause", "me", "Anu"))

    @Test fun yourPartnersActionUsesTheirName() =
        assertEquals("Anu pressed play", ControlLabel.describe("them", "play", "me", "Anu"))

    @Test fun movingTheVideoIsDescribed() =
        assertEquals("Anu moved the video", ControlLabel.describe("them", "seek", "me", "Anu"))

    @Test fun nothingYetOrUnknownActionGivesNoText() {
        assertEquals("", ControlLabel.describe("", "", "me", "Anu"))
        assertEquals("", ControlLabel.describe("them", "", "me", "Anu"))
        assertEquals("", ControlLabel.describe("them", "something_new", "me", "Anu"))
    }
}
