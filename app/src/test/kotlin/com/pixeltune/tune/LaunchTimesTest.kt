package com.pixeltune.tune

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchTimesTest {

    /** What `am start -W -S` prints, twice per app, under the script's markers. */
    private val output = """
        ##launch com.android.chrome
        Stopping: com.android.chrome
        Starting: Intent { act=android.intent.action.MAIN cat=[android.intent.category.LAUNCHER] pkg=com.android.chrome }
        Status: ok
        LaunchState: COLD
        Activity: com.android.chrome/com.google.android.apps.chrome.Main
        TotalTime: 912
        WaitTime: 930
        Complete
        Stopping: com.android.chrome
        Status: ok
        TotalTime: 845
        WaitTime: 860
        Complete
        ##launch com.google.android.youtube
        Error: Activity not started, unable to resolve Intent
        Error: Activity not started, unable to resolve Intent
        ##launch com.android.settings
        TotalTime: 401
        TotalTime: 388
    """.trimIndent()

    @Test
    fun `keeps each app's faster time and skips apps that didn't open`() {
        assertEquals(mapOf("com.android.chrome" to 845, "com.android.settings" to 388), LaunchTimes.parse(output))
    }

    @Test
    fun `the script times a few apps and comes back where it should`() {
        val script = LaunchTimes.script(LaunchTimes.GO_HOME)
        assertTrue(script.contains("am start -W -S"))
        assertTrue(script.contains("[ \$n -ge ${LaunchTimes.APPS} ] && break"))
        assertTrue(script.endsWith(LaunchTimes.GO_HOME))
        assertTrue(LaunchTimes.comeBackTo("com.pixeltune").endsWith("com.pixeltune/com.pixeltune.ui.MainActivity"))
    }

    @Test
    fun `compares only apps timed both times`() {
        val c = LaunchTimes.compare(
            mapOf("com.android.chrome" to 1000, "com.android.settings" to 500, "com.google.android.gm" to 700),
            mapOf("com.android.chrome" to 800, "com.android.settings" to 400)
        )!!
        assertEquals(listOf("Chrome", "Settings"), c.apps.map { it.name })
        assertEquals(20, c.percent)
        assertEquals(LaunchTimes.Verdict.FASTER, c.verdict)
        assertEquals("Apps open 20% faster", LaunchTimes.headline(c))
        assertEquals("On average 750 ms before, 600 ms now.", LaunchTimes.explanation(c))
        assertNull(LaunchTimes.compare(mapOf("a" to 1), mapOf("b" to 1)))
    }

    @Test
    fun `small differences count as the same, and slower is said honestly`() {
        val same = LaunchTimes.compare(mapOf("x" to 1000), mapOf("x" to 970))!!
        assertEquals("Apps open at about the same speed", LaunchTimes.headline(same))
        val slower = LaunchTimes.compare(mapOf("x" to 1000), mapOf("x" to 1200))!!
        assertEquals("Apps opened 20% slower this time", LaunchTimes.headline(slower))
        assertEquals("1.2 s", LaunchTimes.seconds(1200))
    }

    @Test
    fun `the percentage matches the averages shown, even when the apps differ a lot`() {
        // From a real run: one app much quicker, one a little slower.
        val c = LaunchTimes.compare(
            mapOf("chrome" to 378, "youtube" to 1180, "gmail" to 801),
            mapOf("chrome" to 507, "youtube" to 138, "gmail" to 620)
        )!!
        assertEquals("On average 786 ms before, 422 ms now.", LaunchTimes.explanation(c))
        assertEquals("Apps open 46% faster", LaunchTimes.headline(c))
    }
}
