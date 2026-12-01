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

    data class Terminal(val address: String, val cols: Int?, val rows: Int?)

    suspend fun list(): List<Terminal> = call("terminal.list").getValue("terminals").jsonArray.map {
        val info = it.jsonObject
        Terminal(info.getValue("address").jsonPrimitive.content,
            info["cols"]?.jsonPrimitive?.intOrNull, info["rows"]?.jsonPrimitive?.intOrNull)
    }

    suspend fun terminals(): List<String> = list().map { it.address }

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
                channel.channelIo { reader.readBoundedLine(4 * 1024 * 1024) } ?: throw IOException("Core events closed")
                emit(Unit)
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
            attachment.run(terminal, cols, rows, onSize, onData) { onReady(attachment) }
        } finally {
            wire.closeBounded()
        }
    }

    suspend fun read(terminal: String): String = call("terminal.read", buildJsonObject {
        put("terminal", terminal)
        put("lines", 100)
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
