package com.pixeltune.tune

/**
 * The shell script that reads the phone's state in one round trip, and the parser for its output.
 * Sections are marked with `##name` lines.
 */
object Probe {

    val SCRIPT = listOf(
        "echo '##props'",
        "getprop ro.product.model",
        "getprop ro.product.manufacturer",
        "getprop ro.build.version.release",
        "getprop ro.build.version.sdk",
        "getprop ro.build.version.security_patch",
        "getprop ro.serialno",
        "getprop ro.build.date.utc",
        "echo '##df'",
        "df -k /data | tail -n 1",
        "echo '##battery'",
        "dumpsys battery",
        "echo '##thermal'",
        "dumpsys thermalservice | grep -E 'Thermal Status|Temperature\\{'",
        "echo '##meminfo'",
        "head -n 3 /proc/meminfo",
        "echo '##uptime'",
        "cat /proc/uptime",
        "echo '##anim'",
        "settings get global window_animation_scale",
        "settings get global transition_animation_scale",
        "settings get global animator_duration_scale",
        "echo '##refresh'",
        "settings get system peak_refresh_rate",
        "settings get system min_refresh_rate",
        "echo '##fps'",
        "dumpsys display | grep -oE 'fps=[0-9.]+' | sort -u",
        "echo '##apps'",
        "pm list packages -3 2>/dev/null | wc -l",
        "pm list packages 2>/dev/null | wc -l"
    ).joinToString("; ") + "; " + optimizeScript()

    /** Reads just the optimization status: quick enough to check every few seconds. */
    fun optimizeScript(dir: String = Fixes.WORK_DIR): String = listOf(
        "echo '##now'",
        "date +%s",
        "echo '##optimize'",
        "cat $dir/status 2>/dev/null",
        "echo '##alive'",
        // The pid on the started line, if that process is still the optimize script.
        "p=$(sed -n 's/^started [0-9]* \\([0-9]*\\)$/\\1/p' $dir/status 2>/dev/null)",
        "[ -n \"${'$'}p\" ] && grep -q optimize.sh /proc/${'$'}p/cmdline 2>/dev/null && echo yes",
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
            model = prop(0).ifEmpty { "Unknown phone" },
            manufacturer = prop(1),
            android = prop(2),
            sdk = prop(3).toIntOrNull() ?: 0,
            securityPatch = prop(4),
            serial = prop(5).ifEmpty { prop(0) },
            buildDateUtc = prop(6).toLongOrNull() ?: 0L
        )

        val (total, free) = parseDf(s["df"].orEmpty().firstOrNull().orEmpty())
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
            },
            thermalStatus = s["thermal"].orEmpty().firstNotNullOfOrNull {
                Regex("Thermal Status:\\s*(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull()
            },
            skinTempC = skinTemperature(s["thermal"].orEmpty()),
            memTotalKb = meminfoKb(meminfo, "MemTotal"),
            memAvailableKb = meminfoKb(meminfo, "MemAvailable"),
            uptimeSeconds = s["uptime"].orEmpty().firstOrNull()?.trim()?.substringBefore(' ')
                ?.toDoubleOrNull()?.toLong() ?: 0L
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
        val apps = s["apps"].orEmpty().map { it.trim().toIntOrNull() ?: 0 }
        return Snapshot(
            device, health, settings,
            apps = AppCounts(apps.getOrElse(0) { 0 }, apps.getOrElse(1) { 0 }),
            optimize = parseOptimize(s)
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
            alive = s["alive"].orEmpty().any { it.trim() == "yes" },
            deviceNow = s["now"].orEmpty().firstOrNull()?.trim()?.toLongOrNull() ?: startedAt,
            afterwards = when (s["after"].orEmpty().firstOrNull()?.trim()) {
                "restart" -> Afterwards.RESTART
                "off" -> Afterwards.TURN_OFF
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

    /** `df -k` data line: filesystem, size, used, available, use%, mount. Returns total and free KB. */
    internal fun parseDf(line: String): Pair<Long, Long> {
        val cols = line.trim().split(Regex("\\s+"))
        if (cols.size < 4) return 0L to 0L
        return (cols[1].toLongOrNull() ?: 0L) to (cols[3].toLongOrNull() ?: 0L)
    }

    /** A `name: value` line from dumpsys output. */
    internal fun field(lines: List<String>, name: String): String? =
        lines.firstOrNull { it.trim().startsWith("$name:") }?.substringAfter(':')?.trim()

    /** `settings get` prints "null" for unset values. */
    internal fun settingFloat(value: String?): Float? =
        value?.trim()?.takeUnless { it.isEmpty() || it == "null" }?.toFloatOrNull()

    internal fun maxFps(lines: List<String>): Float =
        lines.mapNotNull { it.trim().removePrefix("fps=").toFloatOrNull() }
            .filter { it in 1f..240f }
            .maxOrNull() ?: 60f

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
