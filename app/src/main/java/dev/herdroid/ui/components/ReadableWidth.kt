package dev.herdroid.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max

/** Lists stop growing here: wider rows are harder to scan on tablets, foldables and in landscape. */
internal val ReadableMaxWidth = 640.dp

/**
 * Side padding that centers a list's content at most [ReadableMaxWidth] wide in [available]
 * width, and never less than [minimum]. Padding instead of a narrower list keeps the whole
 * window scrollable.
 */
internal fun readableGutter(available: Dp, minimum: Dp = 16.dp): Dp =
    max(minimum, (available - ReadableMaxWidth) / 2)

/** Fills the space and hands [content] the side padding for a centered, readable list. */
@Composable
internal fun ReadableWidth(
    modifier: Modifier = Modifier.fillMaxSize(),
    minimum: Dp = 16.dp,
    content: @Composable (gutter: Dp) -> Unit,
) {
    BoxWithConstraints(modifier) { content(readableGutter(maxWidth, minimum)) }
}
