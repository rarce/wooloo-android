package dev.herdroid.ui.session

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.herdroid.WoolooMobileApp
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.herdr.CreateUnconfirmedException
import dev.herdroid.herdr.HerdrApi
import dev.herdroid.ui.hosts.waitUntilMain
import dev.herdroid.ui.terminal.TerminalScreen
import dev.herdroid.ui.theme.WoolooMobileTheme
import java.io.IOException
import java.time.Duration
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the screens say when something new may be there or not, on the demo machine. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = WoolooMobileApp::class)
class UnconfirmedCreationTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication() as WoolooMobileApp
    private val host by lazy { app.hosts.demo().id }
    private val connection by lazy { app.connections.connect(host)!! }

    @After fun tearDown() = app.connections.disconnectAll()

    private fun show(screen: @Composable () -> Unit) {
        compose.waitUntilMain(10_000) { connection.status.value == ConnectionStatus.Connected && connection.snapshot.value != null }
        compose.setContent { WoolooMobileTheme { screen() } }
        compose.waitForIdle()
    }

    /** From here on every request ends in [error]. */
    private fun failWith(error: Exception) =
        HerdrConnection::class.java.getDeclaredField("api").apply { isAccessible = true }
            .set(connection, HerdrApi({ throw error }, "default", null))

    private fun says(text: String) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun splitInTheTerminal(error: Exception) {
        val pane = connection.let { compose.waitUntilMain(10_000) { it.snapshot.value != null }; it.snapshot.value!!.panes.first().paneId }
        show { TerminalScreen(host, pane, {}, {}, { _, _ -> }, {}) }
        failWith(error)
        compose.onNodeWithContentDescription("Pane actions").performClick()
        compose.onNodeWithText("Split right").performClick()
    }

    private fun newSpace(error: Exception) {
        show { SessionScreen(host, onBack = {}, onOpenSpace = {}, onEditHost = {}) }
        failWith(error)
        compose.onNodeWithContentDescription("New space").performClick()
        compose.onNodeWithText("Create").performClick()
    }

    @Test fun aSplitInTheTerminal() {
        splitInTheTerminal(CreateUnconfirmedException())
        says(UNCONFIRMED)
    }

    @Test fun aFailedSplitInTheTerminal() {
        splitInTheTerminal(IOException("offline"))
        says("Split failed: offline")
    }

    @Test fun aNewSpace() {
        newSpace(CreateUnconfirmedException())
        says(UNCONFIRMED)
    }

    @Test fun aFailedNewSpace() {
        newSpace(IOException("offline"))
        says("Create space failed: offline")
    }

    private companion object {
        const val UNCONFIRMED = "Creation unconfirmed. Check whether it's there before trying again."
    }
}
