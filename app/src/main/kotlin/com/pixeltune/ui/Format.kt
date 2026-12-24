package com.pixeltune.ui

import com.pixeltune.adb.RemoteAdb
import com.pixeltune.tune.FormFactor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Format {
    fun size(kb: Long): String {
        val gb = kb / 1024.0 / 1024.0
        return when {
            gb >= 10 -> String.format(Locale.getDefault(), "%.0f GB", gb)
            gb >= 1 -> String.format(Locale.getDefault(), "%.1f GB", gb)
            else -> String.format(Locale.getDefault(), "%.0f MB", kb / 1024.0)
        }
    }

    fun duration(seconds: Long): String {
        val days = seconds / 86_400
        val hours = (seconds % 86_400) / 3_600
        return when {
            days >= 2 -> "$days days"
            days == 1L -> "1 day ${hours}h"
            hours >= 1 -> "${hours}h ${(seconds % 3_600) / 60}m"
            else -> "${seconds / 60} min"
        }
    }

    fun date(epochSeconds: Long): String =
        SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(epochSeconds * 1000))

    /** "2026-11-05" → "5 Nov 2026". */
    /** "Today", "Yesterday", "5 days ago", or the date for anything older than a fortnight. */
    fun ago(atMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val zone = java.time.ZoneId.systemDefault()
        val then = java.time.Instant.ofEpochMilli(atMs).atZone(zone).toLocalDate()
        val today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val days = java.time.temporal.ChronoUnit.DAYS.between(then, today)
        return when {
            days <= 0 -> "Today"
            days == 1L -> "Yesterday"
            days < 14 -> "$days days ago"
            else -> date(atMs / 1000)
        }
    }

    fun patch(patch: String): String = runCatching {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(patch) ?: return patch
        SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(parsed)
    }.getOrDefault(patch)

    fun thermal(status: Int?): String = when (status) {
        null -> "Unknown"
        0 -> "Normal"
        1 -> "Warm"
        2 -> "Hot, slowing down a little"
        3 -> "Hot, slowing down"
        4, 5 -> "Very hot, slowing down a lot"
        else -> "Overheating"
    }
}

object Errors {
    /** The error and what caused it, with their types, for the log: "IOException: x ← SSLException: y". */
    fun describe(t: Throwable): String = generateSequence(t) { it.cause?.takeIf { c -> c !== it } }
        .take(4)
        .joinToString(" ← ") { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }

    /** [here]: what aTuneup is running on, which for a self tune-up is also what's being tuned. */
    fun explain(action: String, t: Throwable, here: FormFactor = FormFactor.PHONE): String {
        val noun = here.noun
        val text = (t.message ?: t.javaClass.simpleName)
        if (t is AppViewModel.BlockedByPhone) return t.fix
        if (t is RemoteAdb.NoCommands) {
            return "Connected, but this $noun won't run any commands for aTuneup. Turn Wireless debugging off " +
                "and on again, then tap Connect. (Details: ${t.message})"
        }
        if (t is AppViewModel.StoppedAnswering) {
            return "Connected, but this $noun stopped answering partway through the health check (at " +
                "${t.parts.joinToString().lowercase()}). Turn Wireless debugging off and on again, then tap Connect."
        }
        if (action == AppViewModel.READING_SELF) {
            return "Connected, but this $noun didn't answer the health check ($text). Turn Wireless debugging " +
                "off and on again, then tap Connect."
        }
        if (action.contains("this device")) {
            if (t is RemoteAdb.PairingNeeded || t is io.github.muntashirakon.adb.AdbPairingRequiredException || text.contains("pair", true)) {
                return "This $noun has forgotten aTuneup's pairing. Pair again: step 4."
            }
            return "Couldn't connect to this $noun's Wireless debugging ($text). Check it's still on: it turns " +
                "itself off when the Wi-Fi changes. Then tap Connect."
        }
        if (action.contains("USB")) {
            return when {
                t is AppViewModel.UsbPermissionDenied ->
                    "aTuneup needs your OK to use the cable. Tap Connect and choose OK, or unplug and plug in again."
                t is kotlinx.coroutines.TimeoutCancellationException ->
                    "Nobody tapped Allow on the other device in time. Unlock it, then tap Connect and watch for the \"Allow USB debugging?\" message."
                else -> "Couldn't connect over the cable ($text). Unplug it, plug it back in, and tap Connect."
            }
        }
        return when {
            t is io.github.muntashirakon.adb.AdbPairingRequiredException ||
                text.contains("pairing", true) && action != "Pairing" ->
                "The other device hasn't paired with this $noun yet. On it, open Wireless debugging and tap \"Pair device with pairing code\"."
            action == "Pairing" ->
                "Pairing didn't work. Check the 6-digit code and that the pairing screen is still open, then try again."
            text.contains("timed out", true) || text.contains("timeout", true) ->
                "The other device didn't answer. Make sure both are on the same Wi-Fi and its Wireless debugging is still on."
            text.contains("refused", true) || text.contains("unreachable", true) ->
                "Couldn't reach the other device. Wireless debugging may have turned off: check it's on, then try again."
            else -> "$action didn't work: $text"
        }
    }
}
