package com.pixeltune.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** From this width there's room for two columns side by side: most tablets held sideways. */
val WideFrom = 840.dp

/** One column gets no wider than this, so lines stay easy to read on a tablet held upright. */
val OneColumnWidth = 640.dp

/** Two columns together get no wider than this on the largest screens. */
val TwoColumnWidth = 1120.dp

/** Whether the screen is showing two columns. */
val LocalWide = staticCompositionLocalOf { false }

/**
 * One column on a phone: [first], [second], then [last]. On a wide screen, [first] and [last] go on
 * the left and [second] on the right. The parts are always composed in the same place, so what's
 * typed or opened in them is kept when a tablet is turned round.
 */
@Composable
fun Panes(first: @Composable () -> Unit, second: @Composable () -> Unit, last: @Composable () -> Unit = {}) {
    val wide = LocalWide.current
    Layout(
        content = {
            Pane(first)
            Pane(second)
            Pane(last)
        },
        modifier = Modifier.fillMaxWidth()
    ) { parts, constraints ->
        val down = 12.dp.roundToPx()
        val across = 16.dp.roundToPx()
        val width = constraints.maxWidth
        val pane = if (wide) (width - across) / 2 else width
        val (a, b, c) = parts.map { it.measure(Constraints.fixedWidth(pane)) }
        // An empty part takes no gap either.
        fun after(y: Int, height: Int) = if (height == 0) y else y + height + down
        val belowFirst = after(0, a.height)
        val lastTop = if (wide) belowFirst else after(belowFirst, b.height)
        val height = maxOf(
            a.height,
            if (b.height == 0) 0 else (if (wide) 0 else belowFirst) + b.height,
            if (c.height == 0) 0 else lastTop + c.height
        )
        layout(width, height) {
            a.placeRelative(0, 0)
            b.placeRelative(if (wide) pane + across else 0, if (wide) 0 else belowFirst)
            c.placeRelative(0, lastTop)
        }
    }
}

@Composable
private fun Pane(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}
