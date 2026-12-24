package com.pixeltune.tune

/**
 * The list of changes aTuneup offers for one phone, and the order they run in. Pure, so what's
 * offered and what's switched on by default can be unit tested.
 */
enum class Change { ANIMATIONS, REFRESH, CACHES, OPTIMIZE, MEASURE, RESTART, TURN_OFF }

/** One switch on the plan screen. */
data class Option(
    val change: Change,
    val title: String,
    val body: String,
    /** How long it takes, e.g. "Instant". */
    val timing: String,
    /** Switched on to start with. */
    val recommended: Boolean,
    /** Already set the way aTuneup would set it, so there's nothing to do. */
    val alreadyDone: Boolean = false,
    /** Shown but can't be switched, with why (e.g. restarting always turns debugging off). */
    val lockedOn: String? = null
)

/** Something that can't be done over the cable, but the owner can do on the phone itself. */
data class ManualTip(val title: String, val body: String, val shortcut: TipShortcut? = null)

/** A settings screen a tip can open straight away, by its intent action. */
enum class TipShortcut(val label: String, val action: String) {
    DISPLAY("Display settings", "android.settings.DISPLAY_SETTINGS");

    /** Opens it on another phone, from its shell. */
    val command: String get() = "am start -a $action"
}

/** Steps the run screen works through, in order. */
enum class StepKind {
    /** Times apps opening first, to compare with afterwards. */
    MEASURE_BEFORE,
    ANIMATIONS, REFRESH, CACHES, OPTIMIZE,
    MEASURE_AFTER,
    FINISH
}

object Plan {

    /** A phone not restarted in this long is better for a restart. */
    const val LONG_UPTIME_SECONDS = 7 * 86_400L

    /** [self]: tuning the phone the app runs on, over its own wireless debugging. */
    /** [lastOptimizeSeconds]: how long optimizing took on this phone last time, if known. */
    fun options(s: Snapshot, usb: Boolean, self: Boolean = false, lastOptimizeSeconds: Long? = null): List<Option> = buildList {
        val noun = s.device.form.noun
        val t = s.settings
        if (Capabilities.animations(s) == Support.Available) {
            val done = (t.animationScale ?: 1f) == 0.5f
            add(
                Option(
                    Change.ANIMATIONS, "Faster animations",
                    "Opening apps and switching screens feel quicker. The change people notice most.",
                    "Instant", recommended = !done, alreadyDone = done
                )
            )
        }
        if (Capabilities.refreshRate(s) == Support.Available) {
            val hz = t.maxRefreshRate.toInt()
            add(
                Option(
                    Change.REFRESH, "Always $hz Hz",
                    "Keeps scrolling smooth instead of dropping to 60 Hz. Uses a little more battery.",
                    "Instant", recommended = !t.alwaysMaxRefresh, alreadyDone = t.alwaysMaxRefresh
                )
            )
        }
        val h = s.health
        add(
            Option(
                Change.CACHES, "Clear app caches",
                "Frees space. Apps rebuild what they need, and nobody gets logged out.",
                "Under a minute",
                recommended = h.storageTotalKb == 0L || h.storageFreeFraction < 0.25f
            )
        )
        if (Capabilities.optimize(s) == Support.Available) {
            val estimate = estimate(s, lastOptimizeSeconds = lastOptimizeSeconds)
            add(
                Option(
                    Change.OPTIMIZE, "Optimize apps",
                    "Does the tune-up Android saves for overnight charging, so apps open faster. " +
                        if (self) "Runs by itself: you can close aTuneup once it has started."
                        else "Runs on the $noun by itself: you can unplug once it has started.",
                    "${estimate.text} on the $noun" + (estimate.lastTimeSeconds?.let { " (${estimate.basis})" } ?: ""),
                    recommended = true
                )
            )
        }
        add(
            Option(
                Change.MEASURE, "Time the speed-up",
                "Closes and reopens a few apps, like Chrome and YouTube, before and after, to show the difference. " +
                    "They flash up on the screen for a moment." + if (self) " aTuneup comes back by itself." else "",
                "About 30 seconds", recommended = true
            )
        )
        add(
            Option(
                Change.RESTART, "Restart at the end",
                (if (h.uptimeSeconds > LONG_UPTIME_SECONDS) "It hasn't restarted in ${days(h.uptimeSeconds)}. " +
                    "A restart clears out apps stuck in the background."
                else "Clears out apps stuck in the background.") +
                    if (self) " aTuneup closes as it restarts." else "",
                "About a minute", recommended = h.uptimeSeconds > LONG_UPTIME_SECONDS
            )
        )
        add(
            Option(
                Change.TURN_OFF, "Turn off ${if (usb) "USB" else "wireless"} debugging",
                if (self) "It's only needed while tuning. The changes stay." else "Leaves the $noun as it was found. The changes stay.",
                "Instant", recommended = true
            )
        )
    }

