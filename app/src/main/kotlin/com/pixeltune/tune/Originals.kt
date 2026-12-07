package com.pixeltune.tune

import android.content.Context

/**
 * The other phone's settings as they were before Pixel Tune first changed them, kept per phone
 * (by serial number) so "Put everything back" can restore them on any later visit.
 */
class Originals(context: Context) {
    private val prefs = context.getSharedPreferences("originals", Context.MODE_PRIVATE)

    data class Saved(
        val window: Float?,
        val transition: Float?,
        val animator: Float?,
        val peak: Float?,
        val min: Float?
    )

    fun has(serial: String) = prefs.contains("$serial.saved")

    /** Saves [settings] unless something is already saved for this phone. */
    fun saveIfMissing(serial: String, settings: TuneSettings) {
        if (has(serial)) return
        prefs.edit()
            .putBoolean("$serial.saved", true)
            .putString("$serial.window", settings.windowAnimation?.toString())
            .putString("$serial.transition", settings.transitionAnimation?.toString())
            .putString("$serial.animator", settings.animatorDuration?.toString())
            .putString("$serial.peak", settings.peakRefreshRate?.toString())
            .putString("$serial.min", settings.minRefreshRate?.toString())
            .apply()
    }

    fun get(serial: String): Saved? {
        if (!has(serial)) return null
        fun f(key: String) = prefs.getString("$serial.$key", null)?.toFloatOrNull()
        return Saved(f("window"), f("transition"), f("animator"), f("peak"), f("min"))
    }

    fun clear(serial: String) {
        prefs.edit().apply {
            listOf("saved", "window", "transition", "animator", "peak", "min").forEach { remove("$serial.$it") }
        }.apply()
    }

    fun restoreScript(saved: Saved): String = listOf(
        Fixes.restore("global", Fixes.WINDOW, saved.window),
        Fixes.restore("global", Fixes.TRANSITION, saved.transition),
        Fixes.restore("global", Fixes.ANIMATOR, saved.animator),
        Fixes.restore("system", Fixes.PEAK, saved.peak),
        Fixes.restore("system", Fixes.MIN, saved.min)
    ).joinToString("; ")
}
