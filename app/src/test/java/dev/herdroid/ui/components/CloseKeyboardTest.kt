package dev.herdroid.ui.components

import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController
import org.junit.Assert.assertEquals
import org.junit.Test

/** How a sheet that waits for the keyboard closes it, on either side of Android 9. */
class CloseKeyboardTest {
    private val calls = mutableListOf<String>()
    private val focus = object : FocusManager {
        override fun clearFocus(force: Boolean) { calls += "clearFocus" }
        override fun moveFocus(focusDirection: FocusDirection) = false
    }
    private val keyboard = object : SoftwareKeyboardController {
        override fun show() { calls += "show" }
        override fun hide() { calls += "hide" }
    }

    @Test fun itTakesTheFocusAndClosesTheKeyboard() {
        closeKeyboard(focus, keyboard, sdk = 36)
        assertEquals(listOf("clearFocus", "hide"), calls)
    }

    @Test fun fromAndroid9On() {
        closeKeyboard(focus, keyboard, sdk = 28)
        assertEquals(listOf("clearFocus", "hide"), calls)
    }

    /** There a cleared focus goes back to the first field, which raises the keyboard again. */
    @Test fun beforeAndroid9ItOnlyClosesTheKeyboard() {
        closeKeyboard(focus, keyboard, sdk = 27)
        assertEquals(listOf("hide"), calls)
        calls.clear()
        closeKeyboard(focus, keyboard, sdk = 26)
        assertEquals(listOf("hide"), calls)
    }
}
