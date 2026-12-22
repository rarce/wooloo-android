package dev.herdroid.ui.hosts

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performSemanticsAction
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import dev.herdroid.WoolooMobileApp
import dev.herdroid.ui.RealDialogSize
import dev.herdroid.ui.StuckTestReport
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = WoolooMobileApp::class)
class KeyFormsTest {
    @get:Rule(order = 0) val stuck = StuckTestReport()
    @get:Rule(order = 1) val dialogs = RealDialogSize()
    @get:Rule(order = 2) val compose = createComposeRule()

    private val names = CopyOnWriteArrayList<String>()
    private var dismissals = 0

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun show(content: @Composable () -> Unit) {
        stuck.skipAfterAStuckTest()
        compose.setContent(content)
    }

    private fun generateForm(work: () -> Unit = {}) = show {
        WoolooMobileTheme { GenerateKeyForm("wooloo-mobile@Pixel", onDismiss = { dismissals++ }) { names += it; work() } }
    }

    @Test fun aNewKeyGetsTheEditedNameOnOneLine() {
        generateForm()
        field("Name").assertExists()
        compose.onNodeWithText("wooloo-mobile@Pixel").performTextReplacement("  work   phone ")
        compose.onNodeWithText("Generate").performClick()
        compose.waitUntilMain { dismissals == 1 }
        assertEquals(listOf("work phone"), names.toList())
    }