    /** Restarting turns debugging off too, so that switch can't be turned off while it's on. */
    fun lockIfRestarting(options: List<Option>, chosen: Set<Change>): List<Option> =
        options.map {
            if (it.change == Change.TURN_OFF && Change.RESTART in chosen) it.copy(lockedOn = "Restarting turns it off too.")
            else it
        }

    fun defaults(options: List<Option>): Set<Change> = options.filter { it.recommended }.map { it.change }.toSet()

    /** The steps to run for these choices. Finishing up always comes last, and only once. */
    fun steps(chosen: Set<Change>): List<StepKind> = buildList {
        // Timing only means something around a change that could make a difference.
        val measure = Change.MEASURE in chosen && chosen.any { it in SPEED_CHANGES }
        if (measure) add(StepKind.MEASURE_BEFORE)
        if (Change.ANIMATIONS in chosen) add(StepKind.ANIMATIONS)
        if (Change.REFRESH in chosen) add(StepKind.REFRESH)
        if (Change.CACHES in chosen) add(StepKind.CACHES)
        if (Change.OPTIMIZE in chosen) add(StepKind.OPTIMIZE)
        if (measure) add(StepKind.MEASURE_AFTER)
        if (Change.RESTART in chosen || Change.TURN_OFF in chosen) add(StepKind.FINISH)
    }

    /** Steps that change the phone, as opposed to timing it or finishing up. */
    val SPEED_STEPS = setOf(StepKind.ANIMATIONS, StepKind.REFRESH, StepKind.CACHES, StepKind.OPTIMIZE)

    /** The changes that can change how fast apps open. */
    val SPEED_CHANGES = setOf(Change.ANIMATIONS, Change.REFRESH, Change.CACHES, Change.OPTIMIZE)

    /** What the phone does by itself once optimizing finishes. */
    fun afterwards(chosen: Set<Change>): Afterwards = when {
        Change.RESTART in chosen -> Afterwards.RESTART
        Change.TURN_OFF in chosen -> Afterwards.TURN_OFF
        else -> Afterwards.NOTHING
    }

    fun stepTitle(kind: StepKind, s: Snapshot, chosen: Set<Change>, self: Boolean = false): String = when (kind) {
        StepKind.MEASURE_BEFORE -> "Time apps opening"
        StepKind.MEASURE_AFTER -> "Time them again"
        StepKind.ANIMATIONS -> "Faster animations"
        StepKind.REFRESH -> "Always ${s.settings.maxRefreshRate.toInt()} Hz"
        StepKind.CACHES -> "Clear app caches"
        StepKind.OPTIMIZE -> "Optimize apps"
        StepKind.FINISH -> when {
            Change.RESTART in chosen -> "Restart the ${s.device.form.noun}"
            self -> "Turn off wireless debugging"
            else -> "Turn off debugging"
        }
    }

    /** Things only the phone's own menus can do, or that it doesn't need. */
    fun tips(s: Snapshot): List<ManualTip> = buildList {
        when (val r = Capabilities.refreshRate(s)) {
            is Support.OnThePhone -> add(
                ManualTip(
                    "Smoother screen (${s.settings.maxRefreshRate.toInt()} Hz)",
                    "This ${s.device.form.noun} keeps its own setting for it: ${r.steps}.",
                    TipShortcut.DISPLAY
                )
            )
            else -> Unit
        }
        when (val a = Capabilities.animations(s)) {
            is Support.Unavailable -> add(ManualTip("Faster animations", a.why))
            else -> Unit
        }
        when (val o = Capabilities.optimize(s)) {
            is Support.NotNeeded -> add(ManualTip("Optimize apps: not needed", o.why))
            is Support.Unavailable -> add(ManualTip("Optimize apps", o.why))
            else -> Unit
        }
    }

    /** How long optimizing should take on this phone. */
    fun estimate(
        s: Snapshot,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
        lastOptimizeSeconds: Long? = null
    ): Estimates.Minutes {
        // How it went last time on this phone beats any rule of thumb.
        if (lastOptimizeSeconds != null && lastOptimizeSeconds > 0) return Estimates.fromLastTime(lastOptimizeSeconds)
        val ageDays = if (s.device.buildDateUtc > 0) (nowSeconds - s.device.buildDateUtc) / 86_400 else Long.MAX_VALUE
        return Estimates.optimize(s.apps.user, recentUpdate = ageDays < 45)
    }

    /** "About 1 minute": the part that needs the phones connected. */
    fun attendedMinutes(chosen: Set<Change>): Int = 1 + (if (Change.CACHES in chosen) 1 else 0)

    private fun days(seconds: Long): String {
        val d = seconds / 86_400
        return if (d == 1L) "a day" else "$d days"
    }
}
