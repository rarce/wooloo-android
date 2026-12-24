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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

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

    @Before @After fun notSeenWithKeys() { shownWithKeys = false }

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
    /** Both clocks: the composition's, and the real time of the main thread, which the wait follows. */
    private fun after(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(left, 16L)
            compose.mainClock.advanceTimeBy(step)
            ShadowLooper.idleMainLooper(step, java.util.concurrent.TimeUnit.MILLISECONDS)
            left -= step
        }
    }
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

    /** As on an emulator with keys, which shows the keyboard all the same. */
    @Test fun withKeysOnceSeenWithThem() {
        show(keys = Configuration.KEYBOARD_QWERTY)
        compose.runOnIdle { visible = true }
        focusOn("first")
        focusOn("button")
        compose.runOnIdle { visible = false }
        focusOn("second")
        after(KEYBOARD_WAIT_MS + KEYBOARD_PAUSE_MS + 200)
        assertEquals(listOf("hide", "show"), asked())
    }

    /** A first keyboard slower than the wait, as on a slow machine, still counts for the next one. */
    @Test fun withKeysSeenAfterTheWait() {
        show(keys = Configuration.KEYBOARD_QWERTY)
        focusOn("first")
        after(KEYBOARD_WAIT_MS + 100)
        compose.runOnIdle { visible = true }
        after(500)
        assertEquals("not asked again", emptyList<String>(), asked())
        focusOn("button")
        compose.runOnIdle { visible = false }
        focusOn("second")
        after(KEYBOARD_WAIT_MS + KEYBOARD_PAUSE_MS + 200)
        assertEquals(listOf("hide", "show"), asked())
    }

    @Test fun seenWithoutKeysDoesNotCountForKeys() {
        show()
        compose.runOnIdle { visible = true }
        focusOn("first")
        focusOn("button")
        compose.runOnIdle { visible = false }
        assertEquals(false, shownWithKeys)
    }

    /** A composition's clock can run slower than real time, as in a Compose test on a device. */
    @Test fun theWaitIsInRealTime() {
        show()
        focusOn("first")
        compose.mainClock.advanceTimeBy(20_000)
        assertEquals("not by the composition's clock", emptyList<String>(), asked())
        ShadowLooper.idleMainLooper(KEYBOARD_WAIT_MS + KEYBOARD_PAUSE_MS + 200, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(listOf("hide", "show"), asked())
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
