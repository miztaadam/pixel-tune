package com.pixeltune.tune

import kotlin.math.abs
import kotlin.math.roundToInt

/** One finished tune-up, as remembered for the history list and the next time's estimates. */
data class TuneUp(
    val atMs: Long,
    val deviceName: String,
    /** Which phone: its serial number, or its name where Android hides the serial. */
    val phoneKey: String,
    val self: Boolean,
    /** Changes that changed something (not checks, timings or finishing up). */
    val changes: Int,
    val failed: Int,
    val freedKb: Long?,
    val optimizeSeconds: Long?,
    /** How much faster apps opened afterwards, as a fraction; negative is slower. */
    val faster: Float?
) {
    /** "2 changes · freed 6.1 GB · optimized in 3 min · apps 18% faster". */
    fun summary(size: (Long) -> String): String = buildList {
        add(
            when (changes) {
                0 -> "Nothing needed changing"
                1 -> "1 change"
                else -> "$changes changes"
            }
        )
        freedKb?.takeIf { it > 10 * 1024 }?.let { add("freed ${size(it)}") }
        optimizeSeconds?.let { add("optimized in ${Estimates.elapsed(it)}") }
        faster?.let { f ->
            val pct = (abs(f) * 100).roundToInt()
            add(
                when {
                    f >= LaunchTimes.SAME -> "apps $pct% faster"
                    f <= -LaunchTimes.SAME -> "apps $pct% slower"
                    else -> "apps about as fast"
                }
            )
        }
        if (failed > 0) add(if (failed == 1) "1 snag" else "$failed snags")
    }.joinToString(" · ")
}

/**
 * Past tune-ups, newest first, kept as plain text: one per line, fields separated by tabs.
 * Pure, so it can be tested without a phone; [Store] keeps the text in preferences.
 */
object History {

    const val KEEP = 30

    fun encode(items: List<TuneUp>): String = items.take(KEEP).joinToString("\n") { t ->
        listOf(
            VERSION, t.atMs, clean(t.deviceName), clean(t.phoneKey), if (t.self) 1 else 0, t.changes, t.failed,
            t.freedKb ?: "", t.optimizeSeconds ?: "", t.faster ?: ""
        ).joinToString("\t")
    }

    fun decode(text: String?): List<TuneUp> = text.orEmpty().lines().mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 10 || f[0] != VERSION) return@mapNotNull null
        runCatching {
            TuneUp(
                atMs = f[1].toLong(),
                deviceName = f[2],
                phoneKey = f[3],
                self = f[4] == "1",
                changes = f[5].toInt(),
                failed = f[6].toInt(),
                freedKb = f[7].toLongOrNull(),
                optimizeSeconds = f[8].toLongOrNull(),
                faster = f[9].toFloatOrNull()
            )
        }.getOrNull()
    }

    /** Newest first, with [item] added. */
    fun add(items: List<TuneUp>, item: TuneUp): List<TuneUp> = (listOf(item) + items).take(KEEP)

    /** How long optimizing took the last time this phone was tuned, if it finished. */
    fun lastOptimizeSeconds(items: List<TuneUp>, phoneKey: String): Long? =
        items.firstOrNull { it.phoneKey == phoneKey && it.optimizeSeconds != null }?.optimizeSeconds

    /** When this phone was last tuned up, if ever. */
    fun lastTuneUpMs(items: List<TuneUp>, phoneKey: String): Long? = items.firstOrNull { it.phoneKey == phoneKey }?.atMs

    /** Which phone this is: its serial, or its name where Android hides the serial. */
    fun keyFor(device: DeviceInfo): String = device.serial.takeIf { it.isNotBlank() && it != "unknown" } ?: device.displayName

    private const val VERSION = "1"

    private fun clean(text: String) = text.replace('\t', ' ').replace('\n', ' ')
}
