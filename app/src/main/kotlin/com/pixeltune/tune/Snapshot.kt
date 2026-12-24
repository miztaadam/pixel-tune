package com.pixeltune.tune

/** Everything aTuneup reads from the phone or tablet being tuned, in one pass. */
data class Snapshot(
    val device: DeviceInfo,
    val health: Health,
    val settings: TuneSettings,
    val apps: AppCounts = AppCounts(0, 0),
    /** The last app optimization aTuneup started on this phone, or null if none. */
    val optimize: OptimizeJob? = null
)

data class AppCounts(
    /** Apps installed by the owner. */
    val user: Int,
    /** Every package, system ones included. */
    val total: Int
)

/** What the other phone does by itself once optimizing finishes. */
enum class Afterwards { NOTHING, TURN_OFF, RESTART }

/**
 * App optimization running on the other phone. It runs there on its own, so this is read back from
 * the status file it writes, not tracked by this app.
 */
data class OptimizeJob(
    /** Times on the other phone's clock, in seconds since 1970. */
    val startedAt: Long,
    val finishedAt: Long?,
    val exitCode: Int?,
    /** Whether the job's process was still alive when read. */
    val alive: Boolean,
    /** The other phone's clock when read, to work out elapsed time without trusting this phone's clock. */
    val deviceNow: Long,
    val afterwards: Afterwards,
    /** This phone's clock when read, in milliseconds, so the elapsed time can tick on screen. */
    val readAtMs: Long = 0L
) {
    enum class State { RUNNING, FINISHED, CUT_OFF }

    val state: State
        get() = when {
            finishedAt != null -> State.FINISHED
            alive -> State.RUNNING
            else -> State.CUT_OFF
        }

    /** Seconds it has run (or ran), as of [nowMs] on this phone. */
    fun elapsedSeconds(nowMs: Long): Long {
        finishedAt?.let { return (it - startedAt).coerceAtLeast(0) }
        val sinceRead = if (readAtMs > 0) ((nowMs - readAtMs) / 1000).coerceAtLeast(0) else 0
        return (deviceNow - startedAt + sinceRead).coerceAtLeast(0)
    }
}

data class DeviceInfo(
    val model: String,
    val manufacturer: String,
    val android: String,
    val sdk: Int,
    val securityPatch: String,
    val serial: String,
    /** When the installed system build was made, in seconds since 1970, or 0 if unknown. */
    val buildDateUtc: Long,
    /** ro.product.brand, e.g. "redmi" on a phone whose manufacturer is "Xiaomi". */
    val brandName: String = "",
    /** Whether the phone has the `settings` command (Android 4.2 and newer). */
    val hasSettings: Boolean = true,
    val form: FormFactor = FormFactor.PHONE
) {
    val brand: Brand get() = Brand.detect(manufacturer, brandName)

    /** "Samsung Galaxy S23" style name, without doubling the maker ("Google Pixel 8"). */
    val displayName: String
        get() {
            val maker = manufacturer.replaceFirstChar { it.uppercase() }
            return when {
                model.isBlank() -> "The ${form.noun}"
                maker.isBlank() || model.startsWith(maker, ignoreCase = true) -> model
                manufacturer.equals("google", true) -> model
                else -> "$maker $model"
            }
        }
}

data class Health(
    val storageTotalKb: Long,
    val storageFreeKb: Long,
    val batteryLevel: Int?,
    val batteryTempC: Float?,
    val batteryHealth: String?,
    val batteryCycles: Int?,
    /** Android's thermal status, 0 (none) to 6 (shutdown). */
    val thermalStatus: Int?,
    val skinTempC: Float?,
    val memTotalKb: Long,
    val memAvailableKb: Long,
    val uptimeSeconds: Long,
    /** How much charge the battery holds compared with new, in percent, where the phone says. */
    val batteryCapacityPercent: Int? = null
) {
    val storageFreeFraction: Float
        get() = if (storageTotalKb > 0) storageFreeKb.toFloat() / storageTotalKb else 0f
}

data class TuneSettings(
    /** Window, transition and animator scales. Null means the setting is unset, which is 1×. */
    val windowAnimation: Float?,
    val transitionAnimation: Float?,
    val animatorDuration: Float?,
    val peakRefreshRate: Float?,
    val minRefreshRate: Float?,
    /** Highest refresh rate the display supports, e.g. 120. */
    val maxRefreshRate: Float
) {
    /** One value when all three scales agree (unset counts as 1×), otherwise null. */
    val animationScale: Float?
        get() {
            val values = listOf(windowAnimation, transitionAnimation, animatorDuration).map { it ?: 1f }
            return values.distinct().singleOrNull()
        }

    val alwaysMaxRefresh: Boolean
        get() = maxRefreshRate > 60f && (minRefreshRate ?: 0f) >= maxRefreshRate - 0.5f
}
