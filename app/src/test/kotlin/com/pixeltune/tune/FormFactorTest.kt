package com.pixeltune.tune

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormFactorTest {

    private fun form(vararg lines: String) = Probe.parse(("##props\nX\nY\n##form\n" + lines.joinToString("\n") + "\n##end")).device.form

    @Test
    fun `a tablet that says so is a tablet`() {
        assertEquals(FormFactor.TABLET, form("traits=tablet", "Physical size: 1600x2560", "Physical density: 320"))
        // Lists come with other words, and old versions have no wm to ask.
        assertEquals(FormFactor.TABLET, form("traits=nosdcard,tablet"))
        assertEquals(FormFactor.TABLET, form("traits=tablet\r"))
    }

    @Test
    fun `a tablet that doesn't say so is told by its screen`() {
        assertEquals(FormFactor.TABLET, form("traits=nosdcard", "Physical size: 1600x2560", "Physical density: 320"))
        assertEquals("landscape panels too", FormFactor.TABLET, form("traits=", "Physical size: 2560x1600", "Physical density: 320"))
        assertEquals("a small 7 inch one", FormFactor.TABLET, form("traits=default", "Physical size: 600x1024", "Physical density: 160"))
    }

    @Test
    fun `phones stay phones`() {
        assertEquals(FormFactor.PHONE, form("traits=nosdcard", "Physical size: 1344x2992", "Physical density: 480"))
        assertEquals("nothing to go on", FormFactor.PHONE, form("traits="))
        assertEquals("no answer at all", FormFactor.PHONE, Probe.parse("").device.form)
    }

    @Test
    fun `text size and resolution settings don't change the answer`() {
        // Bigger text on a tablet, and tiny text on a phone.
        assertEquals(FormFactor.TABLET, form("traits=", "Physical size: 1600x2560", "Override size: 1080x1728", "Physical density: 320", "Override density: 480"))
        assertEquals(FormFactor.PHONE, form("traits=", "Physical size: 1080x2400", "Physical density: 420", "Override density: 260"))
    }

    @Test
    fun `a folding phone is a phone, however wide it opens`() {
        assertEquals(FormFactor.PHONE, form("traits=nosdcard", "Physical size: 2076x2152", "Physical density: 390", "feature:android.hardware.sensor.hinge_angle"))
        assertEquals(FormFactor.PHONE, form("traits=tablet", "feature:android.hardware.sensor.hinge_angle"))
    }

    @Test
    fun `guesses a tablet from its USB name, and says nothing otherwise`() {
        listOf("samsung" to "SM-X710", "SAMSUNG" to "Galaxy Tab S9", "Xiaomi" to "Xiaomi Pad 6", "Google" to "Pixel Tablet",
            "Amazon" to "KFTRWI", "LENOVO" to "Lenovo Tab P12", "OnePlus" to "OnePlus Pad 2")
            .forEach { (maker, name) -> assertEquals(name, FormFactor.TABLET, FormFactor.guess(maker, name)) }
        listOf("samsung" to "SM-S928B", "Google" to "Pixel 8 Pro", "SAMSUNG" to "SAMSUNG_Android", "" to "")
            .forEach { (maker, name) -> assertNull(name, FormFactor.guess(maker, name)) }
    }

    @Test
    fun `steps use the tablet's own menu names`() {
        assertTrue("About tablet" in Brand.SAMSUNG.buildNumberSteps(FormFactor.TABLET))
        assertTrue("About phone" in Brand.SAMSUNG.buildNumberSteps(FormFactor.PHONE))
        assertEquals(Brand.AMAZON, Brand.detect("Amazon", "Amazon"))
        assertTrue("Serial Number" in Brand.AMAZON.buildNumberSteps(FormFactor.TABLET))
        Brand.entries.forEach { b ->
            listOfNotNull(b.buildNumberSteps(FormFactor.TABLET), b.extraSwitch(FormFactor.TABLET), b.blockedFix(FormFactor.TABLET))
                .forEach { assertFalse(it, "phone" in it) }
        }
    }

    @Test
    fun `the plan never calls a tablet a phone`() {
        val base = Probe.parse("##props\nSM-X710\nsamsung\n14\n34\n##form\ntraits=tablet\n##fps\nfps=120.0\n##end")
        assertEquals(FormFactor.TABLET, base.device.form)
        listOf(false, true).forEach { self ->
            val options = Plan.options(base, usb = !self, self = self).toString()
            assertFalse(options, Regex("\\bphones?\\b").containsMatchIn(options))
        }
        assertEquals("Restart the tablet", Plan.stepTitle(StepKind.FINISH, base, setOf(Change.RESTART)))
        assertFalse(Plan.tips(base).toString(), "phone" in Plan.tips(base).toString())
    }
}
