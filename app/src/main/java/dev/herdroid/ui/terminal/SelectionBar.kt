package dev.herdroid.ui.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.herdroid.terminal.SelectionPlace
import kotlin.math.roundToInt

/** Where the bar goes: its top left, in the terminal's pixels. */
internal data class BarSpot(val x: Float, val y: Float)

/**
 * Where a [bar] of that size goes for a selection at [place], in a [width] wide terminal, [gap] clear of it: above
 * it if there is room, else below it, else, over the selection as it fills the view, in the top corner away from
 * its end. Always in view, so a held screen always shows it, even with the selection moved out of view.
 */
internal fun selectionBarSpot(place: SelectionPlace, bar: IntSize, width: Float, gap: Float): BarSpot {
    val top = place.visibleTop
    val bottom = place.visibleBottom
    val centered = ((width - bar.width) / 2).coerceAtLeast(0f)
    val highest = (bottom - bar.height).coerceAtLeast(top)
    val above = place.top - gap - bar.height
    val below = place.bottom + gap
    return when {
        // Out of view, above or below: at that edge.
        place.bottom < top -> BarSpot(centered, top)
        place.top > bottom -> BarSpot(centered, highest)
        above >= top -> BarSpot(centered, above)
        below + bar.height <= bottom -> BarSpot(centered, below)
        else -> BarSpot(if (place.endX > width / 2) gap else (width - bar.width - gap).coerceAtLeast(0f), minOf(top + gap, highest))
    }
}

/** Copy and More, for the text selected on the terminal, placed by [selectionBarSpot]. */
@Composable
internal fun SelectionBar(place: SelectionPlace, onCopy: () -> Unit, onMore: () -> Unit) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var width by remember { mutableStateOf(0) }
    val gap = with(LocalDensity.current) { 8.dp.toPx() }
    Box(Modifier.fillMaxSize().onSizeChanged { width = it.width }) {
        val spot = selectionBarSpot(place, size, width.toFloat(), gap)
        Surface(
            modifier = Modifier
                .offset { IntOffset(spot.x.roundToInt(), spot.y.roundToInt()) }
                .onSizeChanged { size = it },
            shape = MaterialTheme.shapes.medium,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
        ) {
            Row(Modifier.padding(horizontal = 4.dp)) {
                TextButton(onClick = onCopy, modifier = Modifier.semantics { contentDescription = "Copy selected text" }) {
                    Text("Copy")
                }
                TextButton(onClick = onMore, modifier = Modifier.semantics { contentDescription = "More copy options" }) {
                    Text("More")
                }
            }
        }
    }
}
