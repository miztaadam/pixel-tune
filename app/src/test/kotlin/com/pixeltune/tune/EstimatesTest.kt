package com.pixeltune.tune

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EstimatesTest {

    @Test
    fun optimizeRangeGrowsWithAppsAndAfterAnUpdate() {
        assertEquals(Estimates.Minutes(4, 15), Estimates.optimize(84, recentUpdate = false))
        assertEquals(Estimates.Minutes(4, 25), Estimates.optimize(84, recentUpdate = true))
        assertEquals(Estimates.Minutes(1, 4), Estimates.optimize(5, recentUpdate = false))
        // Unknown app count falls back to a typical phone.
        assertEquals(Estimates.optimize(80, false), Estimates.optimize(0, false))
        assertEquals("4–15 min", Estimates.Minutes(4, 15).text)
    }

    @Test
    fun remainingTimeCountsDown() {
        val e = Estimates.Minutes(4, 15)
        assertEquals("Usually done in 3–14 more min", Estimates.remaining(e, 70))
        assertEquals("Should be done within 5 min", Estimates.remaining(e, 600))
        assertTrue(Estimates.remaining(e, 20 * 60).startsWith("Taking longer"))
        assertEquals("45 sec", Estimates.elapsed(45))
        assertEquals("7 min", Estimates.elapsed(7 * 60 + 5))
    }

    @Test
    fun elapsedTicksFromTheLastRead() {
        val job = OptimizeJob(1_000, null, null, true, deviceNow = 1_120, afterwards = Afterwards.NOTHING, readAtMs = 50_000)
        assertEquals(120, job.elapsedSeconds(50_000))
        assertEquals(150, job.elapsedSeconds(80_000))
        assertEquals(OptimizeJob.State.RUNNING, job.state)
        val done = job.copy(finishedAt = 1_400)
        assertEquals(400, done.elapsedSeconds(999_999))
        assertEquals(OptimizeJob.State.FINISHED, done.state)
    }
}
