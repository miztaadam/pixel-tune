package com.pixeltune.tune

import kotlin.math.ceil
import kotlin.math.max

/**
 * How long things take, for the times shown next to each step. Optimizing is the only slow one,
 * and it depends on how many apps are installed and whether a system update just landed (everything
 * needs compiling again then). These are rough on purpose: shown as a range, never a promise.
 */
object Estimates {

    data class Minutes(
        val low: Int,
        val high: Int,
        /** How long it took last time on this phone, when that's what this is based on. */
        val lastTimeSeconds: Long? = null
    ) {
        val text: String get() = if (low >= high) "about $high min" else "$low–$high min"

        /** "usually 7–45 min", or "took 3 min last time". */
        val basis: String get() = lastTimeSeconds?.let { "took ${elapsed(it)} last time" } ?: "usually $text"
    }

    /**
     * Based on how long it took on this phone last time. A second run tends to be quicker (only
     * apps updated since need it), so the range reaches a little below and well above.
     */
    fun fromLastTime(seconds: Long): Minutes {
        val minutes = seconds / 60.0
        val low = max(1, (minutes * 0.5).toInt())
        val high = max(low + 1, ceil(minutes * 1.5).toInt())
        return Minutes(low, high, lastTimeSeconds = seconds)
    }

    /** When the app count is unknown, assume a typical phone. */
    private const val TYPICAL_APPS = 80

    fun optimize(userApps: Int, recentUpdate: Boolean): Minutes {
        val apps = if (userApps > 0) userApps else TYPICAL_APPS
        val lowSeconds = 60 + apps * 2
        var highSeconds = 180 + apps * 8
        if (recentUpdate) highSeconds = highSeconds * 3 / 2
        val low = max(1, (lowSeconds + 30) / 60)
        val highRaw = ceil(highSeconds / 60.0).toInt()
        // Round the top end up to a tidy number so it doesn't look more precise than it is.
        val high = if (highRaw > 10) ((highRaw + 4) / 5) * 5 else highRaw
        return Minutes(low, max(high, low + 1))
    }

    /** What to say about the time left while optimizing runs, given how long it has run. */
    fun remaining(estimate: Minutes, elapsedSeconds: Long): String {
        val elapsedMin = (elapsedSeconds / 60).toInt()
        return when {
            elapsedMin < estimate.low ->
                "Usually done in ${estimate.low - elapsedMin}–${estimate.high - elapsedMin} more min"
            elapsedMin < estimate.high ->
                "Should be done within ${estimate.high - elapsedMin} min"
            else -> "Taking longer than usual. That's fine: it finishes on its own"
        }
    }

    /** "45 sec", "3 min", "1 h 5 min". */
    fun elapsed(seconds: Long): String = when {
        seconds < 60 -> "$seconds sec"
        seconds < 3600 -> "${seconds / 60} min"
        else -> "${seconds / 3600} h ${(seconds % 3600) / 60} min"
    }
}
