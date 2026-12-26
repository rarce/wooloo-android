package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import dev.herdroid.ssh.channelIo
import dev.herdroid.ssh.channelReaper
import dev.herdroid.ssh.closeBounded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import java.io.BufferedReader
import java.io.IOException
import java.net.SocketTimeoutException

class CoreRpcException(val kind: String?, message: String) : IOException(message)

/** The server refused a message, as [agent] is asking something that it could answer. */
class AgentAskingException(agent: String) : IOException("$agent is waiting for an answer, so nothing was sent.")

/** Nothing was pressed. */
class KeysNotSentException(why: String, cause: Throwable? = null) : IOException("Not sent: $why", cause)

/** The keys may have been pressed: never press them again on its account. */
class KeysUnconfirmedException(cause: Throwable? = null) : IOException(UNCONFIRMED, cause)

/** The agent may have the message: sending it again could give it twice. */
class MessageUnconfirmedException(cause: Throwable? = null) : IOException(UNCONFIRMED + serverReason(cause), cause)

/** What the server said, if it did: it can tell why, and what to do. */
private fun serverReason(cause: Throwable?) =
    cause?.takeIf { it is CoreRpcException || it is HerdrApiException }?.message?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()

/** What was to be created may be there: creating it again could leave two. */
class CreateUnconfirmedException(cause: Throwable? = null) :
    IOException("Creation unconfirmed. Check whether it's there before trying again.", cause)

/** Core's `unavailable` answers from before it does anything. */
private val NOTHING_DONE = listOf(
    "still starting", "waiting for its new shell", "core is stopping", "no holder:", "has used every terminal id",
    // Another machine, not reached to pass the request on.
    " is unreachable: ", "still connecting to ", " needs a login typed by a person",
)

private const val UNCONFIRMED = "Delivery unconfirmed. Check the terminal output before sending again."
private const val KEYS_LIMIT_MS = 5_000L

