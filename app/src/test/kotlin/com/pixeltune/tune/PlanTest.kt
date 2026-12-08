package com.pixeltune.tune

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What's offered, what's on by default, and the order it runs in. */
class PlanTest {

    private val now = 1_800_000_000L

    private fun phone(
        sdk: Int = 36,
        maker: String = "Google",
        anim: Float? = null,
        maxHz: Float = 120f,
        minHz: Float? = null,
        freeKb: Long = 50_000_000,
        uptime: Long = 2 * 86_400L
    ) = Snapshot(
        DeviceInfo("Phone", maker, "16", sdk, "", "serial", now - 200 * 86_400L),
        Health(100_000_000, freeKb, 80, 30f, "Good", null, 0, null, 8_000_000, 3_000_000, uptime),
        TuneSettings(anim, anim, anim, null, minHz, maxHz),
        AppCounts(80, 300)
    )

    private fun Snapshot.option(change: Change) = Plan.options(this, usb = true).firstOrNull { it.change == change }

    @Test
    fun aModernPixelGetsEverything() {
        val options = Plan.options(phone(), usb = true).map { it.change }
        assertEquals(Change.entries.toList(), options)
    }

    @Test
    fun recommendedChangesStartOn() {
        val defaults = Plan.defaults(Plan.options(phone(), usb = true))
        assertTrue(Change.ANIMATIONS in defaults)
        assertTrue(Change.REFRESH in defaults)
        assertTrue(Change.OPTIMIZE in defaults)
        assertTrue(Change.TURN_OFF in defaults)
        // Plenty of space and a recent restart: no need for those.
        assertFalse(Change.CACHES in defaults)
        assertFalse(Change.RESTART in defaults)
    }

    @Test
    fun aFullPhoneThatNeverRestartsGetsThoseOnToo() {
        val defaults = Plan.defaults(Plan.options(phone(freeKb = 5_000_000, uptime = 20 * 86_400L), usb = true))
        assertTrue(Change.CACHES in defaults)
        assertTrue(Change.RESTART in defaults)
    }

    @Test
    fun whatsAlreadySetStartsOff() {
        val p = phone(anim = 0.5f, minHz = 120f)
        assertTrue(p.option(Change.ANIMATIONS)!!.alreadyDone)
        assertFalse(p.option(Change.ANIMATIONS)!!.recommended)
        assertTrue(p.option(Change.REFRESH)!!.alreadyDone)
    }

    @Test
    fun brandsWithTheirOwnRefreshMenuGetATipInstead() {
        val samsung = phone(maker = "samsung")
        assertNull(samsung.option(Change.REFRESH))
        assertTrue(Plan.tips(samsung).any { "Motion smoothness" in it.body })
    }

    @Test
    fun sixtyHertzScreensAreNotOfferedRefresh() {
        assertNull(phone(maxHz = 60f).option(Change.REFRESH))
    }

    @Test
    fun oldAndroidSkipsOptimizingWithAReason() {
        val marshmallow = phone(sdk = 23)
        assertNull(marshmallow.option(Change.OPTIMIZE))
        assertTrue(Plan.tips(marshmallow).any { it.title.contains("not needed") })
    }

    @Test
    fun stepsRunInOrderWithOneFinish() {
        val all = Change.entries.toSet()
        assertEquals(
            listOf(
                StepKind.MEASURE_BEFORE, StepKind.ANIMATIONS, StepKind.REFRESH, StepKind.CACHES, StepKind.OPTIMIZE,
                StepKind.MEASURE_AFTER, StepKind.FINISH
            ),
            Plan.steps(all)
        )
        assertEquals(listOf(StepKind.CACHES), Plan.steps(setOf(Change.CACHES)))
        assertTrue(Plan.steps(emptySet()).isEmpty())
    }

    @Test
    fun restartingLocksDebuggingOffAndWinsAfterwards() {
        val options = Plan.options(phone(), usb = true)
        val locked = Plan.lockIfRestarting(options, setOf(Change.RESTART))
        assertNotNull(locked.first { it.change == Change.TURN_OFF }.lockedOn)
        assertNull(Plan.lockIfRestarting(options, emptySet()).first { it.change == Change.TURN_OFF }.lockedOn)
        assertEquals(Afterwards.RESTART, Plan.afterwards(setOf(Change.RESTART, Change.TURN_OFF)))
        assertEquals(Afterwards.TURN_OFF, Plan.afterwards(setOf(Change.TURN_OFF)))
        assertEquals(Afterwards.NOTHING, Plan.afterwards(setOf(Change.CACHES)))
    }

    @Test
    fun finishCommands() {
        assertEquals(Fixes.RESTART, Fixes.finish(restart = true))
        assertEquals(Fixes.TURN_OFF_DEBUGGING, Fixes.finish(restart = false))
    }

    @Test
    fun selfTuneTurnsOffOnlyWirelessDebugging() {
        assertEquals(Fixes.TURN_OFF_WIRELESS, Fixes.finish(restart = false, wirelessOnly = true))
        val restart = Fixes.finish(restart = true, wirelessOnly = true)
        assertTrue(restart.contains("reboot"))
        assertFalse(restart.contains("adb_enabled"))
        assertTrue(Fixes.startOptimize(afterwards = Afterwards.TURN_OFF, wirelessOnly = true).contains("echo wifioff >"))
        assertEquals("Turn off wireless debugging", Plan.stepTitle(StepKind.FINISH, phone(), setOf(Change.TURN_OFF), self = true))
        assertTrue(phone().option(Change.RESTART)!!.body.isNotEmpty())
        assertTrue(Plan.options(phone(), usb = false, self = true).first { it.change == Change.OPTIMIZE }.body.contains("close aTuneup"))
    }

    @Test
    fun findsTheFastestScreenModeWhicheverWayItsPrinted() {
        assertEquals(120f, Probe.maxFps(listOf("DisplayModeRecord{mMode={id=1, width=1080, height=2400, fps=60.0}", "{id=2, fps=120.00001}")), 0.01f)
        assertEquals(144f, Probe.maxFps(listOf("  supportedRefreshRates=[60.0, 90.0, 144.0]")), 0.01f)
        assertEquals(90f, Probe.maxFps(listOf("mActiveSfDisplayMode=DisplayMode{id=0, vsync=90.0}")), 0.01f)
        // Nothing usable: assume an ordinary 60 Hz screen.
        assertEquals(60f, Probe.maxFps(listOf("appVsyncOffsetNanos=1000000", "fps=1000")), 0.01f)
    }

    @Test
    fun `timing wraps the changes, and is left out with nothing to time`() {
        val all = setOf(Change.MEASURE, Change.CACHES, Change.OPTIMIZE, Change.TURN_OFF)
        assertEquals(
            listOf(StepKind.MEASURE_BEFORE, StepKind.CACHES, StepKind.OPTIMIZE, StepKind.MEASURE_AFTER, StepKind.FINISH),
            Plan.steps(all)
        )
        assertEquals(listOf(StepKind.FINISH), Plan.steps(setOf(Change.MEASURE, Change.TURN_OFF)))
    }
}
