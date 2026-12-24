package com.pixeltune.tune

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeTest {

    // Shaped like real output from a Pixel 8 Pro on Android 16.
    private val sample = """
        ##props
        Pixel 8 Pro
        Google
        16
        36
        2026-11-05
        39071FDJH00ABC
        1762300800
        ##df
        /dev/block/dm-50  117081612 98123456  18958156  84% /data
        ##battery
        Current Battery Service state:
          AC powered: false
          USB powered: true
          level: 76
          scale: 100
          voltage: 4012
          temperature: 312
          health: 2
          Charge counter: 3412000
        ##thermal
        Thermal Status: 1
        	Temperature{mValue=36.4, mType=3, mName=VIRTUAL-SKIN, mStatus=1}
        	Temperature{mValue=41.2, mType=0, mName=soc_therm, mStatus=0}
        	Temperature{mValue=37.9, mType=3, mName=VIRTUAL-SKIN-HINT, mStatus=1}
        ##meminfo
        MemTotal:       11797752 kB
        MemFree:          412340 kB
        MemAvailable:    3120044 kB
        ##uptime
        864321.12 2300123.40
        ##anim
        null
        0.5
        1.0
        ##refresh
        120.0
        null
        ##fps
        fps=1.0
        fps=120.0
        fps=60.0
        ##end
    """.trimIndent()

    @Test
    fun parsesDevice() {
        val d = Probe.parse(sample).device
        assertEquals("Pixel 8 Pro", d.model)
        assertEquals("16", d.android)
        assertEquals(36, d.sdk)
        assertEquals("2026-11-05", d.securityPatch)
        assertEquals("39071FDJH00ABC", d.serial)
        assertEquals(1762300800L, d.buildDateUtc)
    }

    @Test
    fun parsesHealth() {
        val h = Probe.parse(sample).health
        assertEquals(117081612L, h.storageTotalKb)
        assertEquals(18958156L, h.storageFreeKb)
        assertEquals(76, h.batteryLevel)
        assertEquals(31.2f, h.batteryTempC!!, 0.01f)
        assertEquals("Good", h.batteryHealth)
        assertNull(h.batteryCycles)
        assertEquals(1, h.thermalStatus)
        assertEquals(37.9f, h.skinTempC!!, 0.01f)
        assertEquals(11797752L, h.memTotalKb)
        assertEquals(3120044L, h.memAvailableKb)
        assertEquals(864321L, h.uptimeSeconds)
    }

    @Test
    fun readsBatteryWearWhereThePhoneSharesIt() {
        val worn = sample.replace("##thermal", "##wear\nfull=3900000\ndesign=4850000\ncycles=412\n##thermal")
        val h = Probe.parse(worn).health
        assertEquals(80, h.batteryCapacityPercent)
        assertEquals(412, h.batteryCycles)
        // Phones that hide it print nothing after the "=".
        val hidden = Probe.parse(sample.replace("##thermal", "##wear\nfull=\ndesign=\ncycles=\n##thermal")).health
        assertNull(hidden.batteryCapacityPercent)
        assertNull(hidden.batteryCycles)
        // Nonsense (a design capacity in different units) is ignored rather than shown.
        assertNull(Probe.batteryCapacity(3_900_000, 4_850))
        assertEquals(100, Probe.batteryCapacity(5_000, 4_850))
    }

    @Test
    fun parsesSettings() {
        val t = Probe.parse(sample).settings
        assertNull(t.windowAnimation)
        assertEquals(0.5f, t.transitionAnimation)
        assertEquals(1f, t.animatorDuration)
        assertNull("scales disagree", t.animationScale)
        assertEquals(120f, t.peakRefreshRate)
        assertNull(t.minRefreshRate)
        assertEquals(120f, t.maxRefreshRate)
        assertFalse(t.alwaysMaxRefresh)
    }

    @Test
    fun unsetAnimationsCountAsNormal() {
        val t = TuneSettings(null, null, 1f, null, null, 60f)
        assertEquals(1f, t.animationScale)
    }

    @Test
    fun alwaysMaxRefreshNeedsMinAtMax() {
        assertTrue(TuneSettings(null, null, null, 120f, 120f, 120f).alwaysMaxRefresh)
        assertFalse(TuneSettings(null, null, null, 120f, 60f, 120f).alwaysMaxRefresh)
        assertFalse("60 Hz screens have nothing to force", TuneSettings(null, null, null, 60f, 60f, 60f).alwaysMaxRefresh)
    }

    @Test
    fun cycleCountIsPickedUpWhenPresent() {
        val out = sample.replace("  Charge counter: 3412000", "  Charge counter: 3412000\n  cycle count: 211")
        assertEquals(211, Probe.parse(out).health.batteryCycles)
    }

    @Test
    fun survivesEmptyOutput() {
        val s = Probe.parse("")
        assertEquals("Unknown device", s.device.model)
        assertEquals(0L, s.health.storageTotalKb)
        assertEquals(60f, s.settings.maxRefreshRate)
    }

    @Test
    fun `the parts make up the whole script, each starting with its own marker`() {
        assertEquals(Probe.PARTS.joinToString("; ") { it.command }, Probe.SCRIPT)
        Probe.PARTS.forEach { assertTrue(it.label, it.command.startsWith("echo '##")) }
        assertTrue(Probe.SCRIPT.startsWith("echo '##props'; getprop ro.product.model"))
        assertTrue(Probe.SCRIPT.endsWith("echo '##end'"))
    }
}