/** JSON-RPC client for `herdr-core`, reusing one SSH exec channel across calls. */
class CoreSession(
    private val ssh: RemoteShell,
    private val session: String,
    private val sendLimitMs: Long = 75_000,
) {
    private class RpcConnection(
        val channel: CommandChannel,
        val reader: BufferedReader = channel.stdoutReader(),
        var nextId: Int = 1,
    ) {
        suspend fun request(method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject =
            channel.channelIo {
                val id = nextId++
                channel.writeLine(buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("method", method)
                    put("params", params)
                }.toString())
                val line = reader.readBoundedLine(4 * 1024 * 1024) ?: run {
                    val err = runCatching { channel.stderr.readAtMostBytes(16 * 1024).toString(Charsets.UTF_8).trim() }
                        .getOrDefault("")
                    if (err.contains(RemoteCommand.CORE_NOT_FOUND_MESSAGE)) {
                        throw HerdrNotFoundException("herdr-core (hc) was not found on the remote machine.")
                    }
                    throw IOException(err.ifEmpty { "Core closed the connection" })
                }
                val reply = herdrJson.parseToJsonElement(line).jsonObject
                require(reply["id"]?.jsonPrimitive?.content == id.toString()) { "Unexpected Core reply" }
                reply
            }

        suspend fun call(method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject {
            val reply = request(method, params)
            reply["error"]?.let { err ->
                val obj = err.jsonObject
                val kind = (obj["data"] as? JsonObject)?.let { data ->
                    (data["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                }
                val message = (obj["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: "Core request failed"
                throw CoreRpcException(kind, message)
            }
            return reply.getValue("result").jsonObject
        }
    }

    private val rpcMutex = Mutex()
    @Volatile
    private var rpcConnection: RpcConnection? = null
    @Volatile
    private var closed = false
    private val inFlightLock = Any()
    private val inFlight = HashSet<String>()

    private fun holdInFlight(addresses: Collection<String>) {
        synchronized(inFlightLock) { inFlight.addAll(addresses) }
    }

    private fun releaseInFlight(addresses: Collection<String>) {
        synchronized(inFlightLock) { inFlight.removeAll(addresses.toSet()) }
    }

    private fun snapshotInFlight(): Set<String> =
        synchronized(inFlightLock) { inFlight.toSet() }

    private suspend fun closeRpc() {
        val stale = rpcConnection
        rpcConnection = null
        if (stale != null) {
            withContext(NonCancellable) { stale.channel.closeBounded() }
        }
    }

    fun close() {
        closed = true
        val stale = rpcConnection
        rpcConnection = null
        stale?.channel?.let { channel ->
            channelReaper.launch { runCatching { channel.close(terminateRemote = false) } }
        }
    }

    suspend fun closeBounded() {
        closed = true
        closeRpc()
    }

    private suspend fun <T> withRpc(
        retryable: Boolean,
        timeoutMs: Long,
        timeoutMessage: String = "Core request timed out",
        block: suspend (RpcConnection) -> T,
    ): T = withTimeoutOrNull(timeoutMs) {
        rpcMutex.withLock {
            var attempt = 0
            while (true) {
                if (closed) throw IOException("Core session closed")
                val existing = rpcConnection?.takeIf { it.channel.isOpen }
                if (existing == null && rpcConnection != null) closeRpc()
                val reused = existing != null
                val conn = existing ?: RpcConnection(ssh.exec(RemoteCommand.coreConnect(session))).also {
                    if (closed) {
                        withContext(NonCancellable) { it.channel.closeBounded() }
                        throw IOException("Core session closed")
                    }
                    rpcConnection = it
                }
                try {
                    return@withLock block(conn)
                } catch (e: CoreRpcException) {
                    throw e
                } catch (e: CancellationException) {
                    closeRpc()
                    throw e
                } catch (e: Throwable) {
                    closeRpc()
                    if (retryable && reused && attempt == 0) {
                        attempt++
                        continue
                    }
                    throw e
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("Unreachable")
        }
    } ?: throw SocketTimeoutException(timeoutMessage)

    private suspend fun call(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = 8_000,
        retryable: Boolean = false,
    ): JsonObject = withRpc(
        retryable = retryable,
        timeoutMs = timeoutMs,
        timeoutMessage = if (method == "terminal.send") {
            UNCONFIRMED
        } else {
            "Core request timed out"
        },
    ) { conn ->
        conn.call(method, params)
    }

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
        val foregroundArgv: List<String> = emptyList(),
        val labels: Map<String, String> = emptyMap(),
        val name: String? = null,
        val title: String? = null,
        val argv: List<String> = emptyList(),
        val state: String = "live",
        val status: Status? = null,
        val turn: Long? = null,
        val keep: Boolean = false,
        val reason: String? = null,
        val createdMs: Long? = null,
    ) {
        val currentDirectory: String?
            get() = foregroundCwd?.takeIf { it.startsWith("/") } ?: cwd?.takeIf { it.startsWith("/") }

        val crewId: String?
            get() = labels["crew.project"]?.takeIf { it.isNotEmpty() }
                ?: labels[CoreStructure.HERDR_SPACE_LABEL]?.takeIf { it.isNotEmpty() }
    }

    private fun stringValue(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun intValue(element: JsonElement?): Int? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun longValue(element: JsonElement?): Long? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    private fun boolValue(element: JsonElement?): Boolean? =
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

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
        val foreground = info["foreground"] as? JsonObject
        val foregroundCwd = foreground?.let { stringValue(it["cwd"]) }
        val foregroundArgv = (foreground?.get("argv") as? JsonArray)?.mapNotNull { stringValue(it) }.orEmpty()
        val state = stringValue(info["state"])?.takeIf { it.isNotEmpty() } ?: "live"
        return Terminal(
            address = info.getValue("address").jsonPrimitive.content,
            cols = intValue(info["cols"]),
            rows = intValue(info["rows"]),
            cwd = stringValue(info["cwd"]),
            foregroundCwd = foregroundCwd,
            foregroundArgv = foregroundArgv,
            labels = labels,
            name = stringValue(info["name"]),
            title = stringValue(info["title"]),
            argv = argv,
            state = state,
            status = parseStatus(info),
            turn = longValue(info["turn"]),
            keep = boolValue(info["keep"]) ?: false,
            reason = stringValue(info["reason"]),
            createdMs = longValue(info["created_ms"]),
        )
    }

    suspend fun version(): String? = stringValue(
        call("hello", buildJsonObject { put("generation", 1) }, retryable = true)["version"],
    )?.takeIf { it.isNotEmpty() }

    suspend fun list(): List<Terminal> = call("terminal.list", retryable = true).getValue("terminals").jsonArray.map {
        parseTerminal(it.jsonObject)
    }

    suspend fun terminals(): List<String> = list().map { it.address }

    /**
     * Reads `herdr-app`, optional `wooloo-shared`, and `terminal.list` in order over one channel
     * so every terminal named by a freshly written document is already present in the list.
     */
    suspend fun arrangement(
        remoteHome: String? = null,
        checkoutTop: (String) -> String? = { null },
    ): CoreArrangement = withRpc(retryable = true, timeoutMs = 8_000) { conn ->
        readArrangement(conn, remoteHome, checkoutTop)
    }

    private suspend fun readArrangement(
        conn: RpcConnection,
        remoteHome: String? = null,
        checkoutTop: (String) -> String? = { null },
    ): CoreArrangement {
        fun docReply(reply: JsonObject): Pair<JsonElement?, Int> {
            if (reply["error"] != null) return null to 0
            val result = reply["result"]?.jsonObject ?: return null to 0
            val value = result["value"]?.takeUnless { it is JsonNull }
            val version = intValue(result["version"]) ?: 0
            return value to version
        }

        val (appDoc, appVersion) = docReply(conn.request("doc.get", buildJsonObject { put("name", CoreStructure.HERDR_APP_DOC) }))
        val (metadataDoc, metadataVersion) = docReply(conn.request("doc.get", buildJsonObject { put("name", CoreStructure.WOOLOO_SHARED_DOC) }))
        val terminals = conn.call("terminal.list").getValue("terminals").jsonArray.map { parseTerminal(it.jsonObject) }
        return CoreStructure.reconcileShared(
            appDoc = appDoc,
            metadataDoc = metadataDoc,
            terminals = terminals,
            appVersion = appVersion,
            metadataVersion = metadataVersion,
            remoteHome = remoteHome,
            checkoutTop = checkoutTop,
            excluding = snapshotInFlight(),
        )
    }

    private fun shouldIgnoreEvent(line: String): Boolean {
        val obj = runCatching { herdrJson.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return false
        val payload = (obj["params"] as? JsonObject) ?: obj
        val type = payload["type"]
        return type == null || type is JsonNull || stringValue(type) == "size"
    }

    /** Subscribe before fetching the authoritative list so creation and resize cannot be missed. */
    fun changes(silenceTimeoutMs: Long = 45_000) = flow {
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
                var line: String? = null
                val completed = withTimeoutOrNull(silenceTimeoutMs) {
                    line = channel.channelIo { reader.readBoundedLine(4 * 1024 * 1024) }
                } != null
                if (!completed) throw IOException("Core event stream timed out")
                val nonNullLine = line ?: throw IOException("Core events closed")
                if (!shouldIgnoreEvent(nonNullLine)) emit(Unit)
            }
        } finally {
            channel.closeBounded()
        }
    }.conflate()

    suspend fun read(terminal: String, lines: Int = 100): String = readText(terminal, lines).text

    /**
     * The screen and [lines] of history above it, with what Core says of them. Beware: with lines > 0, Core reads a
     * full-screen program's history by scrolling it ("stitched"), sending it wheel events; with 0 it never does.
     */
    suspend fun readText(terminal: String, lines: Int): CoreRead = readText(terminal) { lines }

    /**
     * The same, with [lines] asked right before each attempt is written: what the pane shows can change while the
     * channel opens, or before a retry.
     */
    suspend fun readText(terminal: String, lines: () -> Int): CoreRead = withRpc(retryable = true, timeoutMs = 8_000) { conn ->
        val asked = lines()
        conn.call("terminal.read", buildJsonObject {
            put("terminal", terminal)
            put("lines", asked)
        }).let { asked to it }
    }.let { (asked, result) ->
        fun field(name: String) = (result[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
        CoreRead(
            asked = asked,
            text = result.getValue("text").jsonPrimitive.content,
            complete = field("complete")?.booleanOrNull,
            how = field("how")?.contentOrNull,
            why = field("why")?.contentOrNull,
        )
    }

    /** Pastes [text] and presses Enter: for a message or a command, not for keys. Refused while the program asks something. */
    suspend fun send(terminal: String, text: String) {
        if (closed) throw IOException("Core session closed")
        // Core can wait up to a minute for another viewer to finish their draft. Run on a
        // dedicated channel so waiting does not block snapshots, reads, or layout mutations.
        unrepeatable(::MessageUnconfirmedException) { sending ->
            withTimeoutOrNull(sendLimitMs) {
                val conn = RpcConnection(ssh.exec(RemoteCommand.coreConnect(session)))
                try {
                    sending()
                    conn.call("terminal.send", buildJsonObject {
                        put("terminal", terminal)
                        put("text", text)
                    })
                } finally {
                    withContext(NonCancellable) { conn.channel.closeBounded() }
                }
            } ?: throw SocketTimeoutException("Core request timed out")
        }
    }

    /**
     * A [request] that must not be repeated if Core may have carried it out: then it ends as [unconfirmed]. From when
     * it says that it's sending, only Core's own refusal tells that nothing was done.
     */
    private suspend fun <T> unrepeatable(
        unconfirmed: (Throwable) -> Exception,
        request: suspend (sending: () -> Unit) -> T,
    ): T {
        var sent = false
        try {
            return request { sent = true }
        } catch (e: Exception) {
            val refused = e is CoreRpcException && !e.mayBeDone()
            if (!sent || refused || e is CancellationException || e is HerdrNotFoundException) throw e
            throw unconfirmed(e)
        }
    }

    /**
     * Core refuses before it does anything, but it also answers `unavailable` once it's done and can't be saved, or
     * lost the machine that it passed the request on to. Only its text tells those from the ones in [NOTHING_DONE].
     * And a kept terminal stays if its start isn't confirmed.
     */
    private fun CoreRpcException.mayBeDone() = when (kind) {
        "unavailable", "internal" -> NOTHING_DONE.none { it in message.orEmpty() }
        "spawn_failed" -> "holder did not answer" in message.orEmpty()
        else -> false
    }

    /**
     * [use]s [terminal] attached for keys, also while its program asks something. Attached before [use] looks at
     * it a last time, so that little passes between that and the keys. On its own channel, closed after.
     */
    internal suspend fun <T> keys(terminal: String, use: suspend (CoreKeys) -> T): T {
        if (closed) throw KeysNotSentException("not connected.")
        var channel: CommandChannel? = null
        try {
            val keys = notSent("the terminal can't be reached") {
                withTimeoutOrNull(KEYS_LIMIT_MS) {
                    CoreAttachment(ssh.exec(RemoteCommand.coreConnect(session)).also { channel = it }, observing = false).openKeys(terminal)
                } ?: throw IOException("timed out")
            }
            return use(object : CoreKeys {
                override suspend fun look() = notSent("the pane can't be read") {
                    withTimeoutOrNull(KEYS_LIMIT_MS) { keys.look() } ?: throw IOException("timed out")
                }
                // To its end, also if the screen that asked goes away: a key half way may be pressed or not.
                override suspend fun press(input: String, answers: Boolean) = withContext(NonCancellable) {
                    try {
                        withTimeoutOrNull(KEYS_LIMIT_MS) { keys.press(input, answers) } ?: throw IOException("timed out")
                    } catch (e: Exception) {
                        throw KeysUnconfirmedException(e)
                    }
                }
            })
        } finally {
            withContext(NonCancellable) { channel?.closeBounded() }
        }
    }

    private suspend fun <T> notSent(why: String, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: HerdrNotFoundException) {
        throw e
    } catch (e: Exception) {
        throw KeysNotSentException("$why (${e.message}).", e)
    }

    suspend fun newTerminal(): String = runTerminal(buildJsonObject {
        put("no_parent", true)
        put("keep", true)
        putJsonObject("labels") { put("herdr.seen", "0") }
    })

    private suspend fun runTerminal(params: JsonObject): String = unrepeatable(::CreateUnconfirmedException) { sending ->
        withRpc(retryable = false, timeoutMs = 8_000) { conn ->
            sending()
            conn.call("terminal.run", params).getValue("address").jsonPrimitive.content
        }
    }

    /** Marks a terminal's latest finished turn as seen (`herdr.seen`) per `labels.md`. */
    suspend fun markSeen(terminal: String): Boolean {
        val record = list().firstOrNull { it.address == terminal } ?: return false
        val turn = record.turn?.takeIf { it > 0L } ?: return false
        val seen = record.labels["herdr.seen"]?.toULongOrNull()
        if (seen != null && seen >= turn.toULong()) return false
        call("terminal.label", buildJsonObject {
            put("terminal", terminal)
            putJsonObject("labels") { put("herdr.seen", turn.toString()) }
        })
        return true
    }

    private class MutableSharedState(
        val arrangement: CoreArrangement,
        val spaces: MutableList<CoreSpace> = arrangement.spaces.toMutableList(),
        val worktrees: MutableMap<String, String> = arrangement.worktrees.toMutableMap(),
        val crewSpaces: MutableMap<String, String> = arrangement.crewSpaces.toMutableMap(),
    ) {
        fun findTab(tabId: String): Pair<Int, Int>? {
            for (s in spaces.indices) {
                val t = spaces[s].tabs.indexOfFirst { it.id == tabId }
                if (t >= 0) return s to t
            }
            return null
        }

        fun findPane(paneId: String): Pair<Int, Int>? {
            for (s in spaces.indices) {
                val t = spaces[s].tabs.indexOfFirst { paneId in it.terminals }
                if (t >= 0) return s to t
            }
            return null
        }

        fun removeTerminal(address: String) {
            for (s in spaces.indices) {
                val space = spaces[s]
                var changed = false
                val nextTabs = space.tabs.mapNotNull { tab ->
                    if (address !in tab.terminals) return@mapNotNull tab
                    changed = true
                    val root = tab.root?.filtered { it != address } ?: return@mapNotNull null
                    tab.copy(root = root, terminals = root.terminals())
                }
                if (changed) spaces[s] = space.copy(tabs = nextTabs)
            }
        }

        fun removeEmptySpaces() {
            val keepUnfiled = CoreStructure.UNFILED_ID in crewSpaces.values
            spaces.removeAll { it.tabs.isEmpty() && !(it.id == CoreStructure.UNFILED_ID && keepUnfiled) }
        }
    }

    private data class MutateResult<T>(val value: T, val renamedTabs: Map<String, String>)

    private suspend fun <T> mutateShared(
        editingApp: ((JsonObject) -> JsonObject)? = null,
        change: (MutableSharedState) -> T,
    ): MutateResult<T> = withRpc(retryable = false, timeoutMs = 15_000) { conn ->
        var conflicts = 0
        while (conflicts < 3) {
            val current = readArrangement(conn)
            if (current.layoutUnreadable) throw CoreLayoutRefusalException.unreadable()
            val state = MutableSharedState(current)
            val result = change(state)
            val openTerminals = current.openTerminals

            val encoded = CoreLayoutEditor.encodeSharedDocuments(
                spacesInput = state.spaces,
                visibleBefore = current.visibleAppSpaces,
                previousAppDoc = current.baseDoc,
                previousMetadataDoc = current.metadataDoc,
                worktrees = state.worktrees,
                crewSpaces = state.crewSpaces,
                openTerminals = openTerminals,
                terminals = current.terminals,
            )
            val finalAppDoc = editingApp?.invoke(encoded.appDoc) ?: encoded.appDoc
            val hasMetadata = encoded.metadataDoc.keys.any { it != "schema" }
            val metaNeedsWrite = encoded.writeMetadata &&
                (current.metadataDoc != null || hasMetadata) &&
                current.metadataDoc != encoded.metadataDoc
            val appNeedsWrite = current.appDoc != finalAppDoc
            if (!metaNeedsWrite && !appNeedsWrite) {
                return@withRpc MutateResult(result, encoded.renamedTabs)
            }

            val placed = state.spaces.flatMapTo(HashSet()) { it.terminals }
            val kept = current.terminals.filter { it.keep }.mapTo(HashSet()) { it.address }
            for (addr in current.adopted) {
                if (addr in placed && addr !in kept) {
                    try {
                        conn.call("terminal.keep", buildJsonObject {
                            put("terminal", addr)
                            put("keep", true)
                        })
                    } catch (e: CoreRpcException) {
                        if (e.kind != "not_found") throw e
                    }
                }
            }

            try {
                if (metaNeedsWrite) {
                    conn.call("doc.set", buildJsonObject {
                        put("name", CoreStructure.WOOLOO_SHARED_DOC)
                        put("value", encoded.metadataDoc)
                        put("version", current.metadataVersion)
                    })
                }
                if (appNeedsWrite) {
                    conn.call("doc.set", buildJsonObject {
                        put("name", CoreStructure.HERDR_APP_DOC)
                        put("value", finalAppDoc)
                        put("version", current.appVersion)
                    })
                }
                return@withRpc MutateResult(result, encoded.renamedTabs)
            } catch (e: CoreRpcException) {
                if (e.kind == "conflict") {
                    conflicts++
                    continue
                }
                throw e
            }
        }
        throw CoreRpcException("conflict", "Another client kept changing the layout. Try again.")
    }

    private suspend fun runShell(spaceId: String, tabId: String?, cwd: String?): String =
        runTerminal(buildJsonObject {
            put("no_parent", true)
            put("keep", true)
            cwd?.takeIf { it.isNotBlank() }?.let { put("cwd", it) }
            putJsonObject("labels") {
                put("herdr.seen", "0")
                if (spaceId == CoreStructure.UNFILED_ID) {
                    put(CoreStructure.WOOLOO_SPACE_LABEL, spaceId)
                } else {
                    put(CoreStructure.HERDR_SPACE_LABEL, spaceId)
                    tabId?.let { put(CoreStructure.HERDR_TAB_LABEL, it) }
                }
            }
        })

    /** Takes back a terminal that found no place, for [cause]. If that fails too, it may still show up. */
    private suspend fun undoCreate(address: String, cause: Throwable): Nothing {
        val undone = withContext(NonCancellable) { runCatching { killTerminals(listOf(address)) }.isSuccess }
        throw if (undone || cause is CancellationException) cause else CreateUnconfirmedException(cause)
    }

    private suspend fun killTerminals(addresses: List<String>) {
        var firstFailure: CoreRpcException? = null
        for (address in addresses) {
            try {
                call("terminal.kill", buildJsonObject { put("terminal", address) })
            } catch (e: CoreRpcException) {
                if (e.kind == "not_found") continue
                if (firstFailure == null) firstFailure = e
            }
        }
        if (firstFailure != null) throw firstFailure
    }

    suspend fun createSpace(name: String?, cwd: String?): String {
        val initial = arrangement()
        if (initial.layoutUnreadable) throw CoreLayoutRefusalException.unreadable()
        val spaceId = CoreLayoutEditor.newSpaceId()
        val tabId = CoreLayoutEditor.newTabId()
        val cleanName = name?.trim()?.takeIf { it.isNotEmpty() }
        val cleanCwd = cwd?.trim()?.takeIf { it.isNotEmpty() }
        val address = runShell(spaceId, tabId, cleanCwd)
        holdInFlight(listOf(address))
        try {
            mutateShared { state ->
                state.removeTerminal(address)
                state.removeEmptySpaces()
                val fallback = cleanCwd?.let { CoreNaming.folderName(it, home = null) } ?: "Space"
                state.spaces += CoreSpace(
                    id = spaceId,
                    name = cleanName ?: fallback,
                    folder = cleanCwd,
                    automaticName = cleanName == null,
                    tabs = listOf(
                        CoreTab(
                            id = tabId,
                            name = null,
                            terminals = listOf(address),
                            root = CoreNode.Terminal(address),
                        ),
                    ),
                )
            }
            return spaceId
        } catch (e: Throwable) {
            undoCreate(address, e)
        } finally {
            releaseInFlight(listOf(address))
        }
    }

    suspend fun createTab(spaceId: String, name: String?, cwd: String? = null): String {
        val before = arrangement()
        if (before.layoutUnreadable) throw CoreLayoutRefusalException.unreadable()
        val destination = before.spaces.firstOrNull { it.id == spaceId }
            ?: throw CoreLayoutRefusalException.spaceClosed()
        val firstAddr = destination.tabs.firstOrNull()?.terminals?.firstOrNull()
        val defaultFolder = before.worktrees[spaceId]
            ?: before.terminals.firstOrNull { it.address == firstAddr }?.currentDirectory
            ?: destination.folder
        val tabId = CoreLayoutEditor.newTabId()
        val cleanName = name?.trim()?.takeIf { it.isNotEmpty() }
        val address = runShell(spaceId, tabId, cwd ?: defaultFolder)
        holdInFlight(listOf(address))
        try {
            mutateShared { state ->
                val sIdx = state.spaces.indexOfFirst { it.id == spaceId }
                if (sIdx < 0) throw CoreLayoutRefusalException.spaceClosed()
                state.removeTerminal(address)
                val target = state.spaces[sIdx]
                state.spaces[sIdx] = target.copy(
                    tabs = target.tabs + CoreTab(
                        id = tabId,
                        name = cleanName,
                        terminals = listOf(address),
                        root = CoreNode.Terminal(address),
                    ),
                )
            }
            return address
        } catch (e: Throwable) {
            undoCreate(address, e)
        } finally {
            releaseInFlight(listOf(address))
        }
    }

    suspend fun splitPane(paneId: String, direction: String): String {
        val before = arrangement()
        if (before.layoutUnreadable) throw CoreLayoutRefusalException.unreadable()
        val loc = before.spaces.firstNotNullOfOrNull { space ->
            space.tabs.firstOrNull { paneId in it.terminals }?.let { space.id to it.id }
        } ?: throw CoreRpcException("not_found", "Pane not found")
        val cwd = before.terminals.firstOrNull { it.address == paneId }?.currentDirectory
        val splitDir = if (direction == "down") SplitDirection.DOWN else SplitDirection.RIGHT
        val newAddress = runShell(loc.first, loc.second, cwd)
        holdInFlight(listOf(newAddress))
        try {
            mutateShared { state ->
                state.removeTerminal(newAddress)
                val (sIdx, tIdx) = state.findPane(paneId)
                    ?: throw CoreRpcException("not_found", "Pane not found")
                val space = state.spaces[sIdx]
                val tab = space.tabs[tIdx]
                val root = (tab.root ?: CoreNode.Terminal(paneId)).splitting(paneId, newAddress, splitDir)
                val updatedTabs = space.tabs.toMutableList()
                updatedTabs[tIdx] = tab.copy(root = root, terminals = root.terminals())
                state.spaces[sIdx] = space.copy(tabs = updatedTabs)
            }
            return newAddress
        } catch (e: Throwable) {
            undoCreate(newAddress, e)
        } finally {
            releaseInFlight(listOf(newAddress))
        }
    }

    suspend fun renameSpace(spaceId: String, name: String) {
        val clean = name.trim()
        mutateShared { state ->
            val sIdx = state.spaces.indexOfFirst { it.id == spaceId }
            if (sIdx < 0) return@mutateShared
            val space = state.spaces[sIdx]
            if (clean.isNotEmpty()) {
                state.spaces[sIdx] = space.copy(name = clean, automaticName = false)
            } else if (spaceId != CoreStructure.UNFILED_ID) {
                val fallback = space.folder?.let { CoreNaming.folderName(it, home = null) } ?: "Space"
                state.spaces[sIdx] = space.copy(name = fallback, automaticName = true)
            }
        }
    }

    suspend fun renameTab(tabId: String, name: String) {
        val clean = name.trim().takeIf { it.isNotEmpty() }
        mutateShared { state ->
            val (sIdx, tIdx) = state.findTab(tabId) ?: return@mutateShared
            val space = state.spaces[sIdx]
            val tabs = space.tabs.toMutableList()
            tabs[tIdx] = tabs[tIdx].copy(name = clean)
            state.spaces[sIdx] = space.copy(tabs = tabs)
        }
    }

    suspend fun renamePane(paneId: String, name: String) {
        var titled = false
        try {
            mutateShared(editingApp = { doc ->
                val (updated, found) = CoreLayoutEditor.setPaneTitle(name, paneId, doc)
                titled = found
                updated
            }) { }
        } catch (_: CoreLayoutRefusalException) {
            // Unreadable layout stays untouched; fall back to wooloo.name label.
        }
        val labelValue = if (titled) "" else name.trim()
        call("terminal.label", buildJsonObject {
            put("terminal", paneId)
            putJsonObject("labels") { put("wooloo.name", labelValue) }
        })
    }

    suspend fun closePane(paneId: String) {
        val current = arrangement()
        if (!CoreStructure.isClosable(paneId, current.appDoc)) {
            throw CoreLayoutRefusalException.notClosable()
        }
        holdInFlight(listOf(paneId))
        try {
            killTerminals(listOf(paneId))
        } finally {
            releaseInFlight(listOf(paneId))
        }
    }

    private suspend fun closeRemoving(selectDoomed: (MutableSharedState) -> Set<String>) {
        var lastDoomed: Set<String> = emptySet()
        val allHeld = LinkedHashSet<String>()
        try {
            mutateShared { state ->
                val releasePrior = lastDoomed
                lastDoomed = emptySet()
                val nextDoomed = selectDoomed(state)
                val stale = releasePrior - nextDoomed
                if (stale.isNotEmpty()) {
                    releaseInFlight(stale)
                    allHeld.removeAll(stale)
                }
                val added = nextDoomed - allHeld
                if (added.isNotEmpty()) {
                    holdInFlight(added)
                    allHeld.addAll(added)
                }
                lastDoomed = nextDoomed
            }
            if (lastDoomed.isNotEmpty()) killTerminals(lastDoomed.toList())
        } finally {
            if (allHeld.isNotEmpty()) releaseInFlight(allHeld)
        }
    }

    suspend fun closeTab(tabId: String) = closeRemoving { state ->
        val (sIdx, tIdx) = state.findTab(tabId) ?: return@closeRemoving emptySet()
        val space = state.spaces[sIdx]
        val tabs = space.tabs.toMutableList()
        val removed = tabs.removeAt(tIdx)
        state.spaces[sIdx] = space.copy(tabs = tabs)
        val live = state.arrangement.terminals.filter { it.state == "live" }.mapTo(HashSet()) { it.address }
        val hidden = CoreStructure.addressesOfTab(tabId, state.arrangement.baseDoc).intersect(live)
        (removed.terminals + hidden).toCollection(LinkedHashSet())
    }

    suspend fun closeSpace(spaceId: String) = closeRemoving { state ->
        val sIdx = state.spaces.indexOfFirst { it.id == spaceId }
        if (sIdx < 0) return@closeRemoving emptySet()
        val removed = state.spaces.removeAt(sIdx)
        val live = state.arrangement.terminals.filter { it.state == "live" }.mapTo(HashSet()) { it.address }
        val hidden = CoreStructure.addressesOfSpace(spaceId, state.arrangement.baseDoc).intersect(live)
        (removed.terminals + hidden).toCollection(LinkedHashSet())
    }
}

/**
 * What terminal.read gave: [complete] is false when part of what was asked for may be missing; [how] is "screen",
 * "history" or "stitched" (a full-screen program read by scrolling it); [why] says why only the screen was read
 * ("working", "blocked" or "error": a full-screen program isn't scrolled then). Null where Core didn't say.
 */
data class CoreRead(val asked: Int, val text: String, val complete: Boolean?, val how: String?, val why: String?)
