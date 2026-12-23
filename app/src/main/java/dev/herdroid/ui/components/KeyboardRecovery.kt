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
 * was seen since is never asked for again: the user closed it. Nor is one that may be absent on purpose, with
 * keys attached, nor before Android 11, which can't tell whether it is there.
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
    val interceptor = remember {
        PlatformTextInputInterceptor { request, next ->
            coroutineScope {
                launch {
                    repeat((KEYBOARD_WAIT_MS / KEYBOARD_POLL_MS).toInt()) {
                        if (seen() != false) return@launch
                        delay(KEYBOARD_POLL_MS)
                    }
                    if (seen() != false || keys || !window.isWindowFocused) return@launch
                    Log.w("Keyboard", "It never came: asking again")
                    keyboard?.hide()
                    // At once, it stayed away in one of the cases seen.
                    delay(KEYBOARD_PAUSE_MS)
                    if (window.isWindowFocused) keyboard?.show()
                }
                next.startInputMethod(request)
            }
        }
    }
    InterceptPlatformTextInput(interceptor, content)
}

/**
 * Opening it took some 350 ms on an emulator and at most 1.8 s in 739 times; with the emulator held up at
 * random, up to 3.8 s. Asking again for one that is only slow did no harm: it opened once, with the text whole.
 */
internal const val KEYBOARD_WAIT_MS = 2_500L
private const val KEYBOARD_POLL_MS = 50L
internal const val KEYBOARD_PAUSE_MS = 300L
