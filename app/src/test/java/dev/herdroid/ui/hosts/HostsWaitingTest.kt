package dev.herdroid.ui.hosts

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The demo machine has an agent waiting on the user (auth-refactor, blocked on a migration). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = WoolooMobileApp::class)
class HostsWaitingTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private lateinit var demoId: String

    private fun connectDemo(): String {
        val demo = app.hosts.demo()
        val connection = app.connections.connect(demo.id)!!
        compose.waitUntil(10_000) {
            connection.status.value == ConnectionStatus.Connected &&
                connection.snapshot.value?.waitingAgents().orEmpty().isNotEmpty()
        }
        return demo.id.also { demoId = it }
    }

    @After fun tearDown() {
        if (::demoId.isInitialized) app.connections.disconnect(demoId)
    }

    private fun awaitHeader() =
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Needs your reply").fetchSemanticsNodes().isNotEmpty() }

    private fun waitingName(): String =
        app.connections.get(demoId)!!.snapshot.value!!.waitingAgents().first().displayName

    @Test fun waitingAgentsAreShownExpandedAboveTheMachines() {
        connectDemo()
        compose.setContent {
            WoolooMobileTheme {
                HostsScreen({}, { _, _ -> }, {}, {}, {}, {}, {})
            }
        }
        awaitHeader()
        val header = compose.onNodeWithText("Needs your reply").assertIsDisplayed().fetchSemanticsNode()
        // Expanded without a tap.
        compose.onNodeWithText(waitingName()).assertIsDisplayed()
        val machine = compose.onNodeWithText("Demo machine").fetchSemanticsNode()
        assertTrue("The waiting section sits above the machines", header.boundsInRoot.top < machine.boundsInRoot.top)
        // A one-line request takes one line: no empty second line.
        val subtitle = app.connections.get(demoId)!!.snapshot.value!!.waitingAgents().first().subtitle!!
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(subtitle).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertEquals(1, layouts.single().lineCount)
    }

    @Test fun aCollapseSurvivesRecreation() {
        connectDemo()
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            WoolooMobileTheme {
                HostsScreen({}, { _, _ -> }, {}, {}, {}, {}, {})
            }
        }
        awaitHeader()
        val name = waitingName()
        compose.onNodeWithText(name).assertExists()
        compose.onNodeWithText("Needs your reply").performClick()
        compose.onNodeWithText(name).assertDoesNotExist()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Needs your reply").assertExists()
        compose.onNodeWithText(name).assertDoesNotExist()
    }
}
