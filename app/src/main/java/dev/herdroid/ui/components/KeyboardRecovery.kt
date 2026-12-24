package dev.herdroid.ui.components

import android.content.res.Configuration
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Asks once more for a keyboard that a text field in [content] asked for and never came.
 *
 * Now and then Android 16 leaves that request waiting for good, mostly right after a dialog and its keyboard
 * went away: the field has the focus and no keyboard, not even on a tap. Hiding it, though it isn't there,
 * and asking again brings it.
 *
 * A field asks when it starts taking text, so this is once each time, and over when it stops. A keyboard that
 * was seen since is never asked for again: the user closed it. Nor before Android 11, which can't tell whether
 * it is there. With keys attached, only once this process has seen it on the screen with them, during the wait or
 * after it while the field takes text: otherwise it may be turned off on purpose. Android's own setting for that
 * doesn't tell: an emulator with keys read 0 there and showed the keyboard all the same.
 *
 * The wait is in real time, on the main thread: in a Compose test the composition's clock runs slower than that.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun RecoverLostKeyboard(content: @Composable () -> Unit) {
    val view = LocalView.current
    RecoverLostKeyboard(
        // Not by its size: a floating keyboard takes none of the window.
        visible = {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) null
            else ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime())
        },
        content = content,
    )
}

/** [visible]: whether the keyboard is on the screen, or on its way in; null when it can't be told. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun RecoverLostKeyboard(visible: () -> Boolean?, content: @Composable () -> Unit) {
    val keyboard by rememberUpdatedState(LocalSoftwareKeyboardController.current)
    val window by rememberUpdatedState(LocalWindowInfo.current)
    val keys by rememberUpdatedState(LocalConfiguration.current.keyboard != Configuration.KEYBOARD_NOKEYS)
    val seen by rememberUpdatedState(visible)
    suspend fun askAgainIfLost() {
        repeat((KEYBOARD_WAIT_MS / KEYBOARD_POLL_MS).toInt()) {
            val now = seen()
            if (now == true && keys) shownWithKeys = true
            if (now != false) return
            delay(KEYBOARD_POLL_MS)
        }
        if (seen() != false || (keys && !shownWithKeys) || !window.isWindowFocused) return
        Log.w("Keyboard", "It never came: asking again")
        keyboard?.hide()
        // At once, it stayed away in one of the cases seen.
        delay(KEYBOARD_PAUSE_MS)
        if (window.isWindowFocused) keyboard?.show()
    }
    val interceptor = remember {
        PlatformTextInputInterceptor { request, next ->
            coroutineScope {
                launch(Dispatchers.Main) {
                    askAgainIfLost()
                    // Watching on, without asking again, so that a first keyboard slower than the wait counts too.
                    while (keys && !shownWithKeys) {
                        if (seen() == true) shownWithKeys = true else delay(KEYBOARD_WATCH_MS)
                    }
                }
                next.startInputMethod(request)
            }
        }
    }
    InterceptPlatformTextInput(interceptor, content)
}

/** Whether this process has seen the keyboard on the screen while keys were attached. */
@Volatile internal var shownWithKeys = false

/**
 * Opening it took some 350 ms on an emulator and at most 1.8 s in 739 times; with the emulator held up at
 * random, up to 3.8 s. Asking again for one that is only slow did no harm: it opened once, with the text whole.
 */
internal const val KEYBOARD_WAIT_MS = 2_500L
private const val KEYBOARD_POLL_MS = 50L
private const val KEYBOARD_WATCH_MS = 250L
internal const val KEYBOARD_PAUSE_MS = 300L
