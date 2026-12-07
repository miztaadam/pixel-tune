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
            listOf(StepKind.ANIMATIONS, StepKind.REFRESH, StepKind.CACHES, StepKind.OPTIMIZE, StepKind.FINISH),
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
}
