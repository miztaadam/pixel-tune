package com.pixeltune.ui

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.compose.runtime.staticCompositionLocalOf
import com.pixeltune.tune.FormFactor

/** Whether aTuneup itself is running on a phone or a tablet, so it can say "this tablet". */
object ThisDevice {
    @Volatile private var known: FormFactor? = null

    fun form(context: Context): FormFactor = known ?: read(context.applicationContext).also { known = it }

    /** From the whole built-in screen, so split screen or bigger text doesn't change the answer. */
    private fun read(context: Context): FormFactor = runCatching {
        val largest = context.getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY).supportedModes
            .maxBy { it.physicalWidth * it.physicalHeight }
        FormFactor.detect(
            traits = "",
            widthPx = largest.physicalWidth,
            heightPx = largest.physicalHeight,
            densityDpi = DisplayMetrics.DENSITY_DEVICE_STABLE,
            hinge = context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
        )
    }.getOrDefault(FormFactor.PHONE)
}

/** What aTuneup is running on, for the screens' wording. */
val LocalThisForm = staticCompositionLocalOf { FormFactor.PHONE }
