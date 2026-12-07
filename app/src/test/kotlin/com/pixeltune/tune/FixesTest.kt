package com.pixeltune.tune

import com.pixeltune.adb.FoundService
import com.pixeltune.ui.parseAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FixesTest {

    @Test
    fun animationCommandsSetAllThreeScales() {
        assertEquals(
            "settings put global window_animation_scale 0.5; " +
                "settings put global transition_animation_scale 0.5; " +
                "settings put global animator_duration_scale 0.5",
            Fixes.setAnimations(0.5f)
        )
        assertEquals(true, Fixes.setAnimations(0f).contains("window_animation_scale 0.0"))
    }

    @Test
    fun refreshCommand() {
        assertEquals(
            "settings put system peak_refresh_rate 120.0; settings put system min_refresh_rate 120.0",
            Fixes.alwaysMaxRefresh(120f)
        )
    }

    @Test
    fun restoreDeletesSettingsThatWereUnset() {
        assertEquals("settings delete system min_refresh_rate", Fixes.restore("system", Fixes.MIN, null))
        assertEquals("settings put global window_animation_scale 1.0", Fixes.restore("global", Fixes.WINDOW, 1f))
    }

    @Test
    fun serialComesFromServiceName() {
        assertEquals("39071FDJH00ABC", FoundService(FoundService.Kind.CONNECT, "adb-39071FDJH00ABC-xY1z2A", "10.0.0.5", 41231).serial)
        assertNull(FoundService(FoundService.Kind.CONNECT, "something-else", "10.0.0.5", 1).serial)
    }

    @Test
    fun parsesTypedAddresses() {
        assertEquals("192.168.1.23" to 37155, parseAddress("192.168.1.23:37155"))
        assertEquals("fe80::1" to 5555, parseAddress("[fe80::1]:5555"))
        assertNull(parseAddress("192.168.1.23"))
        assertNull(parseAddress(":123"))
        assertNull(parseAddress("10.0.0.1:99999"))
    }
}