    @Test fun cancellingCreatesNothingAndANameIsNeeded() {
        generateForm()
        compose.onNodeWithText("wooloo-mobile@Pixel").performTextReplacement(" ")
        compose.onNodeWithText("Generate").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(1, dismissals) }
        assertTrue(names.isEmpty())
    }

    @Test fun aDoubleTapCreatesOneKey() {
        val release = CountDownLatch(1)
        generateForm { release.await(5, TimeUnit.SECONDS) }
        try {
            val tap = compose.onNodeWithText("Generate").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
            compose.runOnIdle { tap(); tap() }
            compose.onNodeWithText("Generating…").assertExists()
        } finally { release.countDown() }
        compose.waitUntilMain { dismissals == 1 }
        assertEquals(1, names.size)
    }

    @Test fun theEmptyScreenOpensTheGenerateForm() = emptyScreenOpensTheGenerateForm()

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theEmptyScreenOpensTheGenerateFormWithRealText() = emptyScreenOpensTheGenerateForm()

    @Test fun theEmptyScreenOpensTheImportForm() = emptyScreenOpensTheImportForm()

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun theEmptyScreenOpensTheImportFormWithRealText() = emptyScreenOpensTheImportForm()

    private fun emptyScreenOpensTheGenerateForm() {
        show { Scaled(2f) { KeysScreen(onBack = {}) } }
        compose.onNodeWithText("Generate key").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Generate a key").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Generate a key").assertDoesNotExist()
        compose.onNodeWithText("No keys yet").assertExists()
    }

    private fun emptyScreenOpensTheImportForm() {
        show { Scaled(2f) { KeysScreen(onBack = {}) } }
        compose.onNodeWithText("Import key").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Choose file").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("No keys yet").assertExists()
    }

    @Composable
    private fun Scaled(fontScale: Float, content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            WoolooMobileTheme { content() }
        }

    private val privateKey = "-----BEGIN OPENSSH PRIVATE KEY-----\nZmFrZQ==\n-----END OPENSSH PRIVATE KEY-----\n"
    private val imported = CopyOnWriteArrayList<Pair<String, String>>()

    /** The import form, with a document picker that answers at once with what [open] reads. */
    private fun importForm(picker: Boolean = true, open: () -> InputStream) {
        val uri = Uri.parse("content://documents/key")
        shadowOf(RuntimeEnvironment.getApplication().contentResolver).registerInputStreamSupplier(uri) { open() }
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                if (!picker) throw ActivityNotFoundException()
                dispatchResult(requestCode, uri)
            }
        }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        show {
            WoolooMobileTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    ImportKeyForm(onDismiss = { dismissals++ }) { name, pem, _ -> imported += name to pem }
                }
            }
        }
    }

    private fun waitForText(text: String) = compose.waitUntilMain {
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun aChosenFileFillsTheKeyAndIsImportedWithTheTypedName() {
        importForm { privateKey.byteInputStream() }
        field("Name").performTextInput("laptop")
        compose.onNodeWithText("Choose file").performClick()
        waitForText("ZmFrZQ==")
        compose.onNodeWithText("Import").performClick()
        compose.waitUntilMain { dismissals == 1 }
        assertEquals(listOf("laptop" to privateKey), imported.toList())
    }

    @Test fun aRejectedFileKeepsWhatWasTyped() {
        importForm { "ssh-ed25519 AAAA me@laptop".byteInputStream() }
        field("Private key").performTextInput("typed key")
        compose.onNodeWithText("Choose file").performClick()
        waitForText("That's a public key.")
        compose.onNodeWithText("typed key").assertExists()
    }

    @Test fun anUnreadableFileSaysSoAndKeepsWhatWasTyped() {
        importForm { object : InputStream() { override fun read(): Int = throw IOException("gone") } }
        field("Private key").performTextInput("typed key")
        compose.onNodeWithText("Choose file").performClick()
        waitForText("Couldn't read that file.")
        compose.onNodeWithText("typed key").assertExists()
        field("Private key").performTextReplacement(privateKey)
        compose.onNodeWithText("Couldn't read that file.", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Import").assertIsEnabled()
    }

    @Test fun withoutAFilePickerTheKeyCanStillBePasted() {
        importForm(picker = false) { error("nothing to open") }
        compose.onNodeWithText("Choose file").performClick()
        compose.onNodeWithText("This device has no file picker. You can still paste the key.").assertExists()
        val clipboard = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("key", privateKey))
        field("Private key").performSemanticsAction(SemanticsActions.RequestFocus)
        field("Private key").performSemanticsAction(SemanticsActions.PasteText)
        compose.onNodeWithText("no file picker", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Import").performClick()
        compose.waitUntilMain { dismissals == 1 }
        assertEquals("every line is kept", privateKey, imported.single().second)
    }

    private fun rejection(content: ByteArray) = (readKeyFile(content.inputStream()) as KeyFile.Rejected).reason

    @Test fun onlyKeysTheImporterSupportsAreAccepted() {
        for (type in listOf("OPENSSH ", "RSA ", "DSA ", "EC ", "ENCRYPTED ", "")) {
            val key = "-----BEGIN ${type}PRIVATE KEY-----\r\nZmFrZQ==\r\n-----END ${type}PRIVATE KEY-----"
            assertEquals(key, (readKeyFile("\uFEFF$key".byteInputStream()) as KeyFile.PrivateKey).text)
        }
        for (key in listOf("ssh-ed25519 AAAA me", "ssh-rsa AAAA", "ecdsa-sha2-nistp256 AAAA", "sk-ssh-ed25519@openssh.com AAAA",
            "-----BEGIN PUBLIC KEY-----\nAAAA", "---- BEGIN SSH2 PUBLIC KEY ----\nAAAA")) {
            assertTrue(key, "public key" in rejection(key.toByteArray()))
        }
        assertTrue("No private key" in rejection("PuTTY-User-Key-File-3: ssh-ed25519".toByteArray()))
        assertTrue("No private key" in rejection("just notes".toByteArray()))
        assertTrue("empty" in rejection(ByteArray(0)))
        assertTrue("isn't text" in rejection(byteArrayOf(0x30, 0x82.toByte(), 0x04, 0xff.toByte())))
        assertTrue("isn't text" in rejection("a\u0000b".toByteArray()))
    }

    @Test fun anOversizedFileIsNotReadToItsEnd() {
        var read = 0
        val endless = object : InputStream() {
            override fun read(): Int { read++; return 'a'.code }
        }
        assertTrue("too large" in (readKeyFile(endless) as KeyFile.Rejected).reason)
        assertEquals(MAX_KEY_FILE_BYTES + 1, read)
    }
}
