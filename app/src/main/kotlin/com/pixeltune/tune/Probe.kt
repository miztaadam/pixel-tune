package com.pixeltune.tune

/**
 * The shell script that reads the phone's state in one round trip, and the parser for its output.
 * Sections are marked with `##name` lines.
 */
object Probe {

    /**
     * Uses only what every Android version has: getprop, cat, df, dumpsys, pm and the shell's own
     * builtins. Filtering happens in [parse], not with grep or sed on the phone, because Android 5
     * and older ship without them.
     */
    val SCRIPT get() = PARTS.joinToString("; ") { it.command }

    /** One piece of [SCRIPT]: run on its own, so a piece the phone won't answer can be skipped. */
    data class Part(val label: String, val command: String)

    /** [SCRIPT] in pieces, each printing its own `##name` markers. */
    val PARTS: List<Part> = listOf(
        part(
            "Phone details", "props",
            "getprop ro.product.model",
            "getprop ro.product.manufacturer",
            "getprop ro.build.version.release",
            "getprop ro.build.version.sdk",
            "getprop ro.build.version.security_patch",
            "getprop ro.serialno",
            "getprop ro.build.date.utc",
            "getprop ro.product.brand"
        ),
        // To tell a tablet from a phone. Older versions without wm, or a hinge, print nothing for them.
        part(
            "Screen size", "form",
            "echo traits=$(getprop ro.build.characteristics)",
            "wm size 2>/dev/null",
            "wm density 2>/dev/null",
            "if command -v grep >/dev/null; then pm list features | grep hinge; else pm list features; fi"
        ),
        part("Settings tool", "hassettings", "[ -x /system/bin/settings ] && echo yes"),
        part("Storage", "df", "df -k /data 2>/dev/null || df /data"),
        part("Battery", "battery", "dumpsys battery"),
        // Where the phone lets the shell read them: how much the battery holds now, and new.
        part(
            "Battery wear", "wear",
            "b=/sys/class/power_supply/battery",
            "echo full=$(cat ${'$'}b/charge_full 2>/dev/null)",
            "echo design=$(cat ${'$'}b/charge_full_design 2>/dev/null)",
            "echo cycles=$(cat ${'$'}b/cycle_count 2>/dev/null)"
        ),
        part("Temperature", "thermal", "dumpsys thermalservice 2>/dev/null"),
        part("Memory", "meminfo", "cat /proc/meminfo"),
        part("Last restart", "uptime", "cat /proc/uptime"),
        part(
            "Animations", "anim",
            "settings get global window_animation_scale",
            "settings get global transition_animation_scale",
            "settings get global animator_duration_scale"
        ),
        part("Screen refresh", "refresh", "settings get system peak_refresh_rate", "settings get system min_refresh_rate"),
        // grep keeps this small where it exists; older phones send the whole dump.
        part(
            "Screen modes", "fps",
            "if command -v grep >/dev/null; then dumpsys display | grep -iE 'fps|refreshrate|vsync'; else dumpsys display; fi"
        ),
        part("Apps", "apps", "pm list packages -3"),
        Part("App optimizing", optimizeScript())
    )

    private fun part(label: String, section: String, vararg commands: String) =
        Part(label, (listOf("echo '##$section'") + commands).joinToString("; "))

    /** Reads just the optimization status: quick enough to check every few seconds. */
    fun optimizeScript(dir: String = Fixes.WORK_DIR): String = listOf(
        "echo '##now'",
        "date +%s",
        "echo '##optimize'",
        "cat $dir/status 2>/dev/null",
        "echo '##alive'",
        // Prints the started process's command line, if it's still running.
        "if [ -f $dir/status ]; then while read w t p; do [ \"${'$'}w\" = started ] && cat /proc/${'$'}p/cmdline 2>/dev/null; done < $dir/status; fi; echo",
        "echo '##after'",
        "cat $dir/after 2>/dev/null",
        "echo '##end'"
    ).joinToString("; ")

    fun parseOptimize(output: String): OptimizeJob? = parseOptimize(sections(output))

