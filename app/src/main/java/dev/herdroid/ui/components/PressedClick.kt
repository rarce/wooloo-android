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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * A click that does what its button did when it was pressed, not when it is let go: an agent's prompt can
 * change under a finger, and the button would answer the new one. Put [modifier] before the `clickable`, or
 * on the component that has one, and call this as its `onClick`.
 */
@Stable
internal class PressedClick(internal var latest: () -> Unit) : () -> Unit {
    private var pressed: (() -> Unit)? = null

    val modifier: Modifier = Modifier
        .onFocusChanged { if (!it.hasFocus) pressed = null }
        .onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key in ClickKeys && it.nativeKeyEvent.repeatCount == 0) pressed = latest
            false
        }
        .pointerInput(this) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pressed = latest
                try {
                    // The click comes with the finger's release, before this pass of it.
                    while (awaitPointerEvent(PointerEventPass.Final).changes.any { it.pressed }) Unit
                } finally {
                    pressed = null
                }
            }
        }

    override fun invoke() {
        // Without a press, as from TalkBack, it is what the button does now.
        val action = pressed ?: latest
        pressed = null
        action()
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
