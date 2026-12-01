package dev.herdroid.e2e

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import dev.herdroid.notificationPermissionRule
import dev.herdroid.MainActivity
import dev.herdroid.app
import dev.herdroid.data.AuthMethod
import dev.herdroid.data.HostProfile
import dev.herdroid.data.SecretStore
import dev.herdroid.herdr.RemoteCommand
import dev.herdroid.herdr.herdrJson
import dev.herdroid.ssh.SshCredential
import dev.herdroid.ssh.SshSession
import dev.herdroid.ssh.channelIo
import dev.herdroid.ssh.closeBounded
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Opt-in. Use a disposable SSH account and a fresh, empty named Core session for each run. */
class CoreAcceptanceTest {
    @get:Rule(order = 0) val permission = notificationPermissionRule()
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()
    private val args = InstrumentationRegistry.getArguments()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.app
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
        waitForText("Choose a session")
    }

    @After fun cleanUp() {
        if (::profile.isInitialized) {
            app.connections.disconnect(profile.id)
            app.hosts.deleteWithCredentials(profile.id, app.secrets)
        }
    }

    private fun waitForText(value: String, substring: Boolean = false) {
        ui.waitUntil(30_000) {
            ui.onAllNodesWithText(value, substring = substring).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }

    private fun click(value: String) {
        waitForText(value)
        ui.onNodeWithText(value).performClick()
    }

    private fun send(command: String) {
        val editable = hasSetTextAction() and isEnabled()
        ui.waitUntil(10_000) { ui.onAllNodes(editable).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(editable).performTextReplacement(command)
        val submit = hasText("Send") and isEnabled()
        ui.waitUntil(10_000) { ui.onAllNodes(submit).fetchSemanticsNodes().isNotEmpty() }
        // The IME can still be moving the button after replacing a long command on API 26.
        ui.onNode(submit).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    }

    private fun liveView(): dev.herdroid.terminal.TerminalView? {
        fun find(view: android.view.View): dev.herdroid.terminal.TerminalView? {
            if (view is dev.herdroid.terminal.TerminalView) return view
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) find(view.getChildAt(index))?.let { return it }
            }
            return null
        }
        return find(ui.activity.window.decorView)
    }

    private fun waitScreen(marker: String) {
        try {
            ui.waitUntil(30_000) { ui.runOnUiThread { liveView()?.model?.screenText()?.contains(marker) == true } }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Missing $marker in terminal: " + ui.runOnUiThread { liveView()?.model?.screenText() }, e)
        }
    }

    private fun waitAlternate(active: Boolean) {
        ui.waitUntil(15_000) { ui.runOnUiThread { liveView()?.model?.let { synchronized(it.lock) { it.emulator.alternateScreen } } == active } }
    }

    private fun typeLive(data: String) {
        ui.runOnUiThread { org.junit.Assert.assertTrue(checkNotNull(liveView()).sendRaw(data)) }
    }

    @Test fun liveExitRequiresExplicitSelection() {
        click("herdr-core")
        click("New terminal")
        waitForText("t1")
        click("New terminal")
        waitForText("t2")
        click("Live terminal")
        ui.waitUntil(15_000) { ui.runOnUiThread { liveView()?.inputEnabled == true } }
        typeLive("exit\r")
        waitForText("Select a terminal")
        ui.onNodeWithText("t1").assertIsNotSelected()
        ui.runOnUiThread { check(liveView() == null) }
        click("t1")
        ui.waitUntil(15_000) { ui.runOnUiThread { liveView()?.inputEnabled == true } }
        typeLive("echo EXPLICIT\\_TARGET\r")
        waitScreen("EXPLICIT_TARGET")
        typeLive("exit\r")
        waitForText("No live terminals")
        click("Commands")
        ui.onNodeWithText("Send").assertIsNotEnabled()
    }

    @Test fun coreChoiceFromSpaceOpensHostSession() = chooseCoreFromNotification(false)

    @Test fun coreChoiceFromPaneOpensHostSession() = chooseCoreFromNotification(true)

    private fun chooseCoreFromNotification(openPane: Boolean) {
        ui.runOnUiThread {
            val activity = ui.activity
            val intent = android.content.Intent(activity, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_HOST_ID, profile.id)
                .putExtra(MainActivity.EXTRA_WORKSPACE_ID, "w1")
            if (openPane) intent.putExtra(MainActivity.EXTRA_PANE_ID, "p1")
            activity.startActivity(intent)
        }
        val back = if (openPane) "Back" else "Back to spaces"
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription(back).fetchSemanticsNodes().isNotEmpty() }
        click("herdr-core")
        waitForText("New terminal")
        click("New terminal")
        waitForText("t1")
    }

    @Test fun fullScreenProgramsAndFlowControl() {
        click("herdr-core")
        click("New terminal")
        waitForText("t1")
        click("Live terminal")
        ui.waitUntil(15_000) { ui.runOnUiThread { liveView()?.inputEnabled == true } }
        typeLive("head -c 400000 /dev/zero | tr '\\0' ' '; printf '%s%s\\n' CREDIT _OK\r")
        waitScreen("CREDIT_OK")
        typeLive("bash -c 'trap \"echo SLEEP\\_DONE; exit\" INT; echo SLEEP\\_START; sleep 60'\r")
        waitScreen("SLEEP_START")
        click("Ctrl-C")
        waitScreen("SLEEP_DONE")
        typeLive("printf '%s%s\\n' INTERRUPT _OK\r")
        waitScreen("INTERRUPT_OK")
        typeLive("vim -Nu NONE /tmp/mobile-vim-test\r")
        waitAlternate(true)
        typeLive("iEDITED_IN_VIM")
        waitScreen("EDITED_IN_VIM")
        click("Esc")
        typeLive(":wq\r")
        waitAlternate(false)
        typeLive("cat /tmp/mobile-vim-test | sed 's/EDITED/WRITTEN/'\r")
        waitScreen("WRITTEN_IN_VIM")
        typeLive("seq 1 500 | less -P PAGER_READY\r")
        waitAlternate(true)
        waitScreen("PAGER_READY")
        typeLive("G")
        waitScreen("500")
        typeLive("q")
        waitAlternate(false)
        typeLive("printf '%s%s\\n' SHELL _RESTORED\r")
        waitScreen("SHELL_RESTORED")
        val before = ui.runOnUiThread { checkNotNull(liveView()).currentGrid() }
        val grid = ui.runOnUiThread {
            val view = checkNotNull(liveView())
            view.setFontSize(view.fontSize + 4f)
            view.currentGrid()
        }
        check(before != grid)
        typeLive("stty size\r")
        waitScreen("${grid.second} ${grid.first}")
    }

    @Test fun rotatedDisplayResizesLiveTerminal() {
        click("herdr-core")
        click("New terminal")
        waitForText("t1")
        click("Live terminal")
        ui.waitUntil(15_000) { ui.runOnUiThread { liveView()?.inputEnabled == true } }
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val before = ui.runOnUiThread { checkNotNull(liveView()).currentGrid() }
        val rotation = ui.runOnUiThread { checkNotNull(liveView()).display.rotation }
        val next = if (rotation == android.view.Surface.ROTATION_0) android.app.UiAutomation.ROTATION_FREEZE_90
            else android.app.UiAutomation.ROTATION_FREEZE_0
        try {
            check(automation.setRotation(next))
            ui.waitUntil(15_000) { ui.runOnUiThread { liveView()?.currentGrid()?.let { it.first != before.first } == true } }
            val grid = ui.runOnUiThread { checkNotNull(liveView()).currentGrid() }
            typeLive("stty size\r")
            waitScreen("${grid.second} ${grid.first}")
        } finally {
            automation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
        }
    }

    @Test fun watchLeavesSecondViewerInControl() = runBlocking {
        click("herdr-core")
        click("New terminal")
        waitForText("t1")
        val core = checkNotNull(app.connections.get(profile.id)?.core?.value)
        val ready = kotlinx.coroutines.CompletableDeferred<dev.herdroid.herdr.CoreAttachment>()
        val peer = launch(kotlinx.coroutines.Dispatchers.IO) {
            core.attach("t1", 84, 31, false, { _, _ -> }, {}, { ready.complete(it) })
        }
        try {
            val controller = withTimeout(15_000) { ready.await() }
            click("Watch")
            check(controller.type("printf '%s%s\\n' WATCH _READY; stty size\r"))
            waitScreen("WATCH_READY")
            waitScreen("31 84")
            ui.runOnUiThread { org.junit.Assert.assertFalse(checkNotNull(liveView()).sendRaw("unexpected")) }
            controller.resize(92, 34)
            controller.type("stty size; printf '%s%s\\n' PEER _RESIZED\r")
            waitScreen("PEER_RESIZED")
            waitScreen("34 92")
            ui.waitUntil(10_000) { ui.runOnUiThread {
                liveView()?.model?.let { synchronized(it.lock) { it.emulator.cols == 92 && it.emulator.rows == 34 } } == true
            } }
            click("Commands")
            click("Live terminal")
            ui.waitUntil(15_000) { ui.runOnUiThread { liveView()?.inputEnabled == true } }
            typeLive("printf '%s%s\\n' CONTROL _RETURNED\r")
            waitScreen("CONTROL_RETURNED")
        } finally {
            peer.cancel()
        }
    }

    @Test fun emptySessionCreateSwitchSendAndExit() {
        click("herdr-core")
        waitForText("No live terminals")
        ui.onNodeWithText("Send").assertIsNotEnabled()
        click("New terminal")
        waitForText("t1")
        send("printf '%s%s\\n' FIRST _Ω")
        waitForText("FIRST_Ω", true)
        click("New terminal")
        waitForText("t2")
        send("printf '%s%s\\n' SECOND _ñ")
        waitForText("SECOND_ñ", true)
        click("t1")
        waitForText("FIRST_Ω", true)
        ui.onNodeWithText("SECOND_ñ", substring = true).assertDoesNotExist()
        send("exit")
        waitForText("SECOND_ñ", true)
        send("exit")
        waitForText("No live terminals")
        ui.onNodeWithText("Send").assertIsNotEnabled()
    }

    @Test fun cancelRetryAndChangeModeBothWays() {
        ui.onNodeWithText("Herdr TUI").assertIsEnabled()
        click("Cancel")
        click("Retry")
        click("Herdr TUI")
        waitForText("No spaces yet")
        changeMode()
        click("herdr-core")
        waitForText("New terminal")
        changeMode()
        click("Herdr TUI")
        waitForText("No spaces yet")
    }

    @Test fun recreationPreservesSelectedTerminalAndDraft() {
        click("herdr-core")
        click("New terminal")
        waitForText("t1")
        click("New terminal")
        waitForText("t2")
        ui.onNode(hasSetTextAction()).performTextReplacement("unsent draft")
        ui.activityRule.scenario.recreate()
        waitForText("t2")
        ui.onNodeWithText("t2").assertIsSelected()
        ui.onNode(hasSetTextAction()).assertTextContains("unsent draft")
    }

    @Test fun burstOutputAndNextCommand() {
        click("herdr-core")
        click("New terminal")
        waitForText("t1")
        send("seq 1 400; printf '%s%s\\n' BURST _COMPLETE")
        waitForText("BURST_COMPLETE", true)
        send("printf '%s%s\\n' STILL _RESPONSIVE")
        waitForText("STILL_RESPONSIVE", true)
        send("exit")
        waitForText("No live terminals")
    }

    @Test fun authenticationFailureCanBeRetried() {
        click("Cancel")
        val key = SecretStore.passwordKey(profile.id)
        app.secrets.put(key, UUID.randomUUID().toString())
        click("Retry")
        waitForText("Authentication failed")
        ui.onNodeWithText("Choose a session").assertDoesNotExist()
        app.secrets.put(key, requireNotNull(args.getString("coreFixturePassword")))
        click("Retry")
        waitForText("Choose a session")
        ui.onNodeWithText("Herdr TUI · unavailable").assertIsNotEnabled()
        click("herdr-core")
        waitForText("No live terminals")
    }

    @Test fun recoversFromCoreReadFailureWhileSshStaysConnected() {
        val marker = args.getString("coreFixtureReadFailureMarker")
        assumeNotNull(marker)
        require(marker!!.matches(Regex("[a-zA-Z0-9_-]+")))
        click("herdr-core")
        click("New terminal")
        waitForText("t1")
        val connection = checkNotNull(app.connections.get(profile.id))
        val original = checkNotNull(connection.core.value)
        send("echo READY > /tmp/$marker")
        waitForText("Core closed the connection")
        ui.onNode(hasSetTextAction() and isEnabled()).assertDoesNotExist()
        ui.onNodeWithText("Send").assertIsNotEnabled()
        ui.waitUntil(30_000) {
            ui.onAllNodesWithText("Core closed the connection").fetchSemanticsNodes().isEmpty()
        }
        org.junit.Assert.assertSame(original, connection.core.value)
        send("printf '%s%s\\n' READER _RECOVERED")
        waitForText("READER_RECOVERED", true)
        send("exit")
        waitForText("No live terminals")
    }

    @Test fun connectsWithDeviceGeneratedEd25519Key() {
        // This case provisions the test user's authorized_keys inside the disposable Docker fixture.
        org.junit.Assume.assumeTrue(args.getString("coreFixtureAllowTestKey") == "yes")
        val key = app.keys.generateEd25519("core-acceptance")
        try {
            click("herdr-core")
            click("New terminal")
            waitForText("t1")
            val publicKey = RemoteCommand.shellQuote(key.publicKey)
            send("umask 077; mkdir -p ~/.ssh && echo $publicKey >> ~/.ssh/authorized_keys && printf '%s%s\\n' KEY _INSTALLED")
            waitForText("KEY_INSTALLED", true)
            app.hosts.upsert(profile.copy(auth = AuthMethod.KEY, keyId = key.id))
            app.secrets.remove(SecretStore.passwordKey(profile.id))
            app.connections.profileChanged(profile.id)
            changeMode()
            click("herdr-core")
            waitForText("t1")
            send("printf '%s%s\\n' KEY _AUTHENTICATED")
            waitForText("KEY_AUTHENTICATED", true)
        } finally {
            app.keys.delete(key.id)
        }
    }

    @Test fun respectsAnotherViewersDraft() = runBlocking {
        click("herdr-core")
        click("New terminal")
        waitForText("t1")
        val ssh = SshSession(profile.hostname, profile.port, profile.username,
            knownFingerprint = { _, _ -> profile.hostKeyFingerprints.single() }) { false }
        try {
            ssh.connect(SshCredential.Password(requireNotNull(args.getString("coreFixturePassword"))))
            val peer = ssh.exec(RemoteCommand.coreConnect(profile.session))
            try {
                val input = DataInputStream(peer.stdout.buffered())
                val output = DataOutputStream(peer.stdin)
                fun writeFrame(channel: Int, bytes: ByteArray) {
                    output.writeInt(Integer.reverseBytes(channel))
                    output.writeByte(0)
                    output.writeInt(Integer.reverseBytes(bytes.size))
                    output.write(bytes)
                    output.flush()
                }
                val stream = withTimeout(10_000) {
                    peer.channelIo {
                        output.writeBytes("""{"jsonrpc":"2.0","id":1,"method":"hello","params":{"framed":true,"generation":1}}""" + "\n")
                        output.flush()
                        val hello = buildString {
                            while (length < 65536) {
                                val byte = input.readUnsignedByte()
                                if (byte == 10) break
                                append(byte.toChar())
                            }
                        }
                        check(herdrJson.parseToJsonElement(hello).jsonObject.getValue("result").jsonObject["framed"].toString() == "true")
                        writeFrame(0, """{"jsonrpc":"2.0","id":2,"method":"terminal.attach","params":{"terminal":"t1","cols":80,"rows":24}}""".toByteArray())
                        check(input.readInt() == 0 && input.readUnsignedByte() == 0)
                        val length = Integer.reverseBytes(input.readInt())
                        require(length in 1..65536)
                        val reply = ByteArray(length).also(input::readFully).decodeToString()
                        herdrJson.parseToJsonElement(reply).jsonObject.getValue("result").jsonObject.getValue("channel").jsonPrimitive.int
                    }
                }
                peer.channelIo { writeFrame(stream, "echo peer_draft".toByteArray()) }
                waitForText("peer_draft", true)
                send("printf '%s%s\\n' QUEUED _ONCE")
                // Hold the other viewer's draft longer than the old eight-second RPC deadline.
                delay(12_000)
                ui.onNodeWithText("New terminal").assertIsNotEnabled()
                peer.channelIo { writeFrame(stream, byteArrayOf(21, 13)) } // clear the draft, Enter
                waitForText("QUEUED_ONCE", true)
                val idle = hasSetTextAction() and isEnabled()
                ui.waitUntil(15_000) { ui.onAllNodes(idle).fetchSemanticsNodes().isNotEmpty() }
                val draft = ui.onNode(idle).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText]
                org.junit.Assert.assertEquals("The app acknowledged delivery and cleared the draft", "", draft.text)
                ui.onNodeWithText("Core request timed out").assertDoesNotExist()
            } finally {
                peer.closeBounded()
            }
        } finally {
            ssh.close()
        }
    }

    private fun changeMode() {
        ui.onNodeWithContentDescription("More").performClick()
        click("Change session mode")
        waitForText("Choose a session")
    }

    @Test fun reconnectToLiveVim() {
        val marker = args.getString("coreFixtureDropMarker")
        assumeNotNull(marker)
        require(marker!!.matches(Regex("[a-zA-Z0-9_-]+")))
        click("herdr-core")
        click("New terminal")
        waitForText("t1")
        click("Live terminal")
        ui.waitUntil(15_000) { ui.runOnUiThread { liveView()?.inputEnabled == true } }
        val connection = checkNotNull(app.connections.get(profile.id))
        val original = checkNotNull(connection.core.value)
        typeLive("vim -Nu NONE /tmp/reconnect-test\r")
        waitAlternate(true)
        typeLive("iUNSAVED_BUFFER\u001b")
        waitScreen("UNSAVED_BUFFER")
        typeLive(":call writefile(['READY'], '/tmp/$marker')\r")
        ui.waitUntil(45_000) { connection.core.value?.let { it !== original } == true }
        ui.waitUntil(15_000) { ui.runOnUiThread { liveView()?.inputEnabled == true } }
        waitScreen("UNSAVED_BUFFER")
        typeLive(":wq\r")
        waitAlternate(false)
        typeLive("sed 's/UNSAVED/RECOVERED/' /tmp/reconnect-test\r")
        waitScreen("RECOVERED_BUFFER")
    }

    @Test fun reconnectAfterSshInterruption() {
        val marker = args.getString("coreFixtureDropMarker")
        assumeNotNull(marker)
        require(marker!!.matches(Regex("[a-zA-Z0-9_-]+")))
        click("herdr-core")
        click("New terminal")
        waitForText("t1")
        click("New terminal")
        waitForText("t2")
        val connection = checkNotNull(app.connections.get(profile.id))
        val original = checkNotNull(connection.core.value)
        send("echo READY > /tmp/$marker")
        ui.waitUntil(45_000) { connection.core.value?.let { it !== original } == true }
        waitForText("t2")
        ui.onNodeWithText("t2").assertIsSelected()
        send("printf '%s%s\\n' AFTER _RECONNECT")
        waitForText("AFTER_RECONNECT", true)
        send("exit")
        ui.waitUntil(30_000) { ui.onAllNodesWithText("t2").fetchSemanticsNodes().isEmpty() }
        send("exit")
        waitForText("No live terminals")
    }
}
