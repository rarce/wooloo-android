package dev.herdroid.ui.components

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * A click that does what its button did when it was pressed, not when it is let go: an agent's prompt can
 * change under a finger, and the button would answer the new one. Put [modifier] before the `clickable`, or
 * on the component that has one, and call this as its `onClick`.
 *
 * TalkBack can click while a finger or a key is down. That does what the button does now, and the release
 * then does nothing: it would be a second action, on whatever the first one brought up.
 *
 * A press that begins while the button doesn't [accept][accepts] one does nothing, however late it ends. Nor does
 * a TalkBack click then. It is asked once for each, with how many milliseconds ago it began: a busy app gets to it late.
 */
@Stable
internal class PressedClick(internal var latest: () -> Unit, internal var accepts: (ago: Long) -> Boolean = { true }) : () -> Unit {
    /** [done]: it has had its action. */
    private class Press(val action: () -> Unit) { var releasing = false; var done = false }

    private var finger: Press? = null
    private var key: Press? = null

    /** For a press that began at [began] by the clock of input events, or just now. */
    private fun action(began: Long? = null): () -> Unit {
        return if (accepts(began?.let(::millisSinceInput) ?: 0)) latest else ({})
    }

    val modifier: Modifier = Modifier
        .onFocusChanged { if (!it.hasFocus) key = null }
        .onPreviewKeyEvent {
            if (it.key in ClickKeys) when {
                it.type == KeyEventType.KeyUp -> key?.releasing = true
                it.nativeKeyEvent.repeatCount == 0 -> key = Press(action(it.nativeKeyEvent.eventTime))
                // Held since before the button had the focus.
                key == null -> key = Press {}
            }
            false
        }
        // A release that clicked doesn't get here.
        .onKeyEvent { if (it.key in ClickKeys && it.type == KeyEventType.KeyUp) key = null; false }
        .pointerInput(this) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val press = Press(action(down.uptimeMillis))
                finger = press
                try {
                    // The click comes with the finger's release, between these two passes of it.
                    while (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) Unit
                    press.releasing = true
                    awaitPointerEvent(PointerEventPass.Final)
                } finally {
                    finger = null
                }
            }
        }

    override fun invoke() {
        val released = finger?.takeIf { it.releasing } ?: key?.takeIf { it.releasing }
        // Without a release, as from TalkBack, it is what the button does now.
        val press = released ?: finger ?: key
        if (key?.releasing == true) key = null
        if (press?.done == true) return
        press?.done = true
        (released?.action ?: action())()
    }
}

/** How long ago an input event of [eventTime] was, for an app that gets to it late. */
internal fun millisSinceInput(eventTime: Long): Long =
    // Android gives up on an app that takes longer: then it is another clock, as in Compose's tests.
    (SystemClock.uptimeMillis() - eventTime).takeIf { it in 0..LONGEST_INPUT_DELAY_MILLIS } ?: 0

private const val LONGEST_INPUT_DELAY_MILLIS = 5_000L

private val ClickKeys = setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar)

/** [onClick], the button's own as last composed, as a [PressedClick] for the presses it [accepts]. */
@Composable
internal fun rememberPressedClick(accepts: (ago: Long) -> Boolean = { true }, onClick: () -> Unit): PressedClick {
    val click = remember { PressedClick(onClick, accepts) }
    SideEffect { click.latest = onClick; click.accepts = accepts }
    return click
}
