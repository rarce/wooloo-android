package dev.herdroid.ui.session

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.FailureKind
import dev.herdroid.connection.SnapshotHealth
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the spaces and space screens show below the title bar when the connection or the read fails. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class ConnectionStatesTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    /** As in both screens: content, or what stands in for it, above the banners. */
    @Composable
    private fun Body(status: ConnectionStatus, health: SnapshotHealth, missing: Boolean) = WoolooMobileTheme {
        Column {
            Box(Modifier.height(600.dp)) {
                if (missing) MissingContent(status, health, { calls += "retry" }, { calls += "refresh" }, { calls += "edit" })
            }
            StatusBanners(status, health, missing, { calls += "retry" }, { calls += "refresh" }, { calls += "edit" })
        }
    }

    @Test fun aFailureWithoutContentIsExplainedOnceWithItsActions() {
        compose.setContent {
            Body(ConnectionStatus.Failed(FailureKind.AUTH, "The machine refused this key."), SnapshotHealth(), missing = true)
        }
        compose.onAllNodesWithText("Authentication failed").assertCountEquals(1)
        compose.onNodeWithText("The machine refused this key.").assertExists()
        compose.onNodeWithText("Retry").performClick()
        compose.onNodeWithText("Edit machine").performClick()
        compose.runOnIdle { assertEquals(listOf("retry", "edit"), calls) }
    }

    @Test fun editingIsOfferedOnlyWhereItHelps() {
        compose.setContent { Body(ConnectionStatus.Failed(FailureKind.NETWORK, "No route."), SnapshotHealth(), missing = true) }
        compose.onNodeWithText("Can't reach the machine").assertExists()
        compose.onNodeWithText("Edit machine").assertDoesNotExist()
    }

    @Test fun aFailureOverTheLastKnownStateKeepsTheBanner() {
        compose.setContent { Body(ConnectionStatus.Failed(FailureKind.AUTH, "Refused."), SnapshotHealth(), missing = false) }
        compose.onAllNodesWithText("Authentication failed").assertCountEquals(1)
        compose.onNodeWithText("Edit machine").performClick()
        compose.runOnIdle { assertEquals(listOf("edit"), calls) }
    }

    @Test fun connectedWithoutContentShowsProgressThenTheReadError() {
        val health = mutableStateOf(SnapshotHealth(refreshing = true))
        compose.setContent { Body(ConnectionStatus.Connected, health.value, missing = true) }
        compose.onNodeWithText("Reading the session…").assertExists()
        compose.runOnIdle { health.value = SnapshotHealth(error = "Could not refresh the herdr session.") }
        compose.onNodeWithText("Reading the session…").assertDoesNotExist()
        compose.onNodeWithText("Could not refresh the herdr session.").assertExists()
        // The banner speaks of a last known state there isn't.
        compose.onNodeWithText("Session data may be outdated").assertDoesNotExist()
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle { assertEquals(listOf("refresh"), calls) }
    }

    @Test fun aDisconnectedMachineSaysSoAndOffersToConnect() {
        val missing = mutableStateOf(true)
        compose.setContent {
            WoolooMobileTheme {
                Column {
                    Box(Modifier.height(600.dp)) {
                        if (missing.value) MissingContent(ConnectionStatus.Idle, SnapshotHealth(), {}, {}, {}, onConnect = { calls += "connect" })
                    }
                    StatusBanners(ConnectionStatus.Idle, SnapshotHealth(), missing.value, {}, {}, {}, onConnect = { calls += "connect" })
                }
            }
        }
        compose.onNodeWithText("Disconnected").assertExists()
        compose.onNodeWithText("Connect").performClick()
        compose.runOnIdle { missing.value = false }
        compose.onNodeWithText("Disconnected. Showing the last known state.").assertExists()
        compose.onNodeWithText("Connect").performClick()
        compose.runOnIdle { assertEquals(listOf("connect", "connect"), calls) }
    }

    @Test fun aConnectionAboutToStartIsNotCalledDisconnected() {
        compose.setContent { Body(ConnectionStatus.Idle, SnapshotHealth(), missing = true) }
        compose.onNodeWithText("Disconnected").assertDoesNotExist()
        compose.onNodeWithText("Connect").assertDoesNotExist()
    }
}
