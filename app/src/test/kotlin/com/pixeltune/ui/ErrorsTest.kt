package com.pixeltune.ui

import com.pixeltune.adb.RemoteAdb
import io.github.muntashirakon.adb.AdbPairingRequiredException
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ErrorsTest {

    @Test
    fun `a silent health check on this phone says so, not that it couldn't connect`() {
        val text = Errors.explain(AppViewModel.READING_SELF, RemoteAdb.NoAnswer("The phone", 45_000, null))
        assertTrue(text, text.startsWith("Connected, but this phone didn't answer"))
        assertTrue(text, text.contains("45 seconds"))
    }

    @Test
    fun `a forgotten pairing asks to pair again`() {
        val text = Errors.explain(AppViewModel.CONNECTING_SELF, AdbPairingRequiredException("ADB pairing is required."))
        assertTrue(text, text.contains("Pair again"))
    }

    @Test
    fun `other connection failures on this phone point at Wireless debugging`() {
        val text = Errors.explain(AppViewModel.CONNECTING_SELF, IOException("Connection refused"))
        assertTrue(text, text.startsWith("Couldn't connect to this phone's Wireless debugging (Connection refused)"))
    }

    @Test
    fun `a phone that runs no commands says so, and suggests pausing a VPN`() {
        val t = RemoteAdb.NoCommands(listOf("shell: The phone didn't answer within 8 seconds", "exec: The phone didn't answer within 8 seconds"))
        val text = Errors.explain(AppViewModel.READING_SELF, t)
        assertTrue(text, text.startsWith("Connected, but this phone won't run any commands"))
        assertTrue(text, text.contains("Tailscale"))
        assertTrue(text, text.contains("exec:"))
    }

    @Test
    fun `stopping partway names where`() {
        val text = Errors.explain(AppViewModel.READING_SELF, AppViewModel.StoppedAnswering(listOf("Battery", "Temperature")))
        assertTrue(text, text.contains("(at battery, temperature)"))
    }
}
