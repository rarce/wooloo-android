package dev.herdroid.e2e

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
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
import dev.herdroid.data.Transport
import dev.herdroid.herdr.CoreTerminalStream
import dev.herdroid.herdr.RemoteCommand
import dev.herdroid.herdr.TerminalEvent
import dev.herdroid.herdr.TerminalStream
import dev.herdroid.notificationPermissionRule
import dev.herdroid.ssh.CloudflareTunnel
import dev.herdroid.ssh.SshCredential
import dev.herdroid.ssh.SshSession
import dev.herdroid.ssh.channelIo
import dev.herdroid.ssh.closeBounded
import dev.herdroid.terminal.TerminalModel
import dev.herdroid.terminal.TerminalView
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.concurrent.thread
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
            transport = if (args.getString("coreFixtureCloudflare") == "yes") Transport.CLOUDFLARE else Transport.SSH,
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

    /**
     * The network goes while a line is half typed on the terminal's screen, and comes back only after more was typed.
     * By design the app drops what is typed while the terminal is offline: a keyboard gets no text field, and the
     * buttons below the terminal do nothing.
     */
    @Test fun aDroppedConnectionComesBackToTheSameTerminal() = runBlocking {
        assumeTrue("The relay is TCP", profile.transport == Transport.SSH)
        val direct = connected()
        val terminal = checkNotNull(direct.core.value).newTerminal()
        Relay(profile.hostname, profile.port).use { relay ->
            app.connections.disconnect(profile.id)
            app.hosts.upsert(profile.copy(hostname = "127.0.0.1", port = relay.port))
            openScreen(terminal)
            untilOnScreen("a live terminal") { app.connections.get(profile.id)?.let(::live) == true }
            val connection = checkNotNull(app.connections.get(profile.id))
            val before = connection.core.value
            assertTrue(keyboard().types("echo HA"))
            untilOnScreen("echo HA") { "echo HA" in terminalText() }
            other { machine ->
                val watcher = Screen(CoreTerminalStream.open(machine, scope, profile.session, terminal, 80, 24, readOnly = true))
                watcher.shows("echo HA")
                // It gets there, but the app can't know. It must not be typed again.
                relay.dropReplies()
                val keyboard = keyboard()
                assertTrue(keyboard.types("L"))
                watcher.shows("echo HAL")
                assertFalse("echo HAL" in terminalText())
                relay.cut()
                waitForText("Offline")
                untilOnScreen("another try before the network is back") { relay.refused > 0 }
                val taken = keyboard.types("LOST")
                // Late, it would take away what was half typed.
                ui.onNodeWithContentDescription("Control C").performScrollTo().performClick()
                assertTrue("offline until the network is back", connection.status.value != ConnectionStatus.Connected)
                relay.restore()
                untilOnScreen("the terminal back by itself") { live(connection) && connection.core.value !== before }
                assertTrue(keyboard().types("F >> ${output("typed")}; echo END >> ${output("typed")}\r"))
                untilOnScreen("END in the file") { "END" in runBlocking { machine.file("typed") } }
                assertEquals(listOf("HALF", "END"), machine.file("typed"))
                assertFalse("a keyboard types into an offline terminal", taken)
                watcher.stream.close()
            }
        }
    }

    /**
     * Core holds a message while another viewer has a draft in the terminal, up to a minute after their last key. Held
     * here for longer than the 8 s in which the app's other requests to Core give up.
     */
    @Test fun aMessageWaitsForAnotherViewersDraft() = runBlocking {
        val connection = connected()
        val terminal = checkNotNull(connection.core.value).newTerminal()
        val shell = connection.open(terminal, 80, 24)
        // An agent, to Core and the app, that writes down each line that it gets.
        shell.type("bash -c 'printf \"\\033]7501;state=idle:app=claude\\007AGENT_%s\\n\" READY; while read -r line; do echo \"\$line\" >> ${output("got")}; done'\r")
        shell.shows("AGENT_READY")
        shell.stream.close()
        other { machine ->
            val peer = Screen(CoreTerminalStream.open(machine, scope, profile.session, terminal, 80, 24, readOnly = false))
            peer.type("peer draft")
            peer.shows("peer draft")
            openScreen(terminal)
            untilOnScreen("a live terminal, with its agent") {
                live(connection) && connection.snapshot.value?.agentFor(terminal) != null
            }
            ui.onNodeWithContentDescription("Compose prompt").performClick()
            ui.waitUntil(30_000) { ui.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(hasSetTextAction()).performTextInput("held message")
            // Core's minute counts from the last key, and getting here can take long.
            peer.type("s")
            peer.shows("peer drafts")
            ui.onNodeWithContentDescription("Send").performClick()
            val sent = SystemClock.elapsedRealtime()
            val clock = ui.mainClock.currentTime
            do {
                // What the sheet started, its time limits included, goes by the test's clock, which stands still by itself.
                val behind = SystemClock.elapsedRealtime() - sent - (ui.mainClock.currentTime - clock)
                if (behind > 0) ui.mainClock.advanceTimeBy(behind)
                ui.waitForIdle()
                // Neither gone, as when it was delivered, nor ready to be sent again, as when it failed.
                ui.onNode(hasSetTextAction() or hasText("held message")).assertIsNotEnabled()
                ui.onNodeWithContentDescription("Send").assertDoesNotExist()
                ui.onNodeWithText("Delivery unconfirmed", substring = true).assertDoesNotExist()
                assertEquals(emptyList<String>(), machine.file("got"))
            } while (SystemClock.elapsedRealtime() - sent < HELD_MS)
            // The other viewer clears their line.
            peer.type("\u0015")
            untilOnScreen("the message sheet closed") { ui.onAllNodesWithText("held message").fetchSemanticsNodes().isEmpty() }
            untilOnScreen("the message") { runBlocking { machine.file("got") }.isNotEmpty() }
            peer.type("the end\r")
            untilOnScreen("the line after it") { "the end" in runBlocking { machine.file("got") } }
            assertEquals(listOf("held message", "the end"), machine.file("got"))
            peer.stream.close()
        }
    }

    /** Opens the terminal's screen, as a tap on a notification does. */
    private fun openScreen(terminal: String) = ui.runOnUiThread {
        ui.activity.startActivity(
            Intent(ui.activity, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_HOST_ID, profile.id).putExtra(MainActivity.EXTRA_PANE_ID, terminal),
        )
    }

    private fun terminalView(): TerminalView? {
        fun find(view: View): TerminalView? = view as? TerminalView
            ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        return ui.runOnUiThread { find(ui.activity.window.decorView) }
    }

    private fun terminalText() = terminalView()?.model?.screenText().orEmpty()

    /** What a keyboard gets from the terminal's screen to type in it. */
    private fun keyboard(): InputConnection {
        val view = checkNotNull(terminalView())
        return ui.runOnUiThread { checkNotNull(view.onCreateInputConnection(EditorInfo())) { "The terminal takes no text" } }
    }

    private fun InputConnection.types(text: String) = ui.runOnUiThread { commitText(text, 1) }

    /** The terminal's screen takes input: nothing covers it, and it isn't opening. */
    private fun live(connection: HerdrConnection) = connection.status.value == ConnectionStatus.Connected &&
        terminalText().isNotBlank() &&
        ui.onAllNodesWithText("Offline").fetchSemanticsNodes().isEmpty() &&
        ui.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).fetchSemanticsNodes().isEmpty()

    private fun untilOnScreen(what: String, condition: () -> Boolean) = try {
        ui.waitUntil(30_000, condition)
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("Missing: $what. The terminal's screen:\n${terminalText()}", e)
    }

    /** Someone else on the machine, on a connection of their own. */
    private suspend fun other(use: suspend (SshSession) -> Unit) {
        val tunnel = if (profile.transport == Transport.CLOUDFLARE) CloudflareTunnel(profile.hostname) else null
        val ssh = SshSession(profile.hostname, profile.port, profile.username, { _, _ -> profile.hostKeyFingerprints.single() }, tunnel) { false }
        try {
            ssh.connect(SshCredential.Password(requireNotNull(args.getString("coreFixturePassword"))))
            use(ssh)
        } finally {
            ssh.close()
        }
    }

    /** This session's own file: the home directory is the same for every test of a run. */
    private fun output(name: String) = "~/$name-${profile.session}"

    /** The lines of [output], none without that file. */
    private suspend fun SshSession.file(name: String): List<String> {
        val channel = exec("cat ${output(name)} 2>/dev/null")
        return try {
            channel.channelIo { channel.stdout.readBytes() }.decodeToString().lines().filter { it.isNotEmpty() }
        } finally {
            channel.closeBounded()
        }
    }

    /** The network between the app and the machine, which can go away. */
    private class Relay(private val host: String, private val target: Int) : Closeable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val open = mutableSetOf<Socket>()
        private var down = false
        @Volatile private var dropping = false
        @Volatile var refused = 0
            private set
        val port get() = server.localPort

        init {
            thread(isDaemon = true) {
                while (true) {
                    val app = try { server.accept() } catch (_: IOException) { break }
                    thread(isDaemon = true) { serve(app) }
                }
            }
        }

        private fun serve(app: Socket) {
            val machine = Socket()
            synchronized(open) { if (down) refused++ else { open += app; open += machine } }
            try {
                if (synchronized(open) { app !in open }) return
                machine.connect(InetSocketAddress(host, target), 10_000)
                listOf(app, machine).forEach { it.tcpNoDelay = true }
                thread(isDaemon = true) { pass(machine, app) { !dropping } }
                pass(app, machine) { true }
            } catch (_: IOException) {
            } finally {
                app.close()
                machine.close()
            }
        }

        private fun pass(from: Socket, to: Socket, passes: () -> Boolean) = try {
            val buffer = ByteArray(16_384)
            while (true) {
                val count = from.getInputStream().read(buffer)
                if (count < 0) break
                if (passes()) to.getOutputStream().write(buffer, 0, count)
            }
        } catch (_: IOException) {
        } finally {
            from.close()
            to.close()
        }

        /** Until the [cut], what the app sends still gets there. */
        fun dropReplies() { dropping = true }

        fun cut() = synchronized(open) {
            down = true
            open.forEach { it.close() }
            open.clear()
        }

        fun restore() = synchronized(open) {
            dropping = false
            down = false
        }

        override fun close() {
            server.close()
            cut()
        }
    }

    private companion object {
        const val HELD_MS = 12_000L
    }

    /** Signs in anew, and asks for the session. */
    private fun reconnect() {
        ui.onNodeWithContentDescription("More").performClick()
        click("Change session mode")
    }
}
