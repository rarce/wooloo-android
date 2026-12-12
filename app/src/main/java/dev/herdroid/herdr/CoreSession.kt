package dev.herdroid.herdr

import dev.herdroid.ssh.RemoteShell
import dev.herdroid.ssh.channelIo
import dev.herdroid.ssh.closeBounded
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import java.io.IOException
import java.net.SocketTimeoutException

/** Each plain JSON-RPC call runs on its own exec channel on the authenticated SSH transport. */
class CoreSession(private val ssh: RemoteShell, private val session: String) {
    private suspend fun call(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = 8_000,
    ): JsonObject =
        withTimeoutOrNull(timeoutMs) {
            val channel = ssh.exec(RemoteCommand.coreConnect(session))
            try {
                channel.channelIo {
                    channel.writeLine(buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", 1)
                        put("method", method)
                        put("params", params)
                    }.toString())
                    val line = channel.stdoutReader().readBoundedLine(4 * 1024 * 1024)
                        ?: throw IOException("Core closed the connection")
                    val reply = herdrJson.parseToJsonElement(line).jsonObject
                    require(reply["id"]?.jsonPrimitive?.content == "1") { "Unexpected Core reply" }
                    reply["error"]?.let { throw IOException(it.jsonObject["message"]?.jsonPrimitive?.content ?: "Core request failed") }
                    reply.getValue("result").jsonObject
                }
            } finally {
                channel.closeBounded()
            }
        } ?: throw SocketTimeoutException(
            if (method == "terminal.send") "Delivery unconfirmed. Check the terminal output before sending again."
            else "Core request timed out",
        )

    data class Status(
        val state: String,
        val app: String? = null,
        val msg: String? = null,
        val title: String? = null,
    )

    data class Terminal(
        val address: String,
        val cols: Int?,
        val rows: Int?,
        val cwd: String? = null,
        val foregroundCwd: String? = null,
        val labels: Map<String, String> = emptyMap(),
        val name: String? = null,
        val title: String? = null,
        val argv: List<String> = emptyList(),
        val state: String = "live",
        val status: Status? = null,
        val turn: Long? = null,
    ) {
        val currentDirectory: String?
            get() = foregroundCwd?.takeIf { it.startsWith("/") } ?: cwd?.takeIf { it.startsWith("/") }
    }

    private fun stringValue(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun intValue(element: JsonElement?): Int? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun longValue(element: JsonElement?): Long? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    private fun parseStatus(info: JsonObject): Status? {
        val raw = info["status"] ?: return null
        if (raw is JsonObject) {
            val state = stringValue(raw["state"])?.takeIf { it.isNotEmpty() } ?: return null
            return Status(
                state = state,
                app = stringValue(raw["app"])?.takeIf { it.isNotEmpty() },
                msg = stringValue(raw["msg"])?.takeIf { it.isNotEmpty() },
                title = stringValue(raw["title"])?.takeIf { it.isNotEmpty() },
            )
        }
        val state = stringValue(raw)?.takeIf { it.isNotEmpty() } ?: return null
        return Status(state = state, app = stringValue(info["agent"])?.takeIf { it.isNotEmpty() })
    }

    private fun parseTerminal(info: JsonObject): Terminal {
        val labels = (info["labels"] as? JsonObject)?.mapNotNull { (key, value) ->
            stringValue(value)?.let { key to it }
        }?.toMap().orEmpty()
        val argv = (info["argv"] as? JsonArray)?.mapNotNull { stringValue(it) }.orEmpty()
        val foregroundCwd = (info["foreground"] as? JsonObject)?.let { stringValue(it["cwd"]) }
        val state = stringValue(info["state"])?.takeIf { it.isNotEmpty() } ?: "live"
        return Terminal(
            address = info.getValue("address").jsonPrimitive.content,
            cols = intValue(info["cols"]),
            rows = intValue(info["rows"]),
            cwd = stringValue(info["cwd"]),
            foregroundCwd = foregroundCwd,
            labels = labels,
            name = stringValue(info["name"]),
            title = stringValue(info["title"]),
            argv = argv,
            state = state,
            status = parseStatus(info),
            turn = longValue(info["turn"]),
        )
    }

    suspend fun version(): String? = stringValue(
        call("hello", buildJsonObject { put("generation", 1) })["version"],
    )?.takeIf { it.isNotEmpty() }

    suspend fun list(): List<Terminal> = call("terminal.list").getValue("terminals").jsonArray.map {
        parseTerminal(it.jsonObject)
    }

    suspend fun terminals(): List<String> = list().map { it.address }

    /**
     * Reads `herdr-app`, optional `wooloo-shared`, and `terminal.list` in order over one channel
     * so every terminal named by a freshly written document is already present in the list.
     */
    suspend fun arrangement(): CoreArrangement =
        withTimeoutOrNull(8_000) {
            val channel = ssh.exec(RemoteCommand.coreConnect(session))
            try {
                channel.channelIo {
                    val reader = channel.stdoutReader()
                    fun rpc(id: Int, method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject {
                        channel.writeLine(buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", id)
                            put("method", method)
                            put("params", params)
                        }.toString())
                        val line = reader.readBoundedLine(4 * 1024 * 1024)
                            ?: throw IOException("Core closed the connection")
                        val reply = herdrJson.parseToJsonElement(line).jsonObject
                        require(reply["id"]?.jsonPrimitive?.content == id.toString()) { "Unexpected Core reply" }
                        return reply
                    }

                    fun docValue(reply: JsonObject): JsonElement? {
                        if (reply["error"] != null) return null
                        return reply["result"]?.jsonObject?.get("value")?.takeUnless { it is JsonNull }
                    }

                    val appDoc = docValue(rpc(1, "doc.get", buildJsonObject { put("name", CoreStructure.HERDR_APP_DOC) }))
                    val metadataDoc = docValue(rpc(2, "doc.get", buildJsonObject { put("name", CoreStructure.WOOLOO_SHARED_DOC) }))
                    val listReply = rpc(3, "terminal.list")
                    listReply["error"]?.let {
                        throw IOException(it.jsonObject["message"]?.jsonPrimitive?.content ?: "Core request failed")
                    }
                    val terminals = listReply.getValue("result").jsonObject
                        .getValue("terminals").jsonArray.map { parseTerminal(it.jsonObject) }
                    CoreStructure.reconcileShared(appDoc, metadataDoc, terminals)
                }
            } finally {
                channel.closeBounded()
            }
        } ?: throw SocketTimeoutException("Core request timed out")

    private fun isHeartbeat(line: String): Boolean {
        val obj = runCatching { herdrJson.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return false
        val payload = (obj["params"] as? JsonObject) ?: obj
        val type = payload["type"]
        return type == null || type is JsonNull
    }

    /** Subscribe before fetching the authoritative list so creation and resize cannot be missed. */
    fun changes() = flow {
        val channel = ssh.exec(RemoteCommand.coreConnect(session))
        try {
            val reader = channel.stdoutReader()
            withTimeoutOrNull(10_000) {
                channel.channelIo {
                    channel.writeLine("""{"jsonrpc":"2.0","id":1,"method":"events.subscribe","params":{}}""")
                    val line = reader.readBoundedLine(4 * 1024 * 1024) ?: throw IOException("Core events closed")
                    require("result" in herdrJson.parseToJsonElement(line).jsonObject) { "Core events unavailable" }
                }
            } ?: throw IOException("Core event subscription timed out")
            emit(Unit)
            while (true) {
                val line = channel.channelIo { reader.readBoundedLine(4 * 1024 * 1024) }
                    ?: throw IOException("Core events closed")
                if (!isHeartbeat(line)) emit(Unit)
            }
        } finally {
            channel.closeBounded()
        }
    }.conflate()

    suspend fun attach(
        terminal: String, cols: Int, rows: Int, observe: Boolean,
        onSize: (Int, Int) -> Unit, onData: (ByteArray) -> Unit, onReady: (CoreAttachment) -> Unit,
    ) {
        val wire = ssh.exec(RemoteCommand.coreConnect(session))
        try {
            val attachment = CoreAttachment(wire, observe)
            attachment.run(terminal, cols, rows, { c, r -> onSize(c, r) }, { b -> onData(b) }, { onReady(attachment) })
        } finally {
            wire.closeBounded()
        }
    }

    suspend fun read(terminal: String, lines: Int = 100): String = call("terminal.read", buildJsonObject {
        put("terminal", terminal)
        put("lines", lines)
    }).getValue("text").jsonPrimitive.content

    suspend fun send(terminal: String, text: String) {
        // Core can wait up to a minute for another viewer to finish their draft.
        call("terminal.send", buildJsonObject {
            put("terminal", terminal)
            put("text", text)
        }, timeoutMs = 75_000)
    }

    suspend fun newTerminal(): String = call("terminal.run", buildJsonObject {
        put("no_parent", true)
    }).getValue("address").jsonPrimitive.content
}
