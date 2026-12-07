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
}
