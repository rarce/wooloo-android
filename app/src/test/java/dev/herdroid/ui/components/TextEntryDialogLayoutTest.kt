package dev.herdroid.ui.components

import android.os.Looper
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.herdroid.WoolooMobileApp
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** How a [TextEntryDialog] lays out its buttons, apart from the dialogs that use it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = WoolooMobileApp::class, qualifiers = "w393dp-h851dp-port")
class TextEntryDialogLayoutTest {
    @get:Rule val compose = createComposeRule()

    private val density get() = RuntimeEnvironment.getApplication().resources.displayMetrics.density
    private val statusBar = 24

    private fun keyboard(heightDp: Int) {
        compose.runOnIdle {
            fun px(dp: Int) = (dp * density).toInt()
            ViewCompat.dispatchApplyWindowInsets(
                ShadowDialog.getLatestDialog().window!!.decorView,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, px(statusBar), 0, 0))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px(heightDp)))
                    .setVisible(WindowInsetsCompat.Type.ime(), heightDp > 0)
                    .build(),
            )
            shadowOf(Looper.getMainLooper()).idle()
        }
        compose.waitForIdle()
    }

    private fun show(confirm: @Composable () -> Unit, dismiss: @Composable () -> Unit = { TextButton({}) { Text("Cancel") } }) {
        compose.setContent {
            WoolooMobileTheme {
                TextEntryDialog("Long", onDismissRequest = {}, confirmButton = confirm, dismissButton = dismiss) {
                    // Far taller than the room above the keyboard: the content has to scroll.
                    repeat(40) { Text("Line $it") }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun SemanticsNode.scrolls() =
        generateSequence(parent) { it.parent }.any { it.config.getOrNull(SemanticsActions.ScrollBy) != null }

    @Test fun withRoomTheButtonsStayInViewWhileTheContentScrolls() {
        show(confirm = { TextButton({}) { Text("Save") } })
        keyboard(330)
        val save = compose.onNodeWithText("Save").assertIsDisplayed()
        val before = save.fetchSemanticsNode()
        assertFalse("the buttons scroll with the content", before.scrolls())
        val bottom = (before.positionOnScreen.y + before.size.height) / density
        assertTrue("$bottom is under the keyboard", bottom <= 851 - 330 + 1)
        // Bringing the end of the content up leaves the buttons where they were.
        compose.onNodeWithText("Line 39").performScrollTo()
        assertEquals(before.positionOnScreen.y, save.fetchSemanticsNode().positionOnScreen.y, 0.5f)
        assertTrue(compose.onNodeWithText("Line 0").fetchSemanticsNode().scrolls())
    }

    @Test fun crossingTheLimitKeepsTheButtonsAndTheirFocus() {
        val focus = FocusRequester()
        show(confirm = { Box(Modifier.size(48.dp).testTag("confirm").focusRequester(focus).focusable()) })
        keyboard(330)
        compose.runOnIdle { focus.requestFocus() }
        val pinnedId = compose.onNodeWithTag("confirm").assertIsFocused().fetchSemanticsNode().id
        assertFalse(compose.onNodeWithTag("confirm").fetchSemanticsNode().scrolls())
        // A keyboard this tall leaves no room for a field beside pinned buttons: everything scrolls together.
        keyboard(700)
        val scrolled = compose.onNodeWithTag("confirm").fetchSemanticsNode()
        assertTrue("the buttons should scroll along now", scrolled.scrolls())
        assertEquals("the button was rebuilt", pinnedId, scrolled.id)
        compose.onNodeWithTag("confirm").assertIsFocused()
        keyboard(330)
        assertEquals(pinnedId, compose.onNodeWithTag("confirm").assertIsFocused().fetchSemanticsNode().id)
    }

    @Test fun emptyButtonSlotsAreLaidOut() {
        show(confirm = {}, dismiss = {})
        compose.onNodeWithText("Long").assertIsDisplayed()
        keyboard(700)
        compose.onNodeWithText("Long").assertIsDisplayed()
        assertTrue(compose.onNodeWithText("Long").fetchSemanticsNode().config.contains(SemanticsProperties.Text))
    }
}
