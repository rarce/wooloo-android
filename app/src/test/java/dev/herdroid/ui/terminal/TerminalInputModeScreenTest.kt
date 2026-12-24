package dev.herdroid.ui.terminal

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionDeps
import dev.herdroid.connection.ConnectionManager
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.data.HostProfile
import dev.herdroid.data.TerminalInputMode
import dev.herdroid.data.TerminalInputMode.COMMAND
import dev.herdroid.data.TerminalInputMode.PROSE
import dev.herdroid.data.TerminalInputSetting
import dev.herdroid.data.UiPreferences
import dev.herdroid.demo.DemoShell
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.HerdrApi
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.PaneInfo
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.TabInfo
import dev.herdroid.herdr.WorkspaceInfo
import dev.herdroid.terminal.TerminalView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The terminal screen picks each pane's keyboard mode: Automatic gives agents Prose and anything else
 * Command, following an agent that starts or ends; the key changes one pane for the life of the process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class TerminalInputModeScreenTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private val profile = HostProfile(label = "Fake", hostname = "fake", demo = true)
    private lateinit var connection: HerdrConnection
    private val saved get() = app.getSharedPreferences("ui", Context.MODE_PRIVATE)

    private fun <T> field(owner: Any, name: String): T {
        @Suppress("UNCHECKED_CAST")
        return owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as T
    }

    /** A new process: the preferences are read again from what was saved. */
    private fun newProcess() {
        WoolooMobileApp::class.java.getDeclaredField("preferences").apply { isAccessible = true }
            .set(app, UiPreferences(saved))
    }

    @Before fun setUp() {
        saved.edit().clear().commit()
        newProcess()
        connection = HerdrConnection(profile, field<ConnectionDeps>(app.connections, "deps"))
        field<MutableStateFlow<ConnectionStatus>>(connection, "_status").value = ConnectionStatus.Connected
        field<MutableStateFlow<Map<String, HerdrConnection>>>(app.connections as ConnectionManager, "_connections").value =
            mapOf(profile.id to connection)
    }

    @After fun tearDown() = connection.shutdown()

    /** p1 runs Claude; p2 is a shell, and runs an agent too when [agentInShell]. */
    private fun snapshot(agentInShell: Boolean = false, withShell: Boolean = true) = SessionSnapshot(
        workspaces = listOf(WorkspaceInfo("w1", 1, "api", activeTabId = "t1")),
        tabs = listOf(TabInfo("t1", "w1", 1)),
        panes = listOfNotNull(
            PaneInfo("p1", "p1", "w1", "t1", agent = "claude", agentStatus = AgentStatus.IDLE),
            PaneInfo("p2", "p2", "w1", "t1", agent = "codex".takeIf { agentInShell }).takeIf { withShell },
        ),
        agents = listOfNotNull(
            AgentInfo("p1", "p1", "w1", "t1", AgentStatus.IDLE, agent = "claude"),
            AgentInfo("p2", "p2", "w1", "t1", AgentStatus.WORKING, agent = "codex").takeIf { agentInShell && withShell },
        ),
    )

    private fun publish(snapshot: SessionSnapshot?) {
        field<MutableStateFlow<SessionSnapshot?>>(connection, "_snapshot").value = snapshot
        compose.waitForIdle()
    }

    private fun show(pane: String, snapshot: SessionSnapshot? = snapshot()) {
        publish(snapshot)
        compose.setContent { TerminalScreen(profile.id, pane, {}, {}, { _, _ -> }, {}) }
        compose.waitForIdle()
    }

    private fun terminal(): TerminalView {
        fun find(view: View): TerminalView? = view as? TerminalView
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return find(compose.activity.window.decorView)!!
    }

    private fun assertMode(expected: TerminalInputMode) = assertEquals(expected, terminal().inputMode)

    private fun tapModeKey() {
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Terminal input mode")))
            .performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun automaticOpensAShellInCommand() {
        show("p2")
        assertMode(COMMAND)
    }

    @Test fun automaticOpensAnAgentInProse() {
        show("p1")
        assertMode(PROSE)
    }

    @Test fun theModeFollowsAnAgentStartingAndEndingInTheOpenPane() {
        show("p2")
        assertMode(COMMAND)
        publish(snapshot(agentInShell = true))
        assertMode(PROSE)
        publish(snapshot(agentInShell = false))
        assertMode(COMMAND)
    }

    @Test fun anUnknownKindNeverFlipsTheMode() {
        // Not known at first: Command, then the agent's Prose once the snapshot lists it.
        show("p1", snapshot = null)
        assertMode(COMMAND)
        publish(snapshot())
        assertMode(PROSE)
        // Gone from the snapshot for a moment, or no snapshot at all: the last known kind holds.
        publish(null)
        assertMode(PROSE)
        publish(snapshot().copy(panes = emptyList(), agents = emptyList()))
        assertMode(PROSE)
        publish(snapshot())
        assertMode(PROSE)
    }

    @Test fun alwaysSettingsIgnoreWhatRunsInThePane() {
        app.preferences.setTerminalInputSetting(TerminalInputSetting.COMMAND)
        show("p1")
        assertMode(COMMAND)
        compose.runOnIdle { app.preferences.setTerminalInputSetting(TerminalInputSetting.PROSE) }
        compose.waitForIdle()
        assertMode(PROSE)
        publish(snapshot(agentInShell = true))
        assertMode(PROSE)
    }

    @Test fun theKeyChangesOnlyThisPaneWithoutSavingAndWinsOverAnAgentStartingOrEnding() {
        show("p2")
        assertMode(COMMAND)
        tapModeKey()
        assertMode(PROSE)
        compose.onNodeWithText(InputModeCopy.switched(PROSE)).assertExists()
        // The setting and what is saved are untouched; the other pane keeps its own mode.
        assertEquals(TerminalInputSetting.AUTOMATIC, app.preferences.terminalInputSetting.value)
        assertNull(saved.getString("terminal_input_mode", null))
        assertNull(app.preferences.paneInputMode(profile.id, "p1"))
        // An agent starting or ending doesn't undo the choice.
        publish(snapshot(agentInShell = true))
        assertMode(PROSE)
        tapModeKey()
        assertMode(COMMAND)
        publish(snapshot(agentInShell = false))
        assertMode(COMMAND)
        publish(snapshot(agentInShell = true))
        assertMode(COMMAND)
    }

    /** Recreated with no snapshot yet, as after the app was away: the pane keeps its agent's Prose. */
    @Test fun theLastKnownKindSurvivesARecreationWithoutASnapshot() {
        val restoration = StateRestorationTester(compose)
        publish(snapshot())
        restoration.setContent { TerminalScreen(profile.id, "p1", {}, {}, { _, _ -> }, {}) }
        compose.waitForIdle()
        assertMode(PROSE)
        publish(null)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertMode(PROSE)
    }

    /**
     * A split opens its new pane before a snapshot lists it: its kind is unknown, so it starts in Command
     * even when split from an agent's pane.
     */
    @Test fun aPaneSplitFromAnAgentStartsInCommand() {
        val api = HerdrApi(DemoShell(), "default", null)
        HerdrConnection::class.java.getDeclaredField("api").apply { isAccessible = true }.set(connection, api)
        val snapshot = runBlocking { api.snapshot() }
        show(snapshot.agents.first().paneId, snapshot)
        assertMode(PROSE)
        compose.onNodeWithContentDescription("Pane actions").performClick()
        compose.onNodeWithText("Split right").performClick()
        compose.waitUntil(5_000) { runBlocking { api.snapshot() }.panes.size > snapshot.panes.size }
        val split = runBlocking { api.snapshot() }.panes.single { snapshot.pane(it.paneId) == null }
        assertNull(connection.snapshot.value!!.pane(split.paneId))
        compose.waitUntil(5_000) { terminal().inputMode == COMMAND }
        assertEquals(0, compose.onAllNodesWithText("Split failed", substring = true).fetchSemanticsNodes().size)
    }

    /** The screen recreated in the same process keeps the choice; a new process forgets it. */
    @Test fun aChoiceLastsUntilTheProcessEnds() {
        val restoration = StateRestorationTester(compose)
        publish(snapshot())
        restoration.setContent { TerminalScreen(profile.id, "p2", {}, {}, { _, _ -> }, {}) }
        compose.waitForIdle()
        tapModeKey()
        assertMode(PROSE)

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertMode(PROSE)

        app.preferences.setTerminalInputSetting(TerminalInputSetting.AUTOMATIC)
        newProcess()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertMode(COMMAND)
        assertEquals(TerminalInputSetting.AUTOMATIC, app.preferences.terminalInputSetting.value)
    }
}
