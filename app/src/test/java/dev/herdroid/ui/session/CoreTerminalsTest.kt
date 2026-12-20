package dev.herdroid.ui.session

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.herdroid.herdr.CoreSession
import dev.herdroid.herdr.CoreStructure
import dev.herdroid.herdr.herdrJson
import dev.herdroid.herdr.toSessionSnapshot
import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class CoreTerminalsTest {
    @get:Rule val compose = createComposeRule()

    private class FakeCoreShell(
        appDocJson: String?,
        terminalsJson: String,
        private val reads: Map<String, String> = emptyMap(),
    ) : RemoteShell {
        private val compactAppDoc = appDocJson?.let { herdrJson.parseToJsonElement(it).toString() }
        private val compactTerminals = herdrJson.parseToJsonElement(terminalsJson).toString()
        override val isConnected = true
        override fun close() = Unit

        override suspend fun exec(command: String): CommandChannel = FakeChannel()

        private inner class FakeChannel : CommandChannel {
            private val queue = LinkedBlockingQueue<Int>()
            @Volatile private var open = true
            private val lineBuffer = ByteArrayOutputStream()

            override val isOpen get() = open
            override val stderr: InputStream = ByteArray(0).inputStream()

            override val stdout: InputStream = object : InputStream() {
                override fun read(): Int {
                    val b = queue.take()
                    return if (b < 0) -1 else b
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (len == 0) return 0
                    val first = read()
                    if (first == -1) return -1
                    b[off] = first.toByte()
                    var count = 1
                    while (count < len) {
                        val next = queue.peek() ?: break
                        if (next < 0) break
                        queue.poll()
                        b[off + count] = next.toByte()
                        count++
                    }
                    return count
                }
            }

            override val stdin: OutputStream = object : OutputStream() {
                override fun write(b: Int) {
                    if (b == '\n'.code) {
                        val line = lineBuffer.toByteArray().decodeToString()
                        lineBuffer.reset()
                        handleLine(line)
                    } else {
                        lineBuffer.write(b)
                    }
                }
            }

            private fun emitLine(line: String) {
                for (byte in (line + "\n").toByteArray()) {
                    queue.put(byte.toInt() and 0xFF)
                }
            }

            private fun handleLine(line: String) {
                val req = runCatching { herdrJson.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
                val id = req["id"]?.jsonPrimitive?.content ?: "1"
                val method = req["method"]?.jsonPrimitive?.content ?: return
                val params = req["params"]?.jsonObject
                when (method) {
                    "doc.get" -> {
                        val name = params?.get("name")?.jsonPrimitive?.content
                        val value = if (name == "herdr-app" && compactAppDoc != null) compactAppDoc else "null"
                        emitLine("""{"jsonrpc":"2.0","id":$id,"result":{"version":1,"value":$value}}""")
                    }
                    "terminal.list" -> emitLine("""{"jsonrpc":"2.0","id":$id,"result":{"terminals":$compactTerminals}}""")
                    "terminal.read" -> {
                        val addr = params?.get("terminal")?.jsonPrimitive?.content.orEmpty()
                        val text = reads[addr] ?: ""
                        emitLine(buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", id.toInt())
                            put("result", buildJsonObject { put("text", text) })
                        }.toString())
                    }
                    "events.subscribe" -> emitLine("""{"jsonrpc":"2.0","id":$id,"result":{"seq":1,"terminals":[]}}""")
                }
            }

            override fun close() {
                open = false
                queue.put(-1)
            }
        }
    }

    @Test fun displaysOfficialSpaceNamesAndFiltersTerminalsBySelectedSpace() {
        val appDoc = """
            {
              "spaces": [
                {
                  "id": "sp-mobile",
                  "name": "",
                  "folder": "/src/initial",
                  "tabs": [{"id": "tb1", "name": "Build", "root": {"type": "block", "content": {"terminal": "t1"}}}]
                },
                {
                  "id": "sp-api",
                  "name": "API Server",
                  "folder": "/src/api",
                  "tabs": [{"id": "tb2", "root": {"type": "block", "content": {"terminal": "t2"}}}]
                }
              ]
            }
        """.trimIndent()
        val terminals = """
            [
              {"address":"t1","cwd":"/src/initial","foreground":{"cwd":"/src/wooloo-mobile"}},
              {"address":"t2","cwd":"/src/api"},
              {"address":"t3","cwd":"/tmp"}
            ]
        """.trimIndent()
        val shell = FakeCoreShell(appDoc, terminals, reads = mapOf("t1" to "MOBILE_OUTPUT", "t2" to "API_OUTPUT"))

        compose.setContent {
            WoolooMobileTheme {
                CoreTerminals(CoreSession(shell, "default"))
            }
        }

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("wooloo-mobile").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("wooloo-mobile").assertIsSelected()
        compose.onNodeWithText("API Server").assertIsNotSelected()
        compose.onNodeWithText("Unfiled").assertIsNotSelected()
        compose.onNodeWithText("t1").assertIsSelected()
        compose.onNodeWithText("Build").assertExists()
        compose.onNodeWithText("t2").assertDoesNotExist()
        // The output comes from its own terminal.read, which can answer after the list has rendered.
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("MOBILE_OUTPUT").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("API Server").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("API_OUTPUT").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("t2").assertIsSelected()
        compose.onNodeWithText("t1").assertDoesNotExist()

        compose.onNodeWithText("Live terminal").performClick()
        compose.onNodeWithText("wooloo-mobile").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Select a terminal").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("t1").assertIsNotSelected()
    }

    @Test fun singleUnfiledSessionKeepsCompactLayoutWithoutSpaceRow() {
        val shell = FakeCoreShell(
            appDocJson = null,
            terminalsJson = """[{"address":"t1","cwd":"/tmp"}]""",
            reads = mapOf("t1" to "UNFILED_OUT"),
        )

        compose.setContent {
            WoolooMobileTheme {
                CoreTerminals(CoreSession(shell, "default"))
            }
        }

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("UNFILED_OUT").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("t1").assertIsSelected()
        compose.onNodeWithText("Unfiled").assertDoesNotExist()
    }

    @Test fun scopedSpaceHidesSpaceChipRowAndShowsOnlyItsTerminals() {
        val appDoc = """
            {
              "spaces": [
                {"id": "sp-mobile", "name": "wooloo-mobile", "tabs": [{"id": "tb1", "root": {"type": "block", "content": {"terminal": "t1"}}}]},
                {"id": "sp-api", "name": "API Server", "tabs": [{"id": "tb2", "name": "Server", "root": {"type": "block", "content": {"terminal": "t2"}}}]}
              ]
            }
        """.trimIndent()
        val terminals = """[{"address":"t1","cwd":"/src/mobile"},{"address":"t2","cwd":"/src/api"}]"""
        val shell = FakeCoreShell(appDoc, terminals, reads = mapOf("t1" to "MOBILE", "t2" to "API_SCOPED"))

        compose.setContent {
            WoolooMobileTheme {
                CoreTerminals(CoreSession(shell, "default"), initialSpaceId = "sp-api")
            }
        }

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("API_SCOPED").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("wooloo-mobile").assertDoesNotExist()
        compose.onNodeWithText("API Server").assertDoesNotExist()
        compose.onNodeWithText("Server").assertExists()
        compose.onNodeWithText("t2").assertIsSelected()
        compose.onNodeWithText("t1").assertDoesNotExist()
    }

    @Test fun coreSnapshotRendersSpacesListWithMiniaturesAndNoSpaceActionsMenu() {
        val appDoc = herdrJson.parseToJsonElement(
            """
            {
              "spaces": [
                {
                  "id": "sp-1",
                  "name": "contaflow",
                  "tabs": [
                    {
                      "id": "tb-1",
                      "root": {
                        "type": "row",
                        "children": [
                          {"type": "block", "content": {"terminal": "t1"}},
                          {"type": "block", "content": {"terminal": "t2"}}
                        ]
                      }
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        val terminals = listOf(
            CoreSession.Terminal(
                "t1", 80, 24,
                labels = mapOf("herdr.seen" to "1"),
                status = CoreSession.Status(state = "done", app = "claude-code"),
                turn = 2,
            ),
            CoreSession.Terminal(
                "t2", 80, 24,
                status = CoreSession.Status(state = "working", app = "claude-code"),
                turn = 1,
            ),
        )
        val snapshot = CoreStructure.reconcileShared(appDoc, null, terminals).toSessionSnapshot("0.1.23")
        var opened: String? = null

        compose.setContent {
            WoolooMobileTheme {
                SpacesContent(
                    snapshot = snapshot,
                    onOpenSpace = { opened = it },
                    onSpaceAction = null,
                    details = { Box(Modifier.fillMaxWidth()) { Text("HostDetails") } },
                )
            }
        }

        compose.onNodeWithText("contaflow").assertIsDisplayed()
        compose.onNodeWithText("Claude Code is done").assertIsDisplayed()
        compose.onNodeWithContentDescription("Active tab layout of contaflow").assertExists()
        compose.onNodeWithContentDescription("Actions for contaflow").assertDoesNotExist()
        val spaceRowBottom = compose.onNode(hasClickAction() and hasText("contaflow"))
            .fetchSemanticsNode().boundsInRoot.bottom
        val detailsTop = compose.onNodeWithText("HostDetails").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Expected 12.dp gap between Spaces and details, got ${detailsTop - spaceRowBottom}px",
            detailsTop - spaceRowBottom >= with(compose.density) { 11.dp.toPx() })
        compose.onNodeWithText("contaflow").performClick()
        assertEquals("sp-1", opened)
    }
}
