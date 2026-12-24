package com.pixeltune.tune

import kotlin.math.roundToInt

/**
 * Times how long a few apps take to open, before and after a tune-up, so the difference shows in
 * numbers. Each app is closed first (a "cold start", the slow kind a tune-up helps most), opened
 * twice, and the faster time kept, which evens out a phone busy with something else for a moment.
 */
object LaunchTimes {

    /**
     * Apps worth timing, in order of preference, if installed: common, and harmless to close and
     * reopen. No messaging, music or navigation apps, which someone may be in the middle of using.
     */
    val CANDIDATES: List<Pair<String, String>> = listOf(
        "com.android.chrome" to "Chrome",
        "com.google.android.youtube" to "YouTube",
        "com.google.android.gm" to "Gmail",
        "com.google.android.apps.photos" to "Photos",
        "com.google.android.calendar" to "Calendar",
        "com.android.vending" to "Play Store",
        // Amazon Fire tablets have these instead of Google's apps.
        "com.amazon.cloud9" to "Silk",
        "com.amazon.venezia" to "Appstore",
        "com.android.settings" to "Settings"
    )

    const val APPS = 3
    const val ROUNDS = 2

    /** Brings aTuneup back to the front after timing apps on this phone. */
    fun comeBackTo(ownPackage: String) = "am start -n $ownPackage/com.pixeltune.ui.MainActivity"

    /** Back to the other phone's home screen. */
    const val GO_HOME = "input keyevent 3"

    /**
     * Wakes the screen, then times up to [APPS] of [CANDIDATES], and ends with [returnTo]. Each
     * app's output is under its own `##launch <package>` marker.
     */
    fun script(returnTo: String): String = buildString {
        append("input keyevent 224 2>/dev/null; n=0; ")
        append("for p in ${CANDIDATES.joinToString(" ") { it.first }}; do ")
        append("[ ${'$'}n -ge $APPS ] && break; ")
        append("pm path ${'$'}p >/dev/null 2>&1 || continue; ")
        append("n=${'$'}((n+1)); echo \"##launch ${'$'}p\"; ")
        append("for r in ${(1..ROUNDS).joinToString(" ")}; do ")
        append("am start -W -S -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p ${'$'}p 2>&1; sleep 1; ")
        append("done; done; ")
        append(returnTo)
    }

    /** Package → fastest time to open, in milliseconds, for each app that opened. */
    fun parse(output: String): Map<String, Int> {
        val result = linkedMapOf<String, Int>()
        var current: String? = null
        val times = mutableListOf<Int>()
        fun flush() {
            current?.let { pkg -> times.minOrNull()?.let { result[pkg] = it } }
            times.clear()
        }
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("##launch ")) {
                flush()
                current = line.removePrefix("##launch ").trim()
            } else {
                TOTAL.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let(times::add)
            }
        }
        flush()
        return result
    }

    private val TOTAL = Regex("^TotalTime:\\s*(\\d+)")

    fun name(pkg: String): String = CANDIDATES.firstOrNull { it.first == pkg }?.second ?: pkg.substringAfterLast('.')

    data class AppTime(val pkg: String, val beforeMs: Int, val afterMs: Int) {
        val name: String get() = LaunchTimes.name(pkg)
    }

    data class Comparison(val apps: List<AppTime>) {
        /**
         * How much faster, as a fraction: 0.2 is 20% faster, negative is slower. Worked out from the
         * average times, so it always agrees with the "before" and "now" shown beside it.
         */
        val faster: Float
            get() = if (apps.isEmpty()) 0f else 1f - apps.sumOf { it.afterMs }.toFloat() / apps.sumOf { it.beforeMs }

        val percent: Int get() = (kotlin.math.abs(faster) * 100).roundToInt()
        val beforeAverageMs: Int get() = apps.map { it.beforeMs }.average().roundToInt()
        val afterAverageMs: Int get() = apps.map { it.afterMs }.average().roundToInt()

        val verdict: Verdict
            get() = when {
                faster >= SAME -> Verdict.FASTER
                faster <= -SAME -> Verdict.SLOWER
                else -> Verdict.SAME
            }
    }

    enum class Verdict { FASTER, SAME, SLOWER }

    /** Differences smaller than this are within what timing the same app twice can vary by. */
    const val SAME = 0.05f

    /** Only apps timed both times count. Null if there are none. */
    fun compare(before: Map<String, Int>, after: Map<String, Int>): Comparison? {
        val apps = before.keys.filter { it in after }.map { AppTime(it, before.getValue(it), after.getValue(it)) }
        return if (apps.isEmpty()) null else Comparison(apps)
    }

    /** The headline, e.g. "Apps open 18% faster". */
    fun headline(c: Comparison): String = when (c.verdict) {
        Verdict.FASTER -> "Apps open ${c.percent}% faster"
        Verdict.SAME -> "Apps open at about the same speed"
        Verdict.SLOWER -> "Apps opened ${c.percent}% slower this time"
    }

    /** One line under the headline. */
    fun explanation(c: Comparison): String = when (c.verdict) {
        Verdict.FASTER -> "On average ${seconds(c.beforeAverageMs)} before, ${seconds(c.afterAverageMs)} now."
        Verdict.SAME -> "It was already in good shape: ${seconds(c.afterAverageMs)} on average."
        Verdict.SLOWER -> "Apps rebuild what was cleared the first few times they open. They should be quicker by tomorrow."
    }

    fun seconds(ms: Int): String = if (ms < 1000) "$ms ms" else String.format(java.util.Locale.US, "%.1f s", ms / 1000f)
}