    fun parse(output: String): Snapshot {
        val s = sections(output)
        val props = s["props"].orEmpty()
        fun prop(i: Int) = props.getOrNull(i)?.trim().orEmpty()

        val device = DeviceInfo(
            model = prop(0).ifEmpty { "Unknown device" },
            manufacturer = prop(1),
            android = prop(2),
            sdk = prop(3).toIntOrNull() ?: 0,
            securityPatch = prop(4),
            serial = prop(5).ifEmpty { prop(0) },
            buildDateUtc = prop(6).toLongOrNull() ?: 0L,
            brandName = prop(7),
            hasSettings = s["hassettings"].orEmpty().any { it.trim() == "yes" } || prop(3).toIntOrNull()?.let { it >= 17 } == true,
            form = parseForm(s["form"].orEmpty())
        )

        val (total, free) = parseDf(s["df"].orEmpty())
        val battery = s["battery"].orEmpty()
        val meminfo = s["meminfo"].orEmpty()
        val health = Health(
            storageTotalKb = total,
            storageFreeKb = free,
            batteryLevel = field(battery, "level")?.toIntOrNull(),
            batteryTempC = field(battery, "temperature")?.toIntOrNull()?.let { it / 10f },
            batteryHealth = field(battery, "health")?.toIntOrNull()?.let(::batteryHealthName),
            batteryCycles = battery.firstNotNullOfOrNull {
                Regex("cycle.?count[:=]\\s*(\\d+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.toIntOrNull()
            } ?: wear(s["wear"].orEmpty(), "cycles")?.toInt()?.takeIf { it > 0 },
            thermalStatus = s["thermal"].orEmpty().firstNotNullOfOrNull {
                Regex("Thermal Status:\\s*(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull()
            },
            skinTempC = skinTemperature(s["thermal"].orEmpty()),
            memTotalKb = meminfoKb(meminfo, "MemTotal"),
            memAvailableKb = meminfoKb(meminfo, "MemAvailable").takeIf { it > 0 }
                // Kernels before 3.14 have no MemAvailable: free plus reclaimable cache is close.
                ?: (meminfoKb(meminfo, "MemFree") + meminfoKb(meminfo, "Cached") + meminfoKb(meminfo, "Buffers")),
            uptimeSeconds = s["uptime"].orEmpty().firstOrNull()?.trim()?.substringBefore(' ')
                ?.toDoubleOrNull()?.toLong() ?: 0L,
            batteryCapacityPercent = batteryCapacity(wear(s["wear"].orEmpty(), "full"), wear(s["wear"].orEmpty(), "design"))
        )

        val anim = s["anim"].orEmpty()
        val refresh = s["refresh"].orEmpty()
        val settings = TuneSettings(
            windowAnimation = settingFloat(anim.getOrNull(0)),
            transitionAnimation = settingFloat(anim.getOrNull(1)),
            animatorDuration = settingFloat(anim.getOrNull(2)),
            peakRefreshRate = settingFloat(refresh.getOrNull(0)),
            minRefreshRate = settingFloat(refresh.getOrNull(1)),
            maxRefreshRate = maxFps(s["fps"].orEmpty())
        )
        val userApps = s["apps"].orEmpty().count { it.trim().startsWith("package:") }
        return Snapshot(
            device, health, settings,
            apps = AppCounts(userApps, 0),
            optimize = parseOptimize(s)
        )
    }

    /**
     * The panel's own size and density are used, not an override, so choosing bigger text or a
     * lower resolution doesn't turn a tablet into a phone.
     */
    internal fun parseForm(lines: List<String>): FormFactor {
        fun numbers(pattern: String) = lines.firstNotNullOfOrNull { Regex(pattern).find(it) }?.groupValues?.drop(1)?.map { it.toIntOrNull() ?: 0 }
        val size = numbers("Physical size:\\s*(\\d+)x(\\d+)")
        return FormFactor.detect(
            traits = lines.firstOrNull { it.trim().startsWith("traits=") }?.substringAfter('=').orEmpty(),
            widthPx = size?.get(0) ?: 0,
            heightPx = size?.get(1) ?: 0,
            densityDpi = numbers("Physical density:\\s*(\\d+)")?.get(0) ?: 0,
            hinge = lines.any { "sensor.hinge_angle" in it }
        )
    }

    private fun parseOptimize(s: Map<String, List<String>>): OptimizeJob? {
        val status = s["optimize"].orEmpty().map { it.trim().split(Regex("\\s+")) }
        val started = status.firstOrNull { it.firstOrNull() == "started" } ?: return null
        val startedAt = started.getOrNull(1)?.toLongOrNull() ?: return null
        val finished = status.lastOrNull { it.firstOrNull() == "finished" }
        return OptimizeJob(
            startedAt = startedAt,
            finishedAt = finished?.getOrNull(1)?.toLongOrNull(),
            exitCode = finished?.getOrNull(2)?.toIntOrNull(),
            alive = s["alive"].orEmpty().any { "optimize.sh" in it },
            deviceNow = s["now"].orEmpty().firstOrNull()?.trim()?.toLongOrNull() ?: startedAt,
            afterwards = when (s["after"].orEmpty().firstOrNull()?.trim()) {
                "restart" -> Afterwards.RESTART
                "off", "wifioff" -> Afterwards.TURN_OFF
                else -> Afterwards.NOTHING
            }
        )
    }

    internal fun sections(output: String): Map<String, List<String>> {
        val result = mutableMapOf<String, MutableList<String>>()
        var current: MutableList<String>? = null
        for (raw in output.lineSequence()) {
            val line = raw.trimEnd('\r')
            if (line.startsWith("##")) {
                current = mutableListOf<String>().also { result[line.removePrefix("##").trim()] = it }
            } else {
                current?.add(line)
            }
        }
        return result
    }

    /**
     * Total and free KB of /data from `df`. Handles toybox (`df -k`: size, used, available in KB) and
     * the toolbox df of Android 5 and older (`/data 12.6G 3.4G 9.2G 4096`), which ignores -k.
     */
    internal fun parseDf(lines: List<String>): Pair<Long, Long> {
        val line = lines.lastOrNull { it.trim().endsWith("/data") || it.trim().startsWith("/data ") }
            ?: lines.lastOrNull { it.isNotBlank() && !it.startsWith("Filesystem") }
            ?: return 0L to 0L
        val cols = line.trim().split(Regex("\\s+"))
        if (cols.size < 4) return 0L to 0L
        return (sizeKb(cols[1]) ?: 0L) to (sizeKb(cols[3]) ?: 0L)
    }

    /** "117081612" (KB), or "12.6G" / "512M" / "800K" from old df. */
    internal fun sizeKb(value: String): Long? {
        value.toLongOrNull()?.let { return it }
        val number = value.dropLast(1).toDoubleOrNull() ?: return null
        val factor = when (value.last().uppercaseChar()) {
            'K' -> 1.0
            'M' -> 1024.0
            'G' -> 1024.0 * 1024
            'T' -> 1024.0 * 1024 * 1024
            else -> return null
        }
        return (number * factor).toLong()
    }

    /** A `name: value` line from dumpsys output. */
    internal fun field(lines: List<String>, name: String): String? =
        lines.firstOrNull { it.trim().startsWith("$name:") }?.substringAfter(':')?.trim()

    /** `settings get` prints "null" for unset values. */
    internal fun settingFloat(value: String?): Float? =
        value?.trim()?.takeUnless { it.isEmpty() || it == "null" }?.toFloatOrNull()

    /**
     * Highest rate the screen supports, from its list of display modes. Android prints them as
     * `fps=120.0` (in each mode), `refreshRate=120.0`, `vsync=120.0`, or lists like
     * `supportedRefreshRates=[60.0, 120.0]`, depending on version and maker. Rates outside
     * 30–240 Hz are noise from other parts of the dump.
     */
    internal fun maxFps(lines: List<String>): Float {
        val single = Regex("(?:fps|refreshRate|vsync)[=:]\\s*([0-9]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
        val list = Regex("(?:supported|alternative)RefreshRates[=:]\\s*\\[([0-9.,\\s]+)]", RegexOption.IGNORE_CASE)
        return lines.flatMap { line ->
            single.findAll(line).mapNotNull { it.groupValues[1].toFloatOrNull() }.toList() +
                list.findAll(line).flatMap { m -> m.groupValues[1].split(',').mapNotNull { it.trim().toFloatOrNull() } }.toList()
        }.filter { it in 30f..240f }.maxOrNull() ?: 60f
    }

    internal fun meminfoKb(lines: List<String>, key: String): Long =
        lines.firstOrNull { it.startsWith("$key:") }
            ?.let { Regex("(\\d+)").find(it)?.value?.toLongOrNull() } ?: 0L

    /** Highest skin (type 3) temperature in the thermal service's list. */
    internal fun skinTemperature(lines: List<String>): Float? =
        lines.mapNotNull { line ->
            val type = Regex("mType=(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull()
            val value = Regex("mValue=(-?[0-9.]+)").find(line)?.groupValues?.get(1)?.toFloatOrNull()
            if (type == 3 && value != null && value > -50f) value else null
        }.maxOrNull()

    private fun wear(lines: List<String>, key: String): Long? =
        lines.firstOrNull { it.trim().startsWith("$key=") }?.trim()?.removePrefix("$key=")?.trim()?.toLongOrNull()

    /** How much the battery holds compared with new, in percent; null where unknown or implausible. */
    internal fun batteryCapacity(full: Long?, design: Long?): Int? {
        if (full == null || design == null || full <= 0 || design <= 0) return null
        val percent = (full * 100 / design).toInt()
        return percent.takeIf { it in 30..110 }?.coerceAtMost(100)
    }

    internal fun batteryHealthName(code: Int): String = when (code) {
        2 -> "Good"
        3 -> "Overheating"
        4 -> "Dead"
        5 -> "Over voltage"
        6 -> "Failure"
        7 -> "Cold"
        else -> "Unknown"
    }
}
