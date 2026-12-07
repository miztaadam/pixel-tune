package com.pixeltune.tune

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Probe output and fix availability across Android versions and brands. */
class CompatibilityTest {

    /**
     * Shaped like an Android 5 Samsung: toolbox df that ignores -k and prints sizes like "12.6G",
     * no MemAvailable, no thermal service, no grep (so the whole display dump), and \r\n line ends.
     */
    private val lollipop = """
        ##props
        SM-G900F
        samsung
        5.0
        21

        6d1a2b3c
        1420070400
        samsung
        ##hassettings
        yes
        ##df
        -k: No such file or directory
        Filesystem               Size     Used     Free   Blksize
        /data                   12.3G     4.1G     8.2G   4096
        Filesystem               Size     Used     Free   Blksize
        /data                   12.3G     4.1G     8.2G   4096
        ##battery
        Current Battery Service state:
          level: 54
          temperature: 285
          health: 2
        ##thermal
        Can't find service: thermalservice
        ##meminfo
        MemTotal:        1857688 kB
        MemFree:          120344 kB
        Buffers:           20448 kB
        Cached:           480100 kB
        ##uptime
        3600.50 7000.10
        ##anim
        1.0
        1.0
        1.0
        ##refresh
        null
        null
        ##fps
        Display Devices: size=1
          DisplayDeviceInfo{"Built-in Screen": 1080 x 1920, 60.0 fps, density 480}
          mDisplayInfos: ... refreshRate 60.0
        ##apps
        package:com.whatsapp
        package:com.facebook.katana
        package:com.spotify.music
        ##now
        1420074000
        ##optimize
        ##alive

        ##after
        ##end
    """.trimIndent().replace("\n", "\r\n")

    @Test
    fun readsAnAndroid5Samsung() {
        val s = Probe.parse(lollipop)
        assertEquals("SM-G900F", s.device.model)
        assertEquals(21, s.device.sdk)
        assertEquals(Brand.SAMSUNG, s.device.brand)
        assertEquals("Samsung SM-G900F", s.device.displayName)
        assertEquals("", s.device.securityPatch)
        assertTrue(s.device.hasSettings)
        assertEquals((12.3 * 1024 * 1024).toLong(), s.health.storageTotalKb)
        assertEquals((8.2 * 1024 * 1024).toLong(), s.health.storageFreeKb)
        assertEquals(1857688L, s.health.memTotalKb)
        assertEquals(120344L + 20448 + 480100, s.health.memAvailableKb)
        assertNull(s.health.thermalStatus)
        assertNull(s.health.skinTempC)
        assertEquals(54, s.health.batteryLevel)
        assertEquals(1f, s.settings.animationScale)
        assertEquals(60f, s.settings.maxRefreshRate)
        assertEquals(3, s.apps.user)
        assertNull(s.optimize)
    }

    @Test
    fun android5And6DoNotNeedOptimizingAndOlderCannot() {
        val s = Probe.parse(lollipop)
        assertTrue(Capabilities.optimize(s) is Support.NotNeeded)
        assertEquals(Support.Available, Capabilities.animations(s))
        assertNull("60 Hz screen: no refresh fix", Capabilities.refreshRate(s))

        val kitkat = s.copy(device = s.device.copy(sdk = 19, android = "4.4.2"))
        assertTrue(Capabilities.optimize(kitkat) is Support.Unavailable)
        val jellyBean = s.copy(device = s.device.copy(sdk = 16, android = "4.1.2", hasSettings = false))
        assertTrue(Capabilities.animations(jellyBean) is Support.Unavailable)
        assertEquals(Support.Available, Capabilities.optimize(s.copy(device = s.device.copy(sdk = 24))))
    }

    @Test
    fun noSettingsCommandMeansNoSettingValues() {
        val out = lollipop.replace("yes\r\n##df", "\r\n##df")
            .replace("1.0\r\n1.0\r\n1.0", "/system/bin/sh: settings: not found\r\n/system/bin/sh: settings: not found\r\n/system/bin/sh: settings: not found")
            .replace("\r\n21\r\n", "\r\n16\r\n")
        val s = Probe.parse(out)
        assertFalse(s.device.hasSettings)
        assertNull(s.settings.windowAnimation)
        assertTrue(Capabilities.animations(s) is Support.Unavailable)
    }

    @Test
    fun brandsWithTheirOwnRefreshSettingGetSentToIt() {
        val base = Probe.parse(lollipop)
        fun phone(manufacturer: String, brand: String, sdk: Int = 34) = base.copy(
            device = base.device.copy(manufacturer = manufacturer, brandName = brand, sdk = sdk),
            settings = base.settings.copy(maxRefreshRate = 120f)
        )
        assertTrue(Capabilities.refreshRate(phone("samsung", "samsung")) is Support.OnThePhone)
        assertTrue(Capabilities.refreshRate(phone("Xiaomi", "Redmi")) is Support.OnThePhone)
        assertTrue(Capabilities.refreshRate(phone("OnePlus", "OnePlus")) is Support.OnThePhone)
        assertEquals(Support.Available, Capabilities.refreshRate(phone("Google", "google")))
        assertEquals(Support.Available, Capabilities.refreshRate(phone("motorola", "motorola")))
        assertTrue("Android 9 has no standard setting", Capabilities.refreshRate(phone("Nokia", "Nokia", 28)) is Support.OnThePhone)
    }

    @Test
    fun detectsBrandsFromManufacturerOrBrand() {
        assertEquals(Brand.XIAOMI, Brand.detect("Xiaomi", "POCO"))
        assertEquals(Brand.XIAOMI, Brand.detect("", "Redmi"))
        assertEquals(Brand.ONEPLUS_OPPO, Brand.detect("realme", "realme"))
        assertEquals(Brand.PIXEL, Brand.detect("Google", "google"))
        assertEquals(Brand.MOTOROLA, Brand.detect("motorola", "moto"))
        assertEquals(Brand.OTHER, Brand.detect("Nothing", "Nothing"))
        assertEquals("Pixel 8 Pro", Probe.parse("##props\nPixel 8 Pro\nGoogle\n").device.displayName)
    }

    @Test
    fun readsRefreshRatesFromDifferentDumpFormats() {
        assertEquals(120f, Probe.maxFps(listOf("  mSupportedModes=[{id=1, width=1080, height=2400, fps=60.0}, {id=2, fps=120.0}]")))
        assertEquals(90f, Probe.maxFps(listOf("DisplayModeRecord{mMode={id=1, width=1080, height=2340, refreshRate=90.0}}")))
        assertEquals("ignores junk like 1 fps or 0", 60f, Probe.maxFps(listOf("fps=1.0", "refreshRate=0")))
    }

    @Test
    fun dfSizesInEitherFormat() {
        assertEquals(117081612L to 18958156L, Probe.parseDf(listOf(
            "Filesystem     1K-blocks     Used Available Use% Mounted on",
            "/dev/block/dm-50  117081612 98123456  18958156  84% /data"
        )))
        assertEquals(512L * 1024, Probe.sizeKb("512M"))
        assertEquals(800L, Probe.sizeKb("800K"))
        assertNull(Probe.sizeKb("lots"))
    }
}
