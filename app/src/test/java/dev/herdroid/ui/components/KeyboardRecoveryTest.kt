package dev.herdroid.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When a field's keyboard is asked for again, and above all when it isn't. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class KeyboardRecoveryTest {
    @get:Rule val compose = createComposeRule()
    private val asked = mutableListOf<String>()
    private var visible: Boolean? = false
    private var windowFocused by mutableStateOf(true)
    private var first by mutableStateOf(TextFieldValue("some text", TextRange(2, 6)))
    private var second by mutableStateOf(TextFieldValue(""))

    private fun show(keys: Int = Configuration.KEYBOARD_NOKEYS) {
        compose.mainClock.autoAdvance = false
        val keyboard = object : SoftwareKeyboardController {
            override fun show() { asked += "show" }
            override fun hide() { asked += "hide" }
        }
        val window = object : WindowInfo { override val isWindowFocused get() = windowFocused }
        compose.setContent {
            val configuration = Configuration(LocalConfiguration.current).also { it.keyboard = keys }
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard, LocalWindowInfo provides window,
                LocalConfiguration provides configuration) {
                RecoverLostKeyboard(visible = { visible }) {
                    Column {
                        BasicTextField(first, { first = it }, Modifier.testTag("first"))
                        BasicTextField(second, { second = it }, Modifier.testTag("second"))
                        Box(Modifier.testTag("button").size(20.dp).focusable())
                    }
                }
            }
        }
    }

    private fun focusOn(tag: String) { compose.onNodeWithTag(tag).requestFocus(); after(100) }
    private fun after(ms: Long) = compose.mainClock.advanceTimeBy(ms)
    /** What was asked since the last call. */
    private fun asked() = compose.runOnIdle { asked.toList().also { asked.clear() } }

    @Test fun aKeyboardThatNeverCameIsAskedForAgainOnce() {
        show()
        focusOn("first")
        after(KEYBOARD_WAIT_MS - 300)
        assertEquals("not yet", emptyList<String>(), asked())
        after(400)
        assertEquals(listOf("hide"), asked())
        after(KEYBOARD_PAUSE_MS)
        assertEquals(listOf("show"), asked())
        after(20_000)
        assertEquals("once", emptyList<String>(), asked())
        compose.onNodeWithTag("first").assertIsFocused()
        compose.runOnIdle { assertEquals(TextFieldValue("some text", TextRange(2, 6)), first) }
        // The next field asks for its own.
        focusOn("second")
        after(KEYBOARD_WAIT_MS + KEYBOARD_PAUSE_MS + 200)
        assertEquals(listOf("hide", "show"), asked())
    }

    @Test fun oneThatCameLateOrWasClosedIsLeftAlone() {
        show()
        focusOn("first")
        after(1_800)
        compose.runOnIdle { visible = true }
        after(200)
        // Closed by the user, also before the wait is over.
        compose.runOnIdle { visible = false }
        after(20_000)
        assertEquals(emptyList<String>(), asked())
    }

    @Test fun oneThatWasOpenAlreadyIsLeftAlone() {
        visible = true
        show()
        focusOn("first")
        focusOn("second")
        compose.runOnIdle { visible = false }
        after(20_000)
        assertEquals(emptyList<String>(), asked())
    }

    @Test fun nothingWhenItCannotBeTold() {
        visible = null
        show()
        focusOn("first")
        after(20_000)
        assertEquals(emptyList<String>(), asked())
    }

    @Test fun nothingWithKeysAttached() {
        show(keys = Configuration.KEYBOARD_QWERTY)
        focusOn("first")
        after(20_000)
        assertEquals(emptyList<String>(), asked())
    }

    @Test fun nothingOnceTheFieldLostTheFocus() {
        show()
        focusOn("first")
        after(1_000)
        focusOn("button")
        compose.onNodeWithTag("button").assertIsFocused()
        after(20_000)
        assertEquals(emptyList<String>(), asked())
    }

    @Test fun nothingUnderADialog() {
        show()
        focusOn("first")
        after(1_000)
        compose.runOnIdle { windowFocused = false }
        after(20_000)
        assertEquals(emptyList<String>(), asked())
    }

    @Test fun nothingWithoutAField() {
        show()
        after(20_000)
        assertEquals(emptyList<String>(), asked())
    }
}
