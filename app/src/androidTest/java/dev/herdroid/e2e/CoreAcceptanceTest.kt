package dev.herdroid.e2e

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import dev.herdroid.MainActivity
import dev.herdroid.app
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.data.AuthMethod
import dev.herdroid.data.HostProfile
import dev.herdroid.data.SecretStore
import dev.herdroid.herdr.CoreTerminalStream
import dev.herdroid.herdr.RemoteCommand
import dev.herdroid.herdr.TerminalEvent
import dev.herdroid.herdr.TerminalStream
import dev.herdroid.notificationPermissionRule
import dev.herdroid.terminal.TerminalModel
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The app against a real herdr-core over SSH: signing in, choosing a session, and a terminal opened as its screen opens
 * one. With an emulator running and Docker:
 *
 *     scripts/test-core-emulator.sh scripts/test-stand/bin/hc scripts/test-stand/bin/herdr
 *
 * Without the arguments that the script passes, as in CI, every test here is SKIPPED: a green run there says nothing
 * about them. That is how the ones before these went on for a screen that the app no longer opened: by 24 December 2026
 * all 16 failed. Run them after changing how the app connects or attaches. Each needs a disposable SSH account and a
 * fresh, empty named session.
 */
class CoreAcceptanceTest {
    @get:Rule(order = 0) val permission = notificationPermissionRule()
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()
    private val args = InstrumentationRegistry.getArguments()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var profile: HostProfile

    @Before fun connect() {
        assumeNotNull(args.getString("coreFixtureSession"))
        require(args.getString("coreFixtureSession")!!.startsWith("audit-")) { "Use a disposable audit-* session" }
        profile = HostProfile(
            label = "Core acceptance " + UUID.randomUUID().toString().take(8),
            hostname = args.getString("coreFixtureHost") ?: "10.0.2.2",
            transport = if (args.getString("coreFixtureCloudflare") == "yes") dev.herdroid.data.Transport.CLOUDFLARE else dev.herdroid.data.Transport.SSH,
            port = args.getString("coreFixturePort")?.toInt() ?: 22,
            session = args.getString("coreFixtureSession")!!,
            username = requireNotNull(args.getString("coreFixtureUser")),
            auth = AuthMethod.PASSWORD,
            hostKeyFingerprints = listOf(requireNotNull(args.getString("coreFixtureFingerprint"))),
        )
        app.secrets.put(SecretStore.passwordKey(profile.id), requireNotNull(args.getString("coreFixturePassword")))
        app.hosts.upsert(profile)
        click(profile.label)
    }

    @After fun cleanUp() {
        scope.cancel()
        if (::profile.isInitialized) {
            app.connections.disconnect(profile.id)
            app.hosts.deleteWithCredentials(profile.id, app.secrets)
        }
    }

