package dev.herdroid.ui.components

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
 * TalkBack can click while a finger is down. That does what the button does now, and the finger's release
 * then does nothing: it would be a second action, on whatever the first one brought up.
 */
@Stable
internal class PressedClick(internal var latest: () -> Unit) : () -> Unit {
    private class Press(val action: () -> Unit) { var releasing = false }

    private var finger: Press? = null
    private var key: Press? = null
    /** The finger down now has had its action. */
    private var spent = false

    val modifier: Modifier = Modifier
        .onFocusChanged { if (!it.hasFocus) key = null }
        .onPreviewKeyEvent {
            if (it.key in ClickKeys) when {
                it.type == KeyEventType.KeyUp -> key?.releasing = true
                it.nativeKeyEvent.repeatCount == 0 -> key = Press(latest)
            }
            false
        }
        // A release that clicked doesn't get here.
        .onKeyEvent { if (it.key in ClickKeys && it.type == KeyEventType.KeyUp) key = null; false }
        .pointerInput(this) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val press = Press(latest)
                finger = press
                spent = false
                try {
                    // The click comes with the finger's release, between these two passes of it.
                    while (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) Unit
                    press.releasing = true
                    awaitPointerEvent(PointerEventPass.Final)
                } finally {
                    finger = null
                    spent = false
                }
            }
        }

    override fun invoke() {
        val finger = finger
        val key = key?.takeIf { it.releasing }
        when {
            finger?.releasing == true -> if (spent) return else finger.action()
            key != null -> { this.key = null; key.action() }
            // Without a release, as from TalkBack, it is what the button does now.
            finger == null || !spent -> latest()
        }
        spent = finger != null
    }
}

private val ClickKeys = setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar)

/** [onClick], the button's own as last composed, as a [PressedClick]. */
@Composable
internal fun rememberPressedClick(onClick: () -> Unit): PressedClick {
    val click = remember { PressedClick(onClick) }
    SideEffect { click.latest = onClick }
    return click
}
