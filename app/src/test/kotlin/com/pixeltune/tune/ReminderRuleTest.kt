package com.pixeltune.tune

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderRuleTest {
    private val day = 86_400_000L
    private val now = 1_000 * day

    @Test
    fun `waits a month after the last tune-up`() {
        assertFalse(ReminderRule.due(now, lastSelfTuneUpMs = now - 29 * day, enabledAtMs = 0, lastRemindedMs = null))
        assertTrue(ReminderRule.due(now, lastSelfTuneUpMs = now - 31 * day, enabledAtMs = 0, lastRemindedMs = null))
    }

    @Test
    fun `counts from turning it on when never tuned`() {
        assertFalse(ReminderRule.due(now, lastSelfTuneUpMs = null, enabledAtMs = now - 3 * day, lastRemindedMs = null))
        assertTrue(ReminderRule.due(now, lastSelfTuneUpMs = null, enabledAtMs = now - 30 * day, lastRemindedMs = null))
    }

    @Test
    fun `reminds once a month, not every day`() {
        assertFalse(ReminderRule.due(now, now - 60 * day, 0, lastRemindedMs = now - day))
        assertTrue(ReminderRule.due(now, now - 60 * day, 0, lastRemindedMs = now - 30 * day))
    }
}
