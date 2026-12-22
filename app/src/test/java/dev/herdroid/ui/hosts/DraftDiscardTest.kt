package dev.herdroid.ui.hosts

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.ui.components.ComposerDrafts
import dev.herdroid.ui.components.DiscardClosedPaneDrafts
import dev.herdroid.ui.components.DraftKey
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** When the app drops what was written for a pane: its pane closed, or its machine was removed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = WoolooMobileApp::class)
class DraftDiscardTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private val host by lazy { app.hosts.demo() }

    @After fun tearDown() {
        app.connections.disconnect(host.id)
        ComposerDrafts.shared.discardHost(host.id)
    }

    private fun ComposerDrafts.write(key: DraftKey) = of(key).text.setTextAndPlaceCursorAtEnd("draft")
    private fun ComposerDrafts.written(key: DraftKey) = of(key).text.text.toString()

    private fun removeMachine() {
        compose.setContent { WoolooMobileTheme { HostsScreen({}, { _, _ -> }, {}, {}, {}, {}, {}) } }
        compose.onNodeWithContentDescription("Machine actions for ${host.displayName}").performClick()
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("Remove ${host.displayName}?").assertExists()
        compose.onNodeWithText("Remove").performClick()
    }

    @Test fun removingAMachineDiscardsItsDrafts() {
        val key = DraftKey(host.id, host.session, "p1")
        ComposerDrafts.shared.write(key)
        removeMachine()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Remove ${host.displayName}?").fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { assertEquals("", ComposerDrafts.shared.written(key)) }
    }

    @Test fun aFailedRemovalKeepsThem() {
        val key = DraftKey(host.id, host.session, "p1")
        ComposerDrafts.shared.write(key)
        // A directory in the file's place: the list can't be saved.
        val store = File(app.filesDir, "store/hosts.json")
        store.delete()
        File(store, "blocked").mkdirs()
        removeMachine()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Could not remove this machine. Try again.").fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle { assertEquals("draft", ComposerDrafts.shared.written(key)) }
    }

    @Test fun closingAPaneDiscardsOnlyItsDraftAndGoingOfflineNone() {
        val connection = app.connections.connect(host.id)!!
        compose.waitUntil(10_000) {
            connection.status.value == ConnectionStatus.Connected && !connection.snapshotHealth.value.stale
        }
        val (closed, open) = connection.snapshot.value!!.panes.map { DraftKey(host.id, host.session, it.paneId) }
        val drafts = ComposerDrafts()
        listOf(closed, open).forEach { drafts.write(it) }
        compose.setContent { DiscardClosedPaneDrafts(connection, drafts) }
        compose.waitForIdle()
        assertEquals("draft", drafts.written(closed))

        assertTrue(runBlocking { connection.closePane(closed.paneId) }.isSuccess)
        compose.waitUntil(10_000) { connection.snapshot.value?.pane(closed.paneId) == null }
        compose.waitUntil(5_000) { drafts.written(closed).isEmpty() }
        assertEquals("draft", drafts.written(open))

        app.connections.disconnect(host.id)
        compose.waitForIdle()
        assertEquals("draft", drafts.written(open))
    }
}
