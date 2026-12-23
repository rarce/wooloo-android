package dev.herdroid.ui.components

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.PasswordAnswer
import dev.herdroid.connection.UserPrompt
import dev.herdroid.ui.hosts.GenerateKeyForm
import dev.herdroid.ui.hosts.ImportKeyForm
import dev.herdroid.ui.hosts.waitUntilMain
import dev.herdroid.ui.session.NewSpaceDialog
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.CopyOnWriteArrayList

/** Every dialog with text to type: its fields and buttons can be brought above the keyboard and used there. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = WoolooMobileApp::class)
class TextEntryDialogTest(private val fontScale: Float, private val landscape: Boolean, private val keyboard: Boolean) {
    @get:Rule val temporary = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private val height = if (landscape) 393 else 851
    private val keyboardHeight = when { !keyboard -> 0; landscape -> 245; else -> 330 }
    private val statusBar = 24
    private val density get() = RuntimeEnvironment.getApplication().resources.displayMetrics.density

    private fun show(content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers(if (landscape) "w851dp-h393dp-land" else "w393dp-h851dp-port")
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { WoolooMobileTheme { content() } }
        compose.runOnIdle {
            fun px(dp: Int) = (dp * density).toInt()
            ViewCompat.dispatchApplyWindowInsets(
                ShadowDialog.getLatestDialog().window!!.decorView,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, px(statusBar), 0, 0))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px(keyboardHeight)))
                    .setVisible(WindowInsetsCompat.Type.ime(), keyboard)
                    .build(),
            )
            shadowOf(Looper.getMainLooper()).idle()
        }
        compose.waitForIdle()
    }

    /** Scrolled to if need be, it lies whole between the status bar and the keyboard. */
    private fun SemanticsNodeInteraction.reach(): SemanticsNodeInteraction {
        val node = fetchSemanticsNode()
        val scrolls = generateSequence(node.parent) { it.parent }.any { it.config.getOrNull(SemanticsActions.ScrollBy) != null }
        if (scrolls) performScrollTo()
        val shown = fetchSemanticsNode()
        val top = shown.positionOnScreen.y / density
        val bottom = top + shown.size.height / density
        assertTrue("$top..$bottom isn't between $statusBar and ${height - keyboardHeight}",
            top >= statusBar - 1 && bottom <= height - keyboardHeight + 1)
        // What the scrolling content clips away can't be touched.
        assertEquals("cut", shown.size.height.toFloat(), shown.boundsInRoot.height, 1.5f)
        return this
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))
    private fun button(label: String) = compose.onNodeWithText(label)

    @Test fun importKey() {
        val imported = CopyOnWriteArrayList<List<String?>>()
        var dismissed = 0
        show { ImportKeyForm(onDismiss = { dismissed++ }) { name, pem, passphrase -> imported += listOf(name, pem, passphrase) } }
        field("Name").reach().performTextInput("work")
        button("Choose file").reach()
        // Spaces and line ends are the key's own.
        field("Private key").performScrollTo().performTextInput(" -----BEGIN\nkey\n")
        field("Passphrase (if any)").reach().performTextInput(" secret ")
        button("Cancel").reach()
        button("Import").reach().performClick()
        compose.waitUntilMain { dismissed == 1 }
        assertEquals(listOf(listOf("work", " -----BEGIN\nkey\n", " secret ")), imported.toList())
    }

    @Test fun generateKey() {
        val names = CopyOnWriteArrayList<String>()
        var dismissed = 0
        show { GenerateKeyForm("phone", onDismiss = { dismissed++ }) { names += it } }
        field("Name").reach()
        button("Cancel").reach()
        button("Generate").reach().performClick()
        compose.waitUntilMain { dismissed == 1 }
        assertEquals(listOf("phone"), names.toList())
    }

    @Test fun password() {
        val connection = unstartedConnection(temporary.newFolder())
        val prompt = UserPrompt.Password("test@dev.example.test", CompletableDeferred<PasswordAnswer?>())
        show { ConnectionPrompts(connection, prompt) }
        field("Password").reach().performTextInput("one")
        button("Remember (encrypted on this device)").reach()
        button("Cancel").reach()
        button("Connect").reach().performClick()
        compose.runOnIdle { assertEquals("one", prompt.answer.getCompleted()?.password) }
    }

    @Test fun newSpace() {
        val connection = unstartedConnection(temporary.newFolder())
        val created = mutableListOf<Pair<String, String?>>()
        show { NewSpaceDialog(connection, onDismiss = {}) { label, cwd -> created += label to cwd } }
        field("Directory").reach().performTextInput("~/app")
        field("Name (optional)").reach()
        button("Cancel").reach()
        button("Create").reach().performClick()
        compose.runOnIdle { assertEquals(listOf("app" to "~/app"), created) }
    }

    @Test fun form() {
        val saved = mutableListOf<List<String>>()
        show { FormDialog("Rename", listOf(FieldSpec("Label"), FieldSpec("Directory")), "Save", onDismiss = {}) { saved += it } }
        field("Label").reach().performTextInput("a")
        field("Directory").reach().performTextInput("b")
        button("Cancel").reach()
        button("Save").reach().performClick()
        compose.runOnIdle { assertEquals(listOf(listOf("a", "b")), saved) }
    }

    @Test fun aTapBesideItDismissesAndOneOnItDoesNot() {
        var dismissed = 0
        show { FormDialog("Rename", listOf(FieldSpec("Label")), "Save", onDismiss = { dismissed++ }) {} }
        button("Rename").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(0, dismissed) }
        // The window fills the screen: this lands in it, beside the dialog.
        compose.onNode(isDialog()).performTouchInput { click(Offset(2f, 40 * density)) }
        compose.runOnIdle { assertEquals(1, dismissed) }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "text {0}, landscape {1}, keyboard {2}")
        fun cases() = listOf(1f, 2f).flatMap { font ->
            listOf(false, true).flatMap { landscape -> listOf(false, true).map { arrayOf<Any>(font, landscape, it) } }
        }
    }
}
