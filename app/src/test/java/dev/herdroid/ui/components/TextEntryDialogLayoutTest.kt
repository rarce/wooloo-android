package dev.herdroid.ui.components

import android.os.Looper
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.UserPrompt
import dev.herdroid.ui.hosts.ImportKeyForm
import kotlinx.coroutines.CompletableDeferred
import org.junit.rules.TemporaryFolder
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
    @get:Rule val temporary = TemporaryFolder()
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

    /** [dialog] on a screen of [width]×[height] dp, its field [label] focused before the keyboard opens. */
    private fun focusIn(width: Int, height: Int, font: Float, label: String, dialog: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers("w${width}dp-h${height}dp-" + if (width > height) "land" else "port")
        RuntimeEnvironment.setFontScale(font)
        compose.setContent { WoolooMobileTheme { dialog() } }
        compose.waitForIdle()
        keyboard(0)
        compose.onNode(hasSetTextAction() and hasText(label)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** Import key, its Passphrase focused. */
    private fun passphrase(width: Int, height: Int, font: Float) =
        focusIn(width, height, font, "Passphrase (if any)") { ImportKeyForm(onDismiss = {}) { _, _, _ -> } }

    private fun password(width: Int, height: Int, font: Float) {
        val connection = unstartedConnection(temporary.newFolder())
        val prompt = UserPrompt.Password("test@dev.example.test", CompletableDeferred())
        focusIn(width, height, font, "Password") { ConnectionPrompts(connection, prompt) }
    }

    /** The focused field lies whole between the status bar and a keyboard [keyboardDp] tall, on a screen [height] dp tall. */
    private fun assertFocusedFieldShown(height: Int, keyboardDp: Int, what: String) {
        val node = compose.onNode(hasSetTextAction() and isFocused()).fetchSemanticsNode()
        val top = node.positionOnScreen.y / density
        val bottom = top + node.size.height / density
        assertTrue("$what: $top..$bottom isn't between $statusBar and ${height - keyboardDp}",
            top >= statusBar - 1 && bottom <= height - keyboardDp + 1)
        assertEquals("$what: cut", node.size.height.toFloat(), node.boundsInRoot.height, 1.5f)
    }

    private fun typeAndCheck(height: Int, keyboardDp: Int, what: String) {
        assertFocusedFieldShown(height, keyboardDp, "$what, keyboard open")
        compose.onNode(hasSetTextAction() and isFocused()).performTextInput("ab")
        compose.waitForIdle()
        assertFocusedFieldShown(height, keyboardDp, "$what, after typing")
    }

    // The keyboard crosses the limit for pinning the buttons: the field being typed in stays in view.
    private fun opensStepByStep(font: Float) {
        passphrase(851, 393, font)
        for (dp in 20..200 step 20) keyboard(dp)
        typeAndCheck(393, 200, "landscape, text $font, animated")
    }

    private fun opensAtOnce(font: Float) {
        passphrase(851, 393, font)
        keyboard(200)
        typeAndCheck(393, 200, "landscape, text $font, one step")
    }

    @Test fun theFocusedFieldStaysInViewAsTheKeyboardOpensStepByStep() = opensStepByStep(1f)
    @Test fun theFocusedFieldStaysInViewAsTheKeyboardOpensStepByStepWithLargerText() = opensStepByStep(1.3f)
    @Test fun theFocusedFieldStaysInViewAsTheKeyboardOpensAtOnce() = opensAtOnce(1f)
    @Test fun theFocusedFieldStaysInViewAsTheKeyboardOpensAtOnceWithLargerText() = opensAtOnce(1.3f)

    @Test fun theFocusedFieldStaysInViewWithLargeTextAndATallKeyboard() {
        passphrase(393, 851, 2f)
        keyboard(600)
        typeAndCheck(851, 600, "portrait, text 2.0")
    }

    // A small phone with large text: the room shrinks a long way without crossing the limit for pinning the buttons.
    @Test fun onASmallScreenThePassphraseStaysInViewStepByStep() {
        passphrase(320, 568, 2f)
        for (dp in 20..300 step 20) keyboard(dp)
        typeAndCheck(568, 300, "Import key, small screen, animated")
    }

    @Test fun onASmallScreenThePassphraseStaysInViewAtOnce() {
        passphrase(320, 568, 2f)
        keyboard(300)
        typeAndCheck(568, 300, "Import key, small screen, one step")
    }

    @Test fun onASmallScreenThePasswordStaysInViewStepByStep() {
        password(320, 568, 2f)
        for (dp in 20..300 step 20) keyboard(dp)
        typeAndCheck(568, 300, "Password, small screen, animated")
    }

    @Test fun onASmallScreenThePasswordStaysInViewAtOnce() {
        password(320, 568, 2f)
        keyboard(300)
        typeAndCheck(568, 300, "Password, small screen, one step")
    }

    @Test fun scrollingAwayFromTheFocusedFieldIsLeftAlone() {
        passphrase(320, 568, 2f)
        keyboard(300)
        assertFocusedFieldShown(568, 300, "before scrolling away")
        val field = compose.onNode(hasSetTextAction() and isFocused())
        val scroller = generateSequence(field.fetchSemanticsNode().parent) { it.parent }
            .first { it.config.getOrNull(SemanticsActions.ScrollBy) != null }
        // Back up to the title, by hand.
        compose.runOnIdle { scroller.config[SemanticsActions.ScrollBy].action!!(0f, -10_000f) }
        compose.waitForIdle()
        val top = { compose.onNodeWithText("Import private key").fetchSemanticsNode().positionOnScreen.y }
        val scrolledTo = top()
        repeat(10) { compose.mainClock.advanceTimeByFrame() }
        compose.waitForIdle()
        assertEquals("the dialog scrolled back to the field", scrolledTo, top(), 0.5f)
        assertEquals("the field should stay out of view", 0f,
            field.fetchSemanticsNode().boundsInRoot.height, 0.5f)
    }

    @Test fun emptyButtonSlotsAreLaidOut() {
        show(confirm = {}, dismiss = {})
        compose.onNodeWithText("Long").assertIsDisplayed()
        keyboard(700)
        compose.onNodeWithText("Long").assertIsDisplayed()
        assertTrue(compose.onNodeWithText("Long").fetchSemanticsNode().config.contains(SemanticsProperties.Text))
    }
}
