package com.pixeltune.tune

import java.util.Locale

/**
 * Phone makers whose menus or rules differ in ways Pixel Tune has to explain. Everything else is
 * close enough to stock Android to share [OTHER]'s instructions.
 */
enum class Brand(val label: String) {
    PIXEL("Pixel"),
    SAMSUNG("Samsung"),
    XIAOMI("Xiaomi, Redmi, POCO"),
    ONEPLUS_OPPO("OnePlus, Oppo, Realme"),
    MOTOROLA("Motorola"),
    OTHER("Other or not sure");

    /** Where to tap Build number 7 times. */
    val buildNumberSteps: String
        get() = when (this) {
            PIXEL, MOTOROLA -> "Settings → About phone, then tap Build number 7 times"
            SAMSUNG -> "Settings → About phone → Software information, then tap Build number 7 times"
            XIAOMI -> "Settings → About phone, then tap OS version (MIUI version on older phones) 7 times"
            ONEPLUS_OPPO -> "Settings → About device → Version, then tap Build number 7 times"
            OTHER -> "Settings → About phone (sometimes → Software information), then tap Build number 7 times"
        }

    val developerOptionsSteps: String
        get() = when (this) {
            PIXEL, MOTOROLA -> "Settings → System → Developer options"
            SAMSUNG -> "Settings → Developer options, at the very bottom"
            XIAOMI -> "Settings → Additional settings → Developer options"
            ONEPLUS_OPPO -> "Settings → System settings → Developer options (older phones: Settings → Additional settings)"
            OTHER -> "Developer options (usually in Settings → System, or search Settings for it)"
        }

    /** A second switch some brands need before settings can be changed over USB. */
    val extraSwitch: String?
        get() = when (this) {
            XIAOMI -> "Also turn on USB debugging (Security settings). Xiaomi asks for a SIM card and a signed-in " +
                "Mi account for it. Without it, the health check works but settings can't be changed."
            ONEPLUS_OPPO -> "If there's a switch called Disable permission monitoring, turn it on too."
            else -> null
        }

    /** What to say when the phone refuses a settings change. */
    val blockedFix: String
        get() = when (this) {
            XIAOMI -> "Xiaomi phones block changes over USB until USB debugging (Security settings) is on. " +
                "Turn it on in Developer options, then try again."
            ONEPLUS_OPPO -> "The phone blocked the change. Turn on Disable permission monitoring in Developer " +
                "options, then try again."
            else -> "The phone blocked the change. Look in Developer options for an extra switch about USB " +
                "debugging security, turn it on, then try again."
        }

    /**
     * Brands with their own refresh-rate setting that ignores Android's standard one: there, the
     * phone's own menu is the reliable way.
     */
    val refreshRateMenu: String?
        get() = when (this) {
            SAMSUNG -> "Settings → Display → Motion smoothness → Adaptive"
            XIAOMI -> "Settings → Display → Refresh rate → High (or Custom → 120 Hz)"
            ONEPLUS_OPPO -> "Settings → Display (& brightness) → Screen refresh rate → High"
            else -> null
        }

    companion object {
        fun detect(manufacturer: String, brand: String): Brand {
            val m = "$manufacturer $brand".lowercase(Locale.ROOT)
            return when {
                "google" in m || "pixel" in m -> PIXEL
                "samsung" in m -> SAMSUNG
                listOf("xiaomi", "redmi", "poco").any { it in m } -> XIAOMI
                listOf("oneplus", "oppo", "realme").any { it in m } -> ONEPLUS_OPPO
                "motorola" in m || "lenovo" in m -> MOTOROLA
                else -> OTHER
            }
        }

        /** Android version names for the SDK levels people will meet. */
        fun androidName(sdk: Int, release: String): String = when {
            release.isNotBlank() -> "Android $release"
            sdk > 0 -> "Android (API $sdk)"
            else -> "Android"
        }
    }
}

/** Whether a fix can run on this phone, and if not, why. */
sealed interface Support {
    data object Available : Support
    /** Already as good as it gets on this Android version. */
    data class NotNeeded(val why: String) : Support
    /** Works, but only from the phone's own menus: [steps] says where. */
    data class OnThePhone(val steps: String) : Support
    data class Unavailable(val why: String) : Support
}

/** Which fixes apply, from what the probe found. Decided by version and brand, never guessed. */
object Capabilities {

    fun animations(s: Snapshot): Support = when {
        !s.device.hasSettings || s.device.sdk in 1..16 ->
            Support.Unavailable("Changing animation speed over USB needs Android 4.2 or newer.")
        else -> Support.Available
    }

    /** Null when the screen only does 60 Hz, so there's nothing to offer. */
    fun refreshRate(s: Snapshot): Support? {
        if (s.settings.maxRefreshRate <= 60.5f) return null
        s.device.brand.refreshRateMenu?.let { return Support.OnThePhone(it) }
        return if (s.device.sdk >= 29 && s.device.hasSettings) Support.Available
        else Support.OnThePhone("Settings → Display → Refresh rate (or Smooth display)")
    }

    fun optimize(s: Snapshot): Support = when {
        s.device.sdk >= 24 -> Support.Available
        s.device.sdk >= 21 -> Support.NotNeeded(
            "Android 5 and 6 fully compile apps when they're installed, so there's nothing to optimize."
        )
        s.device.sdk > 0 -> Support.Unavailable("Android 4 and older have no app optimizing to run.")
        else -> Support.Available
    }
}
