package com.pixeltune.tune

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {

    private fun tuneUp(at: Long, key: String = "ABC123", optimize: Long? = 180, faster: Float? = 0.18f) = TuneUp(
        atMs = at, deviceName = "OPPO\tFind X9", phoneKey = key, self = true, changes = 3, failed = 0,
        freedKb = 6_400_000, optimizeSeconds = optimize, faster = faster
    )

    @Test
    fun `survives being saved and read back`() {
        val items = listOf(tuneUp(2_000), tuneUp(1_000, key = "XYZ", optimize = null, faster = null))
        val back = History.decode(History.encode(items))
        assertEquals(2, back.size)
        assertEquals("OPPO Find X9", back[0].deviceName) // tabs can't break the format
        assertEquals(180L, back[0].optimizeSeconds)
        assertEquals(0.18f, back[0].faster!!, 0.0001f)
        assertNull(back[1].optimizeSeconds)
        assertNull(back[1].faster)
    }

    @Test
    fun `ignores what it can't read`() {
        assertTrue(History.decode(null).isEmpty())
        assertTrue(History.decode("garbage\n2\tfrom\ta\tlater\tversion").isEmpty())
    }

    @Test
    fun `keeps the newest`() {
        var items = emptyList<TuneUp>()
        repeat(History.KEEP + 5) { items = History.add(items, tuneUp(it.toLong())) }
        assertEquals(History.KEEP, items.size)
        assertEquals((History.KEEP + 4).toLong(), items.first().atMs)
    }

    @Test
    fun `last optimize time is this phone's most recent finished one`() {
        val items = listOf(tuneUp(3, optimize = null), tuneUp(2, optimize = 240), tuneUp(1, key = "other", optimize = 60))
        assertEquals(240L, History.lastOptimizeSeconds(items, "ABC123"))
        assertNull(History.lastOptimizeSeconds(items, "never"))
    }

    @Test
    fun `summary says what happened`() {
        val text = tuneUp(1).summary { "${it / 1_000_000} GB" }
        assertEquals("3 changes · freed 6 GB · optimized in 3 min · apps 18% faster", text)
        assertEquals(
            "Nothing needed changing · apps about as fast",
            tuneUp(1, optimize = null, faster = 0.01f).copy(changes = 0, freedKb = 0).summary { "" }
        )
    }

    @Test
    fun `last time beats the rule of thumb`() {
        val m = Estimates.fromLastTime(180)
        assertEquals(1, m.low)
        assertEquals(5, m.high)
        assertEquals("took 3 min last time", m.basis)
    }
}
