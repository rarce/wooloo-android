package dev.herdroid.ui.hosts

import android.Manifest
import android.provider.Settings
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.herdroid.WoolooMobileApp
import dev.herdroid.data.AuthMethod
import dev.herdroid.data.HostProfile
import dev.herdroid.data.SessionMode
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = WoolooMobileApp::class)
class HostEditUxTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private var done = mutableListOf<Pair<String?, Boolean>>()
    private var scans = 0
    private var navigatedBack = 0
    private lateinit var dispatcher: OnBackPressedDispatcher
    private lateinit var lifecycle: LifecycleRegistry

    /** Away to another app and back. */
    private fun resume() = compose.runOnUiThread {
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    private fun editor(hostId: String? = null, link: String? = null) {
        compose.setContent {
            WoolooMobileTheme {
                lifecycle = LocalLifecycleOwner.current.lifecycle as LifecycleRegistry
                dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                // What the navigation host does when back reaches it.
                BackHandler { navigatedBack++ }
                HostEditScreen(hostId, onDone = { id, connect -> done += id to connect }, onImportKey = {},
                    link = link, onScanQr = { scans++ })
            }
        }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label, substring = false))

    @Test fun anUntouchedFormLeavesAtOnce() {
        editor()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.runOnIdle { assertEquals(listOf<Pair<String?, Boolean>>(null to false), done) }
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, navigatedBack) }
    }

    @Test fun leavingAFilledFormAsksFirst() {
        editor()
        field("Host").performTextInput("dev.example.test")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Discard changes?").assertExists()
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.runOnIdle { assertTrue(done.isEmpty()) }
        // System back asks too, and discarding leaves.
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.onNodeWithText("Discard").performClick()
        compose.runOnIdle {
            assertEquals(listOf<Pair<String?, Boolean>>(null to false), done)
            assertEquals("The editor handled back itself", 0, navigatedBack)
        }
    }

    @Test fun aPasswordDraftCountsAsAChange() {
        editor()
        compose.onNodeWithText("Password", substring = false).performScrollTo().performClick()
        field("Password").performTextInput("secret")
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.onNodeWithText("Discard changes?").assertExists()
    }

    @Test fun aNewMachineCanBeScannedInsteadAndAsksBeforeDroppingTypedDetails() {
        editor()
        compose.onNodeWithText("Scan wooloo QR").performClick()
        compose.runOnIdle { assertEquals(1, scans) }
        field("User").performTextInput("alice")
        compose.onNodeWithText("Scan wooloo QR").performClick()
        compose.onNodeWithText("Discard changes?").assertExists()
        compose.onNodeWithText("Discard").performClick()
        compose.runOnIdle { assertEquals(2, scans) }
    }

    @Test fun aNewMachineHasOnePrimaryActionAndASecondaryOneBelowIt() {
        editor()
        compose.onNodeWithText("Save", substring = false).assertDoesNotExist()
        compose.onNodeWithText("Save & connect").performScrollTo().assertExists()
        compose.onNodeWithText("Save without connecting").performScrollTo().assertExists()
    }

    @Test fun editingAMachineKeepsTheTopSaveAndNoScan() {
        val profile = HostProfile(id = "ux-existing", hostname = "old.example", username = "alice", auth = AuthMethod.PASSWORD)
        app.hosts.upsert(profile)
        editor(profile.id)
        compose.onNodeWithText("Save", substring = false).assertExists()
        compose.onNodeWithText("Save without connecting").assertDoesNotExist()
        compose.onNodeWithText("Scan wooloo QR").assertDoesNotExist()
    }

    @Test fun withoutKeysTheFormSaysAKeyIsNeededBeforeAnySubmit() {
        editor()
        compose.onNodeWithText(NO_KEY_HELP).performScrollTo().assertExists()
        assertTrue("wooloo users", "wooloo Remote Access" in NO_KEY_HELP)
        assertTrue("plain SSH users", "~/.ssh/authorized_keys" in NO_KEY_HELP)
        assertTrue("import", "import" in NO_KEY_HELP)
        field("Host").performTextInput("dev.example.test")
        field("User").performTextInput("alice")
        compose.onNodeWithText("Save without connecting").performScrollTo().performClick()
        // The same words, now as the reason the save stopped.
        compose.onNodeWithText(NO_KEY_HELP).assertExists()
        compose.runOnIdle { assertTrue(done.isEmpty()) }
    }

    @Test fun switchingTransportClearsTheErrors() {
        editor()
        compose.onNodeWithText("Save without connecting").performScrollTo().performClick()
        compose.onNodeWithText("Enter the machine's hostname or IP.").assertExists()
        compose.onNodeWithText("Cloudflare Tunnel").performScrollTo().performClick()
        compose.onNodeWithText("Enter the tunnel's hostname.").assertDoesNotExist()
        compose.onNodeWithText("Enter the SSH user.").assertDoesNotExist()
    }

    @Test fun notificationsHaveTheirOwnSectionAndTheModeLivesUnderAdvanced() {
        editor()
        compose.onNodeWithText("Notifications").performScrollTo().assertExists()
        compose.onNodeWithText("Notify when an agent needs you").performScrollTo().assertExists()
        compose.onNodeWithText("herdr mode").assertDoesNotExist()
        compose.onNodeWithText("Advanced").performScrollTo().performClick()
        compose.onNodeWithText("herdr mode").performScrollTo().assertExists()
        compose.onNodeWithText("TUI: connects to the herdr app on the machine.").assertExists()
        compose.onNodeWithText("Only for herdr TUI. Leave empty to search the usual install locations.").performScrollTo().assertExists()
        assertEquals("herdr is never capitalized", 0, compose.onAllNodesWithText("Herdr", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun blockedAlertsAreSaidBesideTheTogglesUntilTheyAreAllowed() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        editor()
        compose.onNodeWithText("Open Android settings").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(app).nextStartedActivity.action)
        }
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        resume()
        compose.onNodeWithText("Open Android settings").assertDoesNotExist()
    }

    @Test fun blockedAlertsAreNotMentionedWithBothTogglesOff() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        editor()
        compose.onNodeWithText("Notify when an agent needs you").performScrollTo().performClick()
        compose.onNodeWithText("Open Android settings").assertExists()
        compose.onNodeWithText("Notify when an agent finishes").performScrollTo().performClick()
        compose.onNodeWithText("Open Android settings").assertDoesNotExist()
    }

    @Test fun aMachineWithAChosenModeOpensAdvanced() {
        val profile = HostProfile(id = "ux-core", hostname = "core.example", username = "alice",
            auth = AuthMethod.PASSWORD, sessionMode = SessionMode.CORE)
        app.hosts.upsert(profile)
        editor(profile.id)
        compose.onNodeWithText("herdr mode").performScrollTo().assertExists()
    }
}
