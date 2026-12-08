package com.pixeltune.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp
import com.pixeltune.tune.Change
import com.pixeltune.tune.Plan
import com.pixeltune.tune.TuneUp
import com.pixeltune.tune.StepKind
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

/** Draws each screen with demo data. Runs only with -Pscreenshots. */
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
            memTotalKb = 11_797_752, memAvailableKb = 3_120_044, uptimeSeconds = 19 * 86_400L,
            batteryCapacityPercent = 87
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
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // The settled state: Robolectric's software capture doesn't run Compose animations.
                        CompositionLocalProvider(LocalReducedMotion provides true) {
                            ProvideEntrance(screen) { Content() }
                        }
                    }
                }
            }
        }
        repeat(8) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400)) }
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val dir = File("build/outputs/screenshots").apply { mkdirs() }
        File(dir, "$screen.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    private val tuned = snapshot.copy(
        settings = snapshot.settings.copy(windowAnimation = 0.5f, transitionAnimation = 0.5f, animatorDuration = 0.5f, minRefreshRate = 120f)
    )

    private fun steps(vararg s: Pair<StepKind, StepStatus>, details: Map<StepKind, String> = emptyMap()) =
        s.map { (k, st) -> RunStep(k, Plan.stepTitle(k, snapshot, setOf(Change.RESTART)), st, details[k], changed = st == StepStatus.DONE && k in Plan.SPEED_STEPS) }

    private val history = listOf(
        TuneUp(System.currentTimeMillis() - 33 * 86_400_000L, "Pixel 8 Pro", "39071FDJH00ABC", true, 3, 0, 2_500_000, 420, 0.21f),
        TuneUp(System.currentTimeMillis() - 70 * 86_400_000L, "Galaxy S9", "6d1a2b3c", false, 4, 1, 900_000, null, null)
    )

    @Composable
    private fun Content() {
        when (screen) {
            "setup" -> SetupContent(
                state = UiState(usb = UsbStatus.READY, usbName = "Pixel 8 Pro", usbMaker = "Google"),
                onPair = { _, _, _, _ -> }, onConnect = {}, onConnectManual = { _, _ -> }
            )
            "self" -> SetupContent(
                state = UiState(target = Target.SELF, self = SelfStatus.READY, selfPaired = false, history = history, reminderOn = true),
                onPair = { _, _, _, _ -> }, onConnect = {}, onConnectManual = { _, _ -> }, preview = true
            )
            "selfplan" -> PlanContent(UiState(phase = Phase.CONNECTED, link = Link.SELF, snapshot = tuned), tuned)
            "plan" -> PlanContent(UiState(phase = Phase.CONNECTED, link = Link.USB, snapshot = snapshot, canRestoreOriginals = true), snapshot)
            "old" -> {
                val old = Snapshot(
                    DeviceInfo("SM-G900F", "samsung", "6.0.1", 23, "2018-03-01", "6d1a2b3c", 1_520_000_000, "samsung"),
                    Health(12_897_484, 1_198_323, 54, 28.5f, "Good", null, null, null, 1_857_688, 220_892, 41 * 86_400L),
                    TuneSettings(1f, 1f, 1f, null, null, 60f),
                    apps = AppCounts(31, 0)
                )
                PlanContent(UiState(phase = Phase.CONNECTED, link = Link.USB, snapshot = old), old)
            }
            "running" -> {
                val now = System.currentTimeMillis()
                val job = OptimizeJob(1_000, null, null, true, 1_000 + 3 * 60 + 12, Afterwards.RESTART, now)
                RunContent(
                    RunState(
                        steps = steps(
                            StepKind.ANIMATIONS to StepStatus.DONE, StepKind.REFRESH to StepStatus.DONE,
                            StepKind.CACHES to StepStatus.DONE, StepKind.OPTIMIZE to StepStatus.RUNNING,
                            StepKind.FINISH to StepStatus.WAITING,
                            details = mapOf(
                                StepKind.ANIMATIONS to "Checked: windows, transitions and animations all run at 0.5×.",
                                StepKind.REFRESH to "Checked: the screen now stays at 120 Hz.",
                                StepKind.CACHES to "Checked: freed 2.4 GB."
                            )
                        ),
                        chosen = setOf(Change.ANIMATIONS, Change.REFRESH, Change.CACHES, Change.OPTIMIZE, Change.RESTART),
                        deviceName = "Pixel 8 Pro", usb = true, estimate = Plan.estimate(tuned), optimize = job, startedAtMs = now - 300_000
                    )
                )
            }
            else -> {
                val now = System.currentTimeMillis()
                DoneContent(
                    RunState(
                        steps = steps(
                            StepKind.MEASURE_BEFORE to StepStatus.DONE,
                            StepKind.ANIMATIONS to StepStatus.DONE, StepKind.REFRESH to StepStatus.DONE,
                            StepKind.CACHES to StepStatus.DONE, StepKind.OPTIMIZE to StepStatus.DONE,
                            StepKind.MEASURE_AFTER to StepStatus.DONE,
                            StepKind.FINISH to StepStatus.DONE,
                            details = mapOf(
                                StepKind.ANIMATIONS to "Checked: windows, transitions and animations all run at 0.5×.",
                                StepKind.REFRESH to "Checked: the screen now stays at 120 Hz.",
                                StepKind.CACHES to "Checked: freed 2.4 GB.",
                                StepKind.OPTIMIZE to "Checked: finished on the phone in 7 min.",
                                StepKind.FINISH to "Checked: it's restarting now (about a minute), with debugging off."
                            )
                        ),
                        chosen = setOf(Change.ANIMATIONS, Change.REFRESH, Change.CACHES, Change.OPTIMIZE, Change.RESTART),
                        deviceName = "Pixel 8 Pro", usb = false, self = true, startedAtMs = now - 9 * 60_000, finishedAtMs = now,
                        finished = true, connected = false,
                        launchBefore = mapOf("com.android.chrome" to 1240, "com.google.android.youtube" to 980, "com.google.android.gm" to 760),
                        launchAfter = mapOf("com.android.chrome" to 910, "com.google.android.youtube" to 800, "com.google.android.gm" to 610)
                    ),
                    tips = Plan.tips(snapshot.copy(device = snapshot.device.copy(manufacturer = "OPPO", brandName = "oppo"))),
                    onTip = {},
                    reminderOn = true,
                    onReminder = {}
                )
            }
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = listOf("setup", "self", "plan", "selfplan", "running", "done", "old").map { arrayOf<Any>(it) }
    }
}
