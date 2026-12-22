package dev.herdroid.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.FailureKind
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.ui.hosts.waitUntilMain
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Both screens over the app's own connections, with the offline demo machine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = WoolooMobileApp::class)
class DisconnectedScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private val host by lazy { app.hosts.demo().id }
    private var backs = 0

    @After fun tearDown() = app.connections.disconnectAll()

    private fun connected(): HerdrConnection {
        val connection = app.connections.connect(host)!!
        compose.waitUntilMain(10_000) {
            connection.status.value == ConnectionStatus.Connected && connection.snapshot.value != null
        }
        return connection
    }

    private fun show(screen: @Composable () -> Unit) = compose.setContent { WoolooMobileTheme { screen() } }

    private fun spaces() = show { SessionScreen(host, onBack = { backs++ }, onOpenSpace = {}, onEditHost = {}) }

    /** The state a connection ends in must not bring back actions that can't work on it. */
    private fun endThenConnectAgain(old: HerdrConnection) {
        compose.onNodeWithText(DISCONNECTED).assertDoesNotExist()
        compose.runOnIdle { app.connections.disconnectAll() }
        compose.onNodeWithText(DISCONNECTED).assertExists()

        @Suppress("UNCHECKED_CAST")
        val status = HerdrConnection::class.java.getDeclaredField("_status").apply { isAccessible = true }
            .get(old) as MutableStateFlow<ConnectionStatus>
        for (late in listOf(
            ConnectionStatus.Failed(FailureKind.HOST_KEY, "Rejected."),
            ConnectionStatus.Reconnecting(1, "Socket closed", System.currentTimeMillis() + 60_000),
        )) {
            compose.runOnIdle { status.value = late }
            compose.onNodeWithText(DISCONNECTED).assertExists()
            compose.onNodeWithText("Retry").assertDoesNotExist()
            compose.onNodeWithText("Edit machine").assertDoesNotExist()
        }

        compose.onNodeWithText("Connect").performClick()
        compose.waitUntilMain(10_000) { app.connections.get(host)?.status?.value == ConnectionStatus.Connected }
        assertNotSame(old, app.connections.get(host))
        compose.onNodeWithText(DISCONNECTED).assertDoesNotExist()
    }

    @Test fun theSpacesScreenOffersANewConnection() {
        val old = connected()
        spaces()
        endThenConnectAgain(old)
    }

    @Test fun aSpaceOffersANewConnection() {
        val old = connected()
        val space = old.snapshot.value!!.workspaces.first().workspaceId
        show { SpaceScreen(host, space, onBack = { backs++ }, onOpenPane = {}, onEditHost = {}) }
        endThenConnectAgain(old)
        compose.runOnIdle { assertEquals(0, backs) }
    }

    @Test fun disconnectingFromTheMenuLeavesWithoutExplaining() {
        connected()
        // As during the exit animation, the screen is still there after onBack.
        spaces()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Disconnect").performClick()
        compose.waitUntilMain { app.connections.get(host) == null }
        compose.onNodeWithText(DISCONNECTED).assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, backs) }
    }

    private companion object {
        const val DISCONNECTED = "Disconnected. Showing the last known state."
    }
}
