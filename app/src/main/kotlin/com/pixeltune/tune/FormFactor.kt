package com.pixeltune.tune

import java.util.Locale
import kotlin.math.min

/** Whether a device is a phone or a tablet, for the words and menu names aTuneup uses. */
enum class FormFactor(val noun: String) {
    PHONE("phone"),
    TABLET("tablet");

    companion object {
        /** Android's own line between phones and tablets: the screen's shorter side, in dp. */
        private const val TABLET_WIDTH_DP = 600

        /**
         * [traits] is ro.build.characteristics, which most tablets set to "tablet"; the rest are
         * told by the size of their screen. A folding phone can be that wide too, but has a hinge.
         */
        fun detect(traits: String, widthPx: Int, heightPx: Int, densityDpi: Int, hinge: Boolean): FormFactor = when {
            hinge -> PHONE
            traits.split(',').any { it.trim().equals("tablet", ignoreCase = true) } -> TABLET
            densityDpi > 0 && min(widthPx, heightPx) * 160 / densityDpi >= TABLET_WIDTH_DP -> TABLET
            else -> PHONE
        }

        private val TABLET_NAME = Regex("\\b(tablet|tab|pad|matepad|mediapad|fire|kf[a-z]{3,}|sm-[tx]\\d{3}\\w*)\\b")

        /** A guess from a name like "Xiaomi Pad 6", before connecting. Null when the name doesn't say. */
        fun guess(maker: String, name: String): FormFactor? {
            val text = "$maker $name".lowercase(Locale.ROOT)
            return if ("amazon" in text || TABLET_NAME.containsMatchIn(text)) TABLET else null
        }
    }
}
