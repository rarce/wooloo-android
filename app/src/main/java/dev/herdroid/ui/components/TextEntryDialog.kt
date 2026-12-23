package dev.herdroid.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.first

/**
 * An AlertDialog to type in: what doesn't fit above the keyboard scrolls. Material's own one keeps its height when the
 * keyboard opens, and Android slides it up only as far as the focused field, which leaves the buttons underneath.
 *
 * Its window fills the screen and it makes room for the keyboard itself: a window that only wraps the dialog can be
 * asked to shrink instead, but on Android 16 its content isn't laid out again when it already took the full height.
 *
 * The buttons stay in view below the content. Where that would leave no room for a field (a phone on its side with the
 * keyboard open), the title, the content and the buttons all scroll together.
 */
@Composable
fun TextEntryDialog(
    title: String,
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dismiss by rememberUpdatedState(onDismissRequest)
    // As wide as Android makes an AlertDialog.
    val maxWidth = if (LocalConfiguration.current.smallestScreenWidthDp >= 600) 560.dp else 320.dp
    Dialog(onDismissRequest, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            // No tap lands outside a window this size, so the one beside the dialog is told apart here.
            Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { dismiss() } }
                .safeDrawingPadding().padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.widthIn(max = maxWidth).fillMaxWidth().semantics { paneTitle = title }
                    .pointerInput(Unit) { detectTapGestures {} },
                shape = AlertDialogDefaults.shape,
                color = AlertDialogDefaults.containerColor,
                tonalElevation = AlertDialogDefaults.TonalElevation,
            ) {
                BoxWithConstraints(Modifier.padding(horizontal = 24.dp)) {
                    // The margins, the buttons and one field with its label. Scaled in proportion to the text, not as sp:
                    // Android scales large text less than that, but large text also stacks the buttons, and a smaller
                    // limit left less room than a field between them and the title.
                    val pinned = maxHeight >= 168.dp + 64.dp * LocalDensity.current.fontScale
                    // Scrolled along when room is that short, so that it isn't spent on margins.
                    val margins = Modifier.padding(vertical = 24.dp)
                    // Whenever the room changes, once: scrolling away afterwards is left alone.
                    val field = remember { FocusedField() }
                    LaunchedEffect(maxWidth, maxHeight) {
                        withFrameNanos {} // once laid out in it
                        field.show()
                    }
                    // Crossing that limit moves the buttons to another parent: a press or key focus on one is lost
                    // then. Keeping them the same nodes meant changing which column scrolls, which left the field being
                    // typed in out of view.
                    Column(if (pinned) margins else Modifier) {
                        Column(
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                                .then(if (pinned) Modifier else margins).then(field.modifier),
                        ) {
                            CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                                Text(title, Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.headlineSmall)
                            }
                            CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                                ProvideTextStyle(MaterialTheme.typography.bodyMedium) { content() }
                            }
                            if (!pinned) DialogButtons(confirmButton, dismissButton)
                        }
                        if (pinned) DialogButtons(confirmButton, dismissButton)
                    }
                }
            }
        }
    }
}

/**
 * For the column of a dialog's fields: focuses [focus] once the dialog's window has focus, so that its keyboard opens
 * by itself, unless a field in the column was chosen before then.
 *
 * Focused before (as soon as the dialog was composed), the field's request for the keyboard was sometimes dropped:
 * it kept focus with no keyboard until tapped. Likely, though not proven, because Android was still serving the window
 * under the dialog when the request came.
 */
@Composable
internal fun rememberFocusOnceWindowFocused(focus: FocusRequester): Modifier {
    val window = LocalWindowInfo.current
    var chosen by remember { mutableStateOf(false) }
    LaunchedEffect(focus, window) {
        snapshotFlow { window.isWindowFocused }.first { it }
        if (!chosen) focus.requestFocus()
    }
    return remember { Modifier.onFocusChanged { chosen = chosen || it.hasFocus } }
}

/**
 * The field focused in a dialog's content, to bring back into view when the room changes: the keyboard opening, a
 * rotation. Scrolling alone left it under the keyboard when the room shrank on a small screen; likely because it keeps
 * a focused child in view only when that was wholly in view before, and a smaller room had already cut this one.
 */
private class FocusedField {
    private var content: LayoutCoordinates? = null
    private var focused: LayoutCoordinates? = null
    private val requester = BringIntoViewRequester()

    @OptIn(ExperimentalFoundationApi::class)
    val modifier = Modifier.onPlaced { content = it }.onFocusedBoundsChanged { focused = it }
        .bringIntoViewRequester(requester)

    suspend fun show() {
        val content = content?.takeIf { it.isAttached } ?: return
        val focused = focused?.takeIf { it.isAttached } ?: return
        requester.bringIntoView(content.localBoundingBoxOf(focused))
    }
}

/** Side by side at the end, or one above the other when they don't fit, the confirming one first: as in an AlertDialog. */
@Composable
private fun DialogButtons(confirm: @Composable () -> Unit, dismiss: @Composable () -> Unit) {
    Layout(
        content = { dismiss(); confirm() },
        modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
    ) { measurables, constraints ->
        val buttons = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        if (buttons.isEmpty()) return@Layout layout(constraints.maxWidth, 0) {}
        val gap = 8.dp.roundToPx()
        val rowWidth = buttons.sumOf { it.width } + gap * (buttons.size - 1)
        if (rowWidth <= constraints.maxWidth) {
            val height = buttons.maxOf { it.height }
            layout(constraints.maxWidth, height) {
                var x = constraints.maxWidth - rowWidth
                buttons.forEach { it.placeRelative(x, (height - it.height) / 2); x += it.width + gap }
            }
        } else {
            val between = 12.dp.roundToPx()
            layout(constraints.maxWidth, buttons.sumOf { it.height } + between * (buttons.size - 1)) {
                var y = 0
                buttons.asReversed().forEach { it.placeRelative(constraints.maxWidth - it.width, y); y += it.height + between }
            }
        }
    }
}
