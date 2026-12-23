package dev.herdroid.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Fades whichever horizontal edge of a lazy row still has content beyond it, hinting that it scrolls. */
fun Modifier.fadingEdges(state: LazyListState, width: Dp = 32.dp): Modifier =
    horizontalFade(width, { state.canScrollBackward }, { state.canScrollForward })

/** Like the above, for a row scrolled with [state]. Goes before its `horizontalScroll`. */
fun Modifier.fadingEdges(state: ScrollState, width: Dp = 32.dp): Modifier =
    horizontalFade(width, { state.canScrollBackward }, { state.canScrollForward })

private fun Modifier.horizontalFade(width: Dp, before: () -> Boolean, after: () -> Boolean): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = width.toPx()
        if (before()) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = fade),
                blendMode = BlendMode.DstIn,
            )
        }
        if (after()) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - fade, endX = size.width),
                topLeft = Offset.Zero,
                blendMode = BlendMode.DstIn,
            )
        }
    }

/** Like [fadingEdges], for the top and bottom of a column scrolled with [state]. Goes before its `verticalScroll`. */
fun Modifier.verticalFadingEdges(state: ScrollState, height: Dp = 24.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = height.toPx()
        if (state.canScrollBackward) {
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = fade),
                blendMode = BlendMode.DstIn,
            )
        }
        if (state.canScrollForward) {
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - fade, endY = size.height),
                blendMode = BlendMode.DstIn,
            )
        }
    }
