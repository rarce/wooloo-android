package dev.herdroid.ui.components

import android.os.Build
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens [state]'s sheet the rest of the way if it stopped short. Material (1.3.2) loses a new height that comes in the
 * frame in which its opening animation ends: too late for the animation, too early to move the sheet without it. The
 * sheet then stayed as low as its content had grown, with its end off the screen. It never counts as open then, which
 * tells it from one that is being dragged. It is shown as Material would have: half open when its state allows that
 * and it is taller than half the screen, all the way otherwise.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FinishOpening(state: SheetState) {
    LaunchedEffect(state) {
        snapshotFlow {
            if (state.currentValue == SheetValue.Hidden && state.targetValue != SheetValue.Hidden) state.requireOffset() else null
        }.collectLatest { offset ->
            if (offset == null) return@collectLatest
            // While it moves, this starts over: not what then moves it.
            delay(STOPPED_MS)
            this@LaunchedEffect.launch { state.show() }
        }
    }
}

private const val STOPPED_MS = 100L

/**
 * An action that runs [open] once the keyboard is down, closing it first ([hide]) if it is up. A sheet whose opening
 * meets the keyboard closing could be left off the screen with its window still in the way (Material 1.3.2), or sized
 * for a keyboard that had gone. Without a keyboard on the screen it opens at once; if the keyboard is still there after
 * [KEYBOARD_GONE_MS], it opens anyway. Calls during the wait open it once, and leaving the composition opens nothing.
 */
@Composable
internal fun rememberOpenWithoutKeyboard(hide: (() -> Unit)? = null, open: () -> Unit): KeyboardWait {
    val keyboardDown by rememberUpdatedState(WindowInsets.ime.getBottom(LocalDensity.current) == 0)
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val hiding by rememberUpdatedState(hide ?: { closeKeyboard(focus, keyboard) })
    val opening by rememberUpdatedState(open)
    val wait = remember { KeyboardWait() }
    if (wait.waiting) {
        LaunchedEffect(Unit) {
            withTimeoutOrNull(KEYBOARD_GONE_MS) { snapshotFlow { keyboardDown }.first { it } }
            wait.waiting = false
            opening()
        }
    }
    wait.start = {
        when {
            wait.waiting -> Unit
            keyboardDown -> opening()
            else -> {
                hiding()
                wait.waiting = true
            }
        }
    }
    return wait
}

/** See [rememberOpenWithoutKeyboard]: calling it opens, and [waiting] is true while it waits for the keyboard. */
/**
 * Closes the keyboard, and takes the focus from its field so that the field doesn't raise it again. Not before Android
 * 9: a cleared focus goes back to the first field there, which raises the keyboard again.
 */
internal fun closeKeyboard(focus: FocusManager, keyboard: SoftwareKeyboardController?, sdk: Int = Build.VERSION.SDK_INT) {
    if (sdk >= Build.VERSION_CODES.P) focus.clearFocus()
    keyboard?.hide()
}

@Stable
internal class KeyboardWait : () -> Unit {
    var waiting by mutableStateOf(false)
        internal set
    internal var start: () -> Unit = {}
    override fun invoke() = start()
}

internal const val KEYBOARD_GONE_MS = 600L