    private fun waitForText(value: String) {
        ui.waitUntil(30_000) {
            ui.onAllNodesWithText(value).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }

    private fun click(value: String) {
        waitForText(value)
        ui.onNodeWithText(value).performClick()
    }

    /** Connected to herdr-core, or else to the herdr TUI, whose session is still empty. */
    private fun connected(core: Boolean = true): HerdrConnection {
        waitForText("New space")
        val connection = checkNotNull(app.connections.get(profile.id))
        ui.waitUntil(30_000) { connection.status.value == ConnectionStatus.Connected && (connection.core.value != null) == core }
        return connection
    }

    /** A terminal as the app's screen has it: what [stream] sends, drawn by the emulator. */
    private inner class Screen(val stream: TerminalStream) {
        val model = TerminalModel()

        init {
            scope.launch {
                stream.events.collect { if (it is TerminalEvent.Frame) model.applyFrame(it.width, it.height, it.full, it.bytes) }
            }
        }

        val size get() = synchronized(model.lock) { model.emulator.cols to model.emulator.rows }

        suspend fun type(text: String) = until("ready for $text") { stream.tryInput(text) }

        suspend fun shows(text: String) = until(text) { text in model.screenText() }

        suspend fun until(what: String, condition: () -> Boolean) {
            withTimeoutOrNull(30_000) { while (!condition()) delay(20); true }
                ?: throw AssertionError("Missing: $what. The screen is $size:\n${model.screenText()}")
        }
    }

    private suspend fun HerdrConnection.open(terminal: String, cols: Int, rows: Int, watch: Boolean = false): Screen {
        val stream = openTerminal(terminal, cols, rows, takeover = false, readOnly = watch, scope = scope)
        assertTrue("$stream", stream is CoreTerminalStream)
        return Screen(stream)
    }

    @Test fun aTerminalTakesInputAndItsSize() = runBlocking {
        val connection = connected()
        val terminal = checkNotNull(connection.core.value).newTerminal()
        val screen = connection.open(terminal, 80, 24)
        // The marks are put together by the shell: what was typed doesn't show them.
        screen.type("printf '%s%s\\n' FIRST _Ω; stty size\r")
        screen.shows("FIRST_Ω")
        screen.shows("24 80")
        screen.stream.resize(100, 30, 10, 20)
        screen.until("the new size") { screen.size == 100 to 30 }
        screen.type("clear; stty size\r")
        screen.shows("30 100")
        // More than Core sends without being told that it was taken in.
        screen.type("head -c 400000 /dev/zero | tr '\\0' ' '; printf '%s%s\\n' CREDIT _OK\r")
        screen.shows("CREDIT_OK")
        screen.type("bash -c 'trap \"echo SLEEP\\_DONE; exit\" INT; echo SLEEP\\_START; sleep 60'\r")
        screen.shows("SLEEP_START")
        screen.type("\u0003")
        screen.shows("SLEEP_DONE")
        // Closed, the terminal goes on without it, at its size.
        screen.stream.close()
        val again = connection.open(terminal, 100, 30)
        again.shows("SLEEP_DONE")
        again.type("printf '%s%s\\n' STILL _THERE\r")
        again.shows("STILL_THERE")
        again.stream.close()
    }

    @Test fun aWatcherFollowsWhoControlsTheTerminal() = runBlocking {
        val connection = connected()
        val terminal = checkNotNull(connection.core.value).newTerminal()
        val control = connection.open(terminal, 84, 31)
        control.type("printf '%s%s\\n' WATCH _READY; stty size\r")
        control.shows("WATCH_READY")
        val watcher = connection.open(terminal, 50, 20, watch = true)
        watcher.shows("WATCH_READY")
        watcher.shows("31 84")
        assertEquals("the terminal's size, not the watcher's", 84 to 31, watcher.size)
        assertFalse(watcher.stream.tryInput("unexpected"))
        watcher.stream.resize(40, 10, 10, 20)
        control.stream.resize(92, 34, 10, 20)
        watcher.until("the new size") { watcher.size == 92 to 34 }
        control.type("clear; stty size; printf '%s%s\\n' PEER _RESIZED\r")
        for (screen in listOf(control, watcher)) {
            screen.shows("PEER_RESIZED")
            screen.shows("34 92")
            assertFalse("unexpected" in screen.model.screenText())
        }
        watcher.stream.close()
        control.type("printf '%s%s\\n' CONTROL _KEPT\r")
        control.shows("CONTROL_KEPT")
        control.stream.close()
    }

    /** With a herdr server for the same session, which `scripts/test-core-emulator.sh` starts. */
    @Test fun cancelRetryAndChangeModeBothWays() {
        waitForText("Choose a session")
        ui.onNodeWithText("herdr TUI").assertIsEnabled()
        click("Cancel")
        click("Retry")
        click("herdr TUI")
        connected(core = false)
        reconnect()
        click("herdr-core")
        connected()
        reconnect()
        click("herdr TUI")
        connected(core = false)
    }

    @Test fun authenticationFailureCanBeRetried() {
        connected()
        val key = SecretStore.passwordKey(profile.id)
        app.secrets.put(key, UUID.randomUUID().toString())
        reconnect()
        waitForText("Authentication failed")
        app.secrets.put(key, requireNotNull(args.getString("coreFixturePassword")))
        click("Retry")
        click("herdr-core")
        connected()
    }

    @Test fun connectsWithDeviceGeneratedEd25519Key() = runBlocking {
        // This case provisions the test user's authorized_keys inside the disposable Docker fixture.
        assumeTrue(args.getString("coreFixtureAllowTestKey") == "yes")
        val key = app.keys.generateEd25519("core-acceptance")
        try {
            val connection = connected()
            val screen = connection.open(checkNotNull(connection.core.value).newTerminal(), 80, 24)
            val publicKey = RemoteCommand.shellQuote(key.publicKey)
            screen.type("umask 077; mkdir -p ~/.ssh && echo $publicKey >> ~/.ssh/authorized_keys && printf '%s%s\\n' KEY _INSTALLED\r")
            screen.shows("KEY_INSTALLED")
            screen.stream.close()
            val before = checkNotNull(connection.core.value)
            app.hosts.upsert(profile.copy(auth = AuthMethod.KEY, keyId = key.id))
            app.secrets.remove(SecretStore.passwordKey(profile.id))
            app.connections.profileChanged(profile.id)
            reconnect()
            click("herdr-core")
            screen.until("signed in with the key") {
                connection.status.value == ConnectionStatus.Connected && connection.core.value.let { it != null && it !== before }
            }
        } finally {
            app.keys.delete(key.id)
        }
    }

    /** Signs in anew, and asks for the session. */
    private fun reconnect() {
        ui.onNodeWithContentDescription("More").performClick()
        click("Change session mode")
    }
}
