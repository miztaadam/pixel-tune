package com.pixeltune.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.pixeltune.adb.FoundService
import com.pixeltune.tune.Afterwards
import com.pixeltune.tune.AppCounts
import com.pixeltune.tune.DeviceInfo
import com.pixeltune.tune.OptimizeJob
import com.pixeltune.tune.Health
import com.pixeltune.tune.Snapshot
import com.pixeltune.tune.TuneSettings
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Draws the setup and dashboard screens with demo data. Runs only with -Pscreenshots. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w411dp-h3600dp-xxhdpi", sdk = [35])
class ScreensScreenshotTest(private val screen: String) {

    private val snapshot = Snapshot(
        DeviceInfo("Pixel 8 Pro", "Google", "16", 36, "2026-11-05", "39071FDJH00ABC",
            System.currentTimeMillis() / 1000 - 12 * 86_400),
        Health(
            storageTotalKb = 117_081_612, storageFreeKb = 9_958_156, batteryLevel = 76, batteryTempC = 31.2f,
            batteryHealth = "Good", batteryCycles = 211, thermalStatus = 0, skinTempC = 33.4f,
            memTotalKb = 11_797_752, memAvailableKb = 3_120_044, uptimeSeconds = 19 * 86_400L
        ),
        TuneSettings(null, null, null, 120f, null, 120f),
        apps = AppCounts(84, 412)
    )

    @Test
    fun capture() {
        assumeTrue(System.getProperty("pixeltune.screenshots") == "true")
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.setContent {
            PixelTuneTheme {
                AppScaffold {
                    when (screen) {
                        "setup" -> SetupContent(
                            state = UiState(
                                usb = UsbStatus.READY, usbName = "Pixel 8 Pro",
                                found = listOf(
                                    FoundService(FoundService.Kind.PAIRING, "adb-39071FDJH00ABC-a1B2c3", "192.168.1.23", 37155),
                                    FoundService(FoundService.Kind.CONNECT, "adb-39071FDJH00ABC-a1B2c3", "192.168.1.23", 41231)
                                )
                            ),
                            onPair = { _, _, _, _ -> }, onConnect = {}, onConnectManual = { _, _ -> }
                        )
                        "old" -> {
                            val old = Snapshot(
                                DeviceInfo("SM-G900F", "samsung", "5.0", 21, "", "6d1a2b3c", 1420070400, "samsung"),
                                Health(12_897_484, 8_598_323, 54, 28.5f, "Good", null, null, null, 1_857_688, 620_892, 41 * 86_400L),
                                TuneSettings(1f, 1f, 1f, null, null, 60f),
                                apps = AppCounts(31, 0)
                            )
                            DashboardContent(UiState(phase = Phase.CONNECTED, link = Link.USB, snapshot = old), old, DashboardActions())
                        }
                        "optimizing" -> {
                            val now = System.currentTimeMillis()
                            val job = OptimizeJob(1_000, null, null, true, 1_000 + 3 * 60 + 12, Afterwards.NOTHING, now)
                            MessageBanner(Message("Optimizing is running on his Pixel now: usually 4–15 min. You can unplug the cable whenever you like; it carries on by itself. To leave now, tap \"Finish when it's done\" below.")) {}
                            DashboardContent(
                                UiState(phase = Phase.CONNECTED, link = Link.USB, snapshot = snapshot, cachesCleared = true),
                                snapshot.copy(
                                    settings = snapshot.settings.copy(windowAnimation = 0.5f, transitionAnimation = 0.5f, animatorDuration = 0.5f, minRefreshRate = 120f),
                                    optimize = job
                                ),
                                DashboardActions()
                            )
                        }
                        else -> {
                            MessageBanner(Message("Animations now run at 0.5× speed.")) {}
                            DashboardContent(
                                UiState(phase = Phase.CONNECTED, snapshot = snapshot, canRestoreOriginals = true,
                                    log = listOf("21:40:02  Connected to 192.168.1.23:41231")),
                                snapshot.copy(settings = snapshot.settings.copy(windowAnimation = 0.5f, transitionAnimation = 0.5f, animatorDuration = 0.5f)),
                                DashboardActions()
                            )
                        }
                    }
                }
            }
        }
        repeat(2) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)) }
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val dir = File("build/outputs/screenshots").apply { mkdirs() }
        File(dir, "$screen.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = listOf(arrayOf("setup"), arrayOf("dashboard"), arrayOf("optimizing"), arrayOf("old"))
    }
}
