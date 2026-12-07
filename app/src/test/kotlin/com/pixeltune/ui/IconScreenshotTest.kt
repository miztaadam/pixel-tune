package com.pixeltune.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.content.ContextCompat
import com.pixeltune.R
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the launcher icon foreground on its background. Runs only with -Pscreenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35])
class IconScreenshotTest {
    @Test
    fun capture() {
        assumeTrue(System.getProperty("pixeltune.screenshots") == "true")
        val drawable = ContextCompat.getDrawable(RuntimeEnvironment.getApplication(), R.drawable.ic_launcher_foreground)!!
        val bitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        drawable.setBounds(0, 0, 432, 432)
        drawable.draw(canvas)
        val dir = File("build/outputs/screenshots").apply { mkdirs() }
        File(dir, "icon.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
