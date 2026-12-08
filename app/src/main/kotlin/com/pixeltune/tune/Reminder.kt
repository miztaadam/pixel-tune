package com.pixeltune.tune

/** When the monthly "time for a tune-up" reminder is due. Pure, so it can be tested. */
object ReminderRule {

    const val EVERY_MS = 30L * 86_400_000L

    /**
     * Due once a month has passed since this phone was last tuned up (or since the reminder was
     * turned on, if it never has been), and not again within a month of the last reminder.
     */
    fun due(nowMs: Long, lastSelfTuneUpMs: Long?, enabledAtMs: Long, lastRemindedMs: Long?): Boolean {
        val since = maxOf(lastSelfTuneUpMs ?: 0L, enabledAtMs)
        if (nowMs - since < EVERY_MS) return false
        return lastRemindedMs == null || nowMs - lastRemindedMs >= EVERY_MS
    }
}
