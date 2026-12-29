package dev.herdroid.connection

import dev.herdroid.data.AuthMethod
import dev.herdroid.data.HostProfile
import dev.herdroid.data.KnownHost
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SecretReadException
import dev.herdroid.data.SessionMode
import dev.herdroid.data.Transport
import dev.herdroid.data.RemoteContextKey
import dev.herdroid.data.remoteContextKey
import dev.herdroid.herdr.AgentAskingException
import dev.herdroid.terminal.KeptImages
import dev.herdroid.terminal.KittySnapshot
import dev.herdroid.terminal.TerminalEmulator
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.DirListing
import dev.herdroid.herdr.HerdrApi
import dev.herdroid.herdr.HerdrApiException
import dev.herdroid.herdr.HerdrNotFoundException
import dev.herdroid.herdr.AgentQuotaProbe
import dev.herdroid.herdr.HostProbe
import dev.herdroid.herdr.HostSample
import dev.herdroid.herdr.RemoteCommand
import dev.herdroid.herdr.readBoundedLine
import dev.herdroid.herdr.readBoundedBytes
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.TerminalStream
import dev.herdroid.ssh.CloudflareTunnel
import dev.herdroid.ssh.CloudflareTunnelException
import dev.herdroid.ssh.HostKeyChallenge
import dev.herdroid.ssh.HostKeyRejectedException
import dev.herdroid.ssh.SshAuthException
import dev.herdroid.ssh.SshCredential
import dev.herdroid.ssh.SshSession
import dev.herdroid.ssh.RemoteShell
import dev.herdroid.demo.DemoShell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.math.min
import dev.herdroid.herdr.CoreRpcException
import dev.herdroid.herdr.CoreSession
import dev.herdroid.herdr.CoreTerminalStream
import dev.herdroid.herdr.toSessionSnapshot
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import dev.herdroid.ssh.closeBounded
import dev.herdroid.ssh.channelIo

enum class FailureKind { SECURE_STORAGE, AUTH, HOST_KEY, HERDR_MISSING, SERVER_DOWN, OUTDATED, NETWORK, OTHER }

sealed interface ConnectionStatus {
    data object Idle : ConnectionStatus
    data class Connecting(val step: String) : ConnectionStatus
    data object Connected : ConnectionStatus
    data class Reconnecting(val attempt: Int, val reason: String, val retryAtMs: Long) : ConnectionStatus
    data class Failed(val kind: FailureKind, val message: String) : ConnectionStatus
}

/** Snapshot freshness is independent of the SSH transport and live terminals. */
data class SnapshotHealth(
    val stale: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
)

sealed interface UserPrompt {
    data class Mode(val available: Set<SessionMode>, val answer: CompletableDeferred<SessionMode?>) : UserPrompt

    data class HostKey(
        val challenge: HostKeyChallenge,
        val answer: CompletableDeferred<Boolean>,
    ) : UserPrompt

    data class Password(
        val target: String,
        val answer: CompletableDeferred<PasswordAnswer?>,
    ) : UserPrompt
}

data class PasswordAnswer(val password: String, val remember: Boolean) {
    override fun toString() = "PasswordAnswer(remember=$remember)"
}

/** An agent that changed into a state the user probably cares about. */
data class AgentAlert(
    val hostId: String,
    val hostName: String,
    val agent: AgentInfo,
    val workspaceLabel: String?,
)

/**
 * Everything about one live connection to one herdr server: SSH transport, cached session
 * snapshot kept fresh by event subscriptions, automatic reconnect, and agent alerts.
 *
 * Follows herdr's recommended client recovery model: events are invalidation signals and the
 * authoritative state always comes from `session.snapshot`.
 */
class HerdrConnection(
    initialProfile: HostProfile,
    private val deps: ConnectionDeps,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile var profile: HostProfile = initialProfile
        private set

    private val _status = MutableStateFlow<ConnectionStatus>(ConnectionStatus.Idle)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    /** Images of terminals that were open, for when they are opened again. */
    val keptImages = KeptImages()

    private val _core = MutableStateFlow<CoreSession?>(null)
    val core = _core.asStateFlow()

    private val _snapshot = MutableStateFlow<SessionSnapshot?>(null)
    val snapshot: StateFlow<SessionSnapshot?> = _snapshot.asStateFlow()

    private val _snapshotHealth = MutableStateFlow(SnapshotHealth())
    val snapshotHealth: StateFlow<SnapshotHealth> = _snapshotHealth.asStateFlow()
    private val snapshotRefreshLock = Mutex()

    private val _prompt = MutableStateFlow<UserPrompt?>(null)
    val prompt: StateFlow<UserPrompt?> = _prompt.asStateFlow()

    private val _alerts = MutableSharedFlow<AgentAlert>(extraBufferCapacity = 16)
    val alerts: SharedFlow<AgentAlert> = _alerts.asSharedFlow()

    @Volatile
    private var transport: ActiveTransport? = null
    private data class ActiveTransport(val ssh: RemoteShell, val profile: HostProfile)
    private val ssh: RemoteShell? get() = transport?.ssh
    /** Captured configuration owned by the current transport; check status before using it. */
    val activeProfile: HostProfile? get() = transport?.profile
    private val _remoteContext = MutableStateFlow<RemoteContextKey?>(null)
    /** What [snapshot] came from, also while offline: an edited [profile] only counts once it reconnects. */
    internal val remoteContext: StateFlow<RemoteContextKey?> = _remoteContext.asStateFlow()
    // The API generation and its cached state must change as one transaction.
    // Readers perform network work outside this lock, then validate at commit time.
    private val remoteStateLock = Any()

    @Volatile
    var api: HerdrApi? = null
        private set

    val activeSource: Any? get() = api ?: _core.value

    @Volatile
    private var coreVersion: String = ""

    /** The remote user's home directory, used to expand `~` (herdr's raw API wants absolute paths). */
    @Volatile
    var remoteHome: String? = null
        private set

    private var refreshJob: Job? = null
    @Volatile private var forceModePrompt = false
    @Volatile private var sessionModeOverride: SessionMode? = null
    private val lifecycle = RestartableJob(scope, interrupt = {
        _prompt.value?.let { cancelPrompt(it) }
        closeTransport()
    }) {
        try { connectionLoop() } finally {
            _prompt.value?.let { cancelPrompt(it) }
            closeTransport()
        }
    }
    private val refreshRequests = Channel<Unit>(Channel.CONFLATED)
    private val subscribedPanes = MutableStateFlow<Set<String>>(emptySet())

    val isLive: Boolean get() = _status.value == ConnectionStatus.Connected

    @Synchronized
    fun start() {
        if (refreshJob != null) return
        refreshJob = scope.launch { refreshWorker() }
        lifecycle.restart()
    }

    /** Retry immediately, after the previous connection loop has released its resources. */
    fun retryNow() { lifecycle.restart() }

    /** Reconnect and prompt the user to pick between herdr TUI and herdr-core. */
    fun switchSessionMode() {
        forceModePrompt = true
        lifecycle.restart()
    }

    fun updateProfile(updated: HostProfile) {
        if (updated.sessionMode != profile.sessionMode) sessionModeOverride = null
        profile = updated
    }

    fun shutdown() {
        sessionModeOverride = null
        // First, so what fails because of the rest finds the loop cancelled and publishes nothing.
        scope.cancel()
        _prompt.value?.let { cancelPrompt(it) }
        closeTransport()
        _status.value = ConnectionStatus.Idle
    }

    fun requestRefresh() {
        refreshRequests.trySend(Unit)
    }

    fun answer(prompt: UserPrompt, accepted: Boolean, password: PasswordAnswer? = null) {
        when (prompt) {
            is UserPrompt.Mode -> prompt.answer.complete(null)
            is UserPrompt.HostKey -> prompt.answer.complete(accepted)
            is UserPrompt.Password -> prompt.answer.complete(if (accepted) password else null)
        }
        _prompt.compareAndSet(prompt, null)
    }

    /** Runs an API action, then refreshes the snapshot. */
    suspend fun <T> action(block: suspend HerdrApi.() -> T): Result<T> {
        val api = api ?: return Result.failure(IllegalStateException("Not connected"))
        val result = runCatching { api.block() }
        if (result.exceptionOrNull() is CancellationException) throw result.exceptionOrNull()!!
        requestRefresh()
        return result
    }

    private suspend fun <T> coreAction(block: suspend CoreSession.() -> T): Result<T> {
        val coreSession = _core.value ?: return Result.failure(IllegalStateException("Not connected"))
        val result = runCatching { coreSession.block() }
        if (result.exceptionOrNull() is CancellationException) throw result.exceptionOrNull()!!
        requestRefresh()
        return result
    }

    suspend fun createWorkspace(label: String, cwd: String?): Result<Unit> {
        val expanded = cwd?.let(::expandPath)
        return if (api != null) action { createWorkspace(label, expanded); Unit }
        else coreAction { createSpace(label, expanded); Unit }
    }

    suspend fun createTab(workspaceId: String, label: String): Result<Unit> =
        if (api != null) action { createTab(workspaceId, label); Unit }
        else coreAction { createTab(workspaceId, label); Unit }

    suspend fun renameWorkspace(workspaceId: String, label: String): Result<Unit> =
        if (api != null) action { renameWorkspace(workspaceId, label); Unit }
        else coreAction { renameSpace(workspaceId, label) }

    suspend fun closeWorkspace(workspaceId: String): Result<Unit> =
        if (api != null) action { closeWorkspace(workspaceId); Unit }
        else coreAction { closeSpace(workspaceId) }

    suspend fun renameTab(tabId: String, label: String): Result<Unit> =
        if (api != null) action { renameTab(tabId, label); Unit }
        else coreAction { renameTab(tabId, label) }

    suspend fun closeTab(tabId: String): Result<Unit> =
        if (api != null) action { closeTab(tabId); Unit }
        else coreAction { closeTab(tabId) }

    suspend fun renamePane(paneId: String, label: String): Result<Unit> =
        if (api != null) action { renamePane(paneId, label); Unit }
        else coreAction { renamePane(paneId, label) }

    suspend fun closePane(paneId: String): Result<Unit> =
        if (api != null) action { closePane(paneId); Unit }
        else coreAction { closePane(paneId) }

    suspend fun splitPane(paneId: String, direction: String): Result<String?> =
        if (api != null) action { splitPane(paneId, direction)?.paneId }
        else coreAction { splitPane(paneId, direction) }

    /** Only herdr-core: a terminal in no space, for a session whose layout can't be edited. */
    suspend fun newTerminal(): Result<Unit> = coreAction { newTerminal(); Unit }

    suspend fun zoomPane(paneId: String): Result<Unit> =
        action { zoomPane(paneId); Unit }

    /**
     * The pane's text: on classic herdr its last [lines] lines; on Core only its screen, because Core reads the history
     * of a full-screen program by scrolling it, and nothing here knows what the pane is showing. [readPaneText] reads
     * history on Core when the caller knows it can.
     */
    suspend fun readPane(paneId: String, lines: Int = 400): Result<String> =
        readPaneText(paneId, lines, onPrimaryScreen = { false }).map { it.text }

    /**
     * The pane's text with what is known of it. The app never scrolls a program to read it: on Core, history is asked
     * for only if [onPrimaryScreen], checked right before the read, says the pane isn't on the alternate screen (where
     * Core reads by scrolling the program). Whatever doesn't know must say false. Left: a program switching screens in
     * the moment between that check and Core's read.
     */
    suspend fun readPaneText(paneId: String, lines: Int, onPrimaryScreen: () -> Boolean): Result<PaneText> {
        if (api != null) return action { PaneText(readPane(paneId, lines = lines), asked = lines) }
        val coreSession = _core.value ?: return Result.failure(IllegalStateException("Not connected"))
        val result = runCatching {
            coreSession.readText(paneId) { if (lines > 0 && onPrimaryScreen()) lines else 0 }
                .let { PaneText(it.text, it.asked, it.complete, it.how, it.why, core = true) }
        }
        result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        return result
    }

    suspend fun promptAgent(paneId: String, text: String): Result<Unit> {
        val result = if (api != null) action { promptAgent(paneId, text); Unit } else coreAction { send(paneId, text) }
        return if (result.exceptionOrNull()?.isAgentAsking() != true) result
        else Result.failure(AgentAskingException(snapshot.value?.agentFor(paneId)?.displayName ?: "The agent"))
    }

    /**
     * [use]s a pane to press keys, unlike a message also while its agent asks something. What must hold
     * for them is best checked in [use]: getting there can take a while.
     */
    suspend fun withPaneKeys(paneId: String, use: suspend (PaneKeys) -> Result<Unit>): Result<Unit> =
        if (api != null) use(PaneKeys { input, _ -> action { sendText(paneId, input); Unit } })
        else coreAction {
            keys(paneId) { keys ->
                use(PaneKeys({ _ -> probe { keys.look().let { PaneLook(it.text, it.turn, it.blocked, it.working) } } }) { input, answers ->
                    probe { keys.press(input, answers) }
                }).getOrThrow()
            }
        }

    suspend fun markPaneSeen(paneId: String) {
        val coreSession = _core.value ?: return
        val updated = runCatching { coreSession.markSeen(paneId) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(false)
        if (updated) requestRefresh()
    }

    suspend fun openTerminal(
        paneId: String,
        cols: Int,
        rows: Int,
        takeover: Boolean,
        readOnly: Boolean,
        scope: CoroutineScope,
    ): TerminalStream {
        val active = transport?.takeIf { it.ssh.isConnected } ?: throw IllegalStateException("Not connected")
        if (_core.value != null) {
            return CoreTerminalStream.open(
                ssh = active.ssh,
                scope = scope,
                session = active.profile.session,
                target = paneId,
                cols = cols,
                rows = rows,
                readOnly = readOnly,
            )
        }
        return TerminalStream.open(
            ssh = active.ssh,
            scope = scope,
            session = active.profile.session,
            herdrPath = active.profile.herdrPath,
            target = paneId,
            cols = cols,
            rows = rows,
            takeover = takeover,
            readOnly = readOnly,
        )
    }

    /**
     * What scrolled off a Core terminal's primary screen and the screen under it, as they are now, or null without any.
     * Read as one more viewer that only watches, so the pane keeps its size and its stream goes on.
     */
    suspend fun readHistory(paneId: String, cols: Int, rows: Int, images: KittySnapshot? = null): TerminalEmulator? {
        val active = transport?.takeIf { it.ssh.isConnected } ?: throw IllegalStateException("Not connected")
        if (_core.value == null) return null
        val stream = CoreTerminalStream.open(active.ssh, scope, active.profile.session, paneId, cols, rows,
            readOnly = true, history = CoreTerminalStream.HISTORY_LINES)
        return try {
            withContext(Dispatchers.Default) { CoreTerminalStream.readHistory(stream, images) }
        } finally {
            stream.close()
        }
    }

    // ---------------------------------------------------------------------------------------

    private suspend fun <T> probe(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun chooseMode(
        tui: HerdrApi,
        core: CoreSession,
        preferred: SessionMode?,
        previous: SessionMode?,
        forcePrompt: Boolean,
    ): SessionMode? {
        val effectivePreferred = if (forcePrompt) null else (sessionModeOverride ?: preferred)
        if (!forcePrompt && effectivePreferred != null) {
            _status.value = ConnectionStatus.Connecting(
                if (effectivePreferred == SessionMode.CORE) "Checking herdr-core…" else "Checking herdr TUI…",
            )
            when (effectivePreferred) {
                SessionMode.CORE -> {
                    val result = probe { core.terminals() }
                    if (result.isSuccess) return SessionMode.CORE
                    throw checkNotNull(result.exceptionOrNull())
                }
                SessionMode.TUI -> {
                    val result = probe { tui.snapshot() }
                    if (result.isSuccess) return SessionMode.TUI
                    throw checkNotNull(result.exceptionOrNull())
                }
            }
        }
        _status.value = ConnectionStatus.Connecting("Checking herdr TUI and herdr-core…")
        val (tuiResult, coreResult) = coroutineScope {
            val tuiCheck = async { probe { tui.snapshot() } }
            val coreCheck = async { probe { core.terminals() } }
            tuiCheck.await() to coreCheck.await()
        }
        val available = buildSet {
            if (tuiResult.isSuccess) add(SessionMode.TUI)
            if (coreResult.isSuccess) add(SessionMode.CORE)
        }
        if (available.isEmpty()) {
            val tuiFailure = checkNotNull(tuiResult.exceptionOrNull())
            val coreFailure = checkNotNull(coreResult.exceptionOrNull())
            if (tuiFailure !is HerdrNotFoundException) throw tuiFailure
            if (coreFailure !is HerdrNotFoundException) throw coreFailure
            throw HerdrNotFoundException(
                "No session available. herdr TUI: ${tuiFailure.message} Core: ${coreFailure.message}.",
            )
        }
        if (!forcePrompt) {
            previous?.takeIf { it in available }?.let { return it }
            available.singleOrNull()?.let { return it }
        }
        return ask<SessionMode> {
            UserPrompt.Mode(available, CompletableDeferred())
        }
    }

    private suspend fun connectionLoop() {
        var chosen: SessionMode? = null
        var lastMode: SessionMode? = null
        var attempt = 0
        while (currentCoroutineContext().isActive) {
            try {
                val cycleProfile = profile
                val context = cycleProfile.remoteContextKey()
                synchronized(remoteStateLock) {
                    if (context != _remoteContext.value) {
                        _snapshotHealth.value = SnapshotHealth()
                        _snapshot.value = null
                        subscribedPanes.value = emptySet()
                        remoteHome = null
                        _remoteContext.value = context
                    }
                }
                _status.value = ConnectionStatus.Connecting(
                    when {
                        attempt > 0 -> "Reconnecting…"
                        profile.demo -> "Starting the demo machine…"
                        profile.transport == Transport.CLOUDFLARE -> "Opening Cloudflare tunnel to ${profile.hostname}…"
                        else -> "Opening SSH to ${profile.hostname}…"
                    }
                )
                val session = if (cycleProfile.demo) openDemo(cycleProfile) else openSsh(cycleProfile)
                val api = HerdrApi(session, cycleProfile.session, cycleProfile.herdrPath)
                val coreSession = CoreSession(session, cycleProfile.session)
                val forcePrompt = forceModePrompt
                forceModePrompt = false
                var adoptedCore = false
                val mode = try {
                    val picked = if (cycleProfile.demo) SessionMode.TUI else {
                        chooseMode(api, coreSession, cycleProfile.sessionMode, chosen, forcePrompt)
                    }
                    if (picked == null) {
                        coreSession.closeBounded()
                        currentCoroutineContext().ensureActive()
                        _status.value = ConnectionStatus.Failed(FailureKind.OTHER, "Session selection cancelled.")
                        return
                    }
                    adoptedCore = picked == SessionMode.CORE
                    picked
                } catch (e: Throwable) {
                    coreSession.closeBounded()
                    throw e
                }
                if (!adoptedCore) coreSession.closeBounded()
                if (forcePrompt) sessionModeOverride = mode
                chosen = mode
                if (lastMode != null && lastMode != mode) {
                    synchronized(remoteStateLock) {
                        _snapshotHealth.value = SnapshotHealth()
                        _snapshot.value = null
                        subscribedPanes.value = emptySet()
                    }
                }
                lastMode = mode
                if (mode == SessionMode.CORE) {
                    synchronized(remoteStateLock) {
                        this.api = null
                        _core.value = coreSession
                    }
                    remoteHome = probe { readRemoteHome(session) }.getOrNull()
                    coreVersion = probe { coreSession.version() }.getOrNull().orEmpty()
                    snapshotRefreshLock.withLock {
                        applyCoreSnapshot(coreSession, coreSession.arrangement(remoteHome = remoteHome).toSessionSnapshot(coreVersion))
                    }
                    quotas.resume()
                } else {
                    synchronized(remoteStateLock) { this.api = api }
                    remoteHome = probe { readRemoteHome(session) }.getOrNull()
                    snapshotRefreshLock.withLock { applySnapshot(api, api.snapshot()) }
                    quotas.resume()
                }
                _status.value = ConnectionStatus.Connected
                deps.hosts.markConnected(profile.id)
                attempt = 0
                if (mode == SessionMode.CORE) runCoreEventStreams(coreSession, session)
                else runEventStreams(api, session)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Closing the transport or a prompt to stop this loop fails here too: not a failure to report.
                currentCoroutineContext().ensureActive()
                closeTransport()
                val kind = classify(e)
                if (kind in setOf(
                        FailureKind.SECURE_STORAGE, FailureKind.AUTH, FailureKind.HOST_KEY, FailureKind.HERDR_MISSING,
                        FailureKind.OUTDATED,
                    )
                ) {
                    _status.value = ConnectionStatus.Failed(kind, friendlyMessage(e))
                    return
                }
                attempt++
                val backoff = min(30_000L, 1_000L shl min(attempt - 1, 5))
                _status.value = ConnectionStatus.Reconnecting(
                    attempt = attempt,
                    reason = friendlyMessage(e),
                    retryAtMs = System.currentTimeMillis() + backoff,
                )
                delay(backoff)
                continue
            }
            // Event streams ended because the transport died: reconnect.
            closeTransport()
            attempt++
            _status.value = ConnectionStatus.Reconnecting(
                attempt, "Connection lost", System.currentTimeMillis() + 1_000
            )
            delay(1_000)
        }
    }

    /**
     * Keeps two subscriptions alive while SSH is up: lifecycle events (workspace/tab/pane
     * changes) and per-pane agent status changes. Each event just schedules a snapshot
     * refresh. A slow safety-net poll covers anything the events don't.
     */
    fun expandPath(path: String): String {
        val home = remoteHome ?: return path
        return when {
            path == "~" -> home
            path.startsWith("~/") -> home.trimEnd('/') + path.substring(1)
            else -> path
        }
    }

    /** `/home/me/x` → `~/x`, for display; the inverse of [expandPath]. */
    fun abbreviatePath(path: String): String {
        val home = remoteHome?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return path
        return when {
            path == home -> "~"
            path.startsWith("$home/") -> "~" + path.substring(home.length)
            else -> path
        }
    }

    /** Subdirectories of [path] on the host (nearest existing ancestor if it doesn't exist). */
    suspend fun listDirectories(path: String): Result<DirListing> {
        val session = ssh?.takeIf { it.isConnected }
            ?: return Result.failure(IllegalStateException("Not connected"))
        return try {
            val output = withTimeout(15_000) {
                val channel = session.exec(RemoteCommand.listDirectories(expandPath(path)))
                try { channel.channelIo { channel.stdout.readBytes() } }
                finally { channel.closeBounded() }
            }
            DirListing.parse(output.toString(Charsets.UTF_8))?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("Couldn't list $path"))
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Result.failure(IllegalStateException("Listing $path timed out"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** One reading of the host's CPU, memory, disk and uptime ([HostProbe]). */
    suspend fun sampleHost(): Result<HostSample> {
        val session = ssh?.takeIf { it.isConnected }
            ?: return Result.failure(IllegalStateException("Not connected"))
        return try {
            val (output, finished) = readHostProbe(session, HostProbe.command(), timeoutMs = 15_000)
            HostProbe.parse(output)?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException(
                    if (finished) "Unreadable host stats" else "Reading host stats timed out"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Claude Code and Codex subscription quotas, read from the agents' sign-ins on this host. The
     * screens showing them acquire it; it only polls while one does.
     */
    val quotas = AgentQuotaMonitor(scope, AgentQuotaReader(readFiles = { keychain ->
        val active = transport?.takeIf { it.ssh.isConnected } ?: throw IllegalStateException("Not connected")
        readConsentedQuotaFiles(active.profile, deps.canReadQuotas) {
            val output = withTimeoutOrNull(30_000) {
                val channel = active.ssh.exec(AgentQuotaProbe.command(keychain))
                try {
                    channel.channelIo { channel.stdout.readBoundedBytes(2 * 1024 * 1024) }
                } finally {
                    channel.closeBounded()
                }
            }
            check(transport === active) { "Connection changed" }
            // The output holds the sign-ins: it is only parsed, never put in an error message.
            AgentQuotaProbe.parse(output?.toString(Charsets.UTF_8) ?: throw QuotaException("Reading the agents' sign-ins timed out"))
        }
    }))

    /** Uploads [bytes] as [name] into a private temp directory on the host; returns its path. */
    suspend fun uploadFile(name: String, bytes: ByteArray, expectedSource: Any? = null): Result<String> {
        if (expectedSource != null && activeSource !== expectedSource)
            return Result.failure(IllegalStateException("Connection changed; retry the send"))
        val session = ssh?.takeIf { it.isConnected }
            ?: return Result.failure(IllegalStateException("Not connected"))
        if (expectedSource != null && activeSource !== expectedSource)
            return Result.failure(IllegalStateException("Connection changed; retry the send"))
        return try {
            val output = withTimeoutOrNull(120_000) {
                val channel = session.exec(RemoteCommand.uploadFile(name))
                try {
                    channel.channelIo {
                        channel.stdin.use { it.write(bytes) }
                        channel.stdout.bufferedReader().readBoundedLine(16_384)
                    }
                } finally { channel.closeBounded() }
            } ?: throw SocketTimeoutException("Uploading $name timed out or returned no path")
            output.trim().takeIf { it.startsWith("/") }?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("Couldn't store $name on the machine"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun readRemoteHome(session: RemoteShell): String? =
        withTimeoutOrNull(15_000) {
            val channel = session.exec("/bin/sh -c 'printf %s \"\$HOME\"'")
            try {
                channel.channelIo { channel.stdout.readBytes().toString(Charsets.UTF_8).trim().takeIf { it.startsWith("/") } }
            } finally { channel.closeBounded() }
        }

    private suspend fun runEventStreams(api: HerdrApi, session: RemoteShell) = coroutineScope {
        val poller = launch {
            while (isActive) {
                delay(SAFETY_POLL_MS)
                requestRefresh()
            }
        }
        val lifecycle = launch {
            while (isActive && session.isConnected) {
                runCatching {
                    api.subscribe(HerdrApi.LIFECYCLE_EVENTS).collect { requestRefresh() }
                }
                requestRefresh()
                delay(1_000)
            }
        }
        val agentStatus = launch {
            while (isActive && session.isConnected) {
                val panes = subscribedPanes.value
                if (panes.isEmpty()) {
                    delay(1_000)
                    continue
                }
                // Restart this stream whenever the set of agent panes changes.
                val collector = launch {
                    runCatching {
                        api.subscribeRaw(panes.map { paneId ->
                            buildJsonObject {
                                put("type", "pane.agent_status_changed")
                                put("pane_id", paneId)
                            }
                        }).collect { requestRefresh() }
                    }
                }
                val watcher = launch {
                    subscribedPanes.first { it != panes }
                    collector.cancel()
                }
                collector.join()
                watcher.cancel()
                delay(500)
            }
        }
        try {
            // sshj reports transport death at once, so panes go offline before their streams
            // look like pane failures. The poll only covers shells without a listener (the demo).
            if (session is SshSession) session.awaitDisconnect()
            else while (session.isConnected && isActive) delay(2_000)
        } finally {
            poller.cancel()
            lifecycle.cancel()
            agentStatus.cancel()
        }
    }

    private suspend fun runCoreEventStreams(core: CoreSession, session: RemoteShell) = coroutineScope {
        val poller = launch {
            while (isActive) {
                delay(SAFETY_POLL_MS)
                requestRefresh()
            }
        }
        val disconnect = launch {
            if (session is SshSession) session.awaitDisconnect()
            else while (session.isConnected && isActive) delay(2_000)
        }
        val events = launch {
            try {
                core.changes().collect { requestRefresh() }
            } finally {
                // Core event stream ending (even while SSH stays up) means Core went away: reconnect.
                disconnect.cancel()
            }
        }
        try {
            disconnect.join()
        } finally {
            poller.cancel()
            events.cancel()
            disconnect.cancel()
        }
    }

    private suspend fun refreshWorker() {
        for (unused in refreshRequests) {
            delay(REFRESH_DEBOUNCE_MS)
            refreshSnapshot()
        }
    }

    /** Re-read authoritative state without replacing SSH or interrupting live terminals. */
    suspend fun refreshSnapshot(): Result<Unit> = snapshotRefreshLock.withLock {
        val (tuiSource, coreSource) = synchronized(remoteStateLock) {
            val tui = api
            val core = if (tui == null) _core.value else null
            if (tui == null && core == null) return@withLock Result.failure(IllegalStateException("Not connected"))
            _snapshotHealth.value = _snapshotHealth.value.copy(refreshing = true)
            tui to core
        }
        try {
            if (tuiSource != null) {
                val next = tuiSource.snapshot()
                currentCoroutineContext().ensureActive()
                applySnapshot(tuiSource, next)
            } else if (coreSource != null) {
                val next = coreSource.arrangement(remoteHome = remoteHome).toSessionSnapshot(coreVersion)
                currentCoroutineContext().ensureActive()
                applyCoreSnapshot(coreSource, next)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            synchronized(remoteStateLock) {
                if (tuiSource != null && api === tuiSource) {
                    _snapshotHealth.value = SnapshotHealth(
                        stale = true,
                        error = "Could not refresh the herdr session.",
                    )
                } else if (coreSource != null && _core.value === coreSource) {
                    _snapshotHealth.value = SnapshotHealth(
                        stale = true,
                        error = "Could not refresh the herdr-core session.",
                    )
                }
            }
            Result.failure(e)
        } finally {
            synchronized(remoteStateLock) {
                val matches = (tuiSource != null && api === tuiSource) || (coreSource != null && _core.value === coreSource)
                if (matches) _snapshotHealth.value = _snapshotHealth.value.copy(refreshing = false)
            }
        }
    }

    internal fun applySnapshot(sourceApi: HerdrApi, next: SessionSnapshot) {
        val (previous, alertProfile) = synchronized(remoteStateLock) {
            if (api !== sourceApi) return
            val previous = _snapshot.value
            _snapshot.value = next
            _snapshotHealth.value = SnapshotHealth(stale = false)
            subscribedPanes.value = next.agents.map { it.paneId }.toSet()
            previous to (transport?.profile ?: profile)
        }
        // Notification delivery may call platform services; keep it outside the lock.
        if (previous != null) detectAlerts(previous, next, alertProfile)
    }

    internal fun applyCoreSnapshot(sourceCore: CoreSession, next: SessionSnapshot) {
        val (previous, alertProfile) = synchronized(remoteStateLock) {
            if (_core.value !== sourceCore) return
            val previous = _snapshot.value
            _snapshot.value = next
            _snapshotHealth.value = SnapshotHealth(stale = false)
            subscribedPanes.value = next.agents.map { it.paneId }.toSet()
            previous to (transport?.profile ?: profile)
        }
        if (previous != null) detectAlerts(previous, next, alertProfile)
    }

    private fun detectAlerts(previous: SessionSnapshot, next: SessionSnapshot, profile: HostProfile) {
        val before = previous.agents.associateBy { it.paneId }
        for (agent in next.agents) {
            val old = before[agent.paneId]?.agentStatus ?: continue
            val now = agent.agentStatus
            val interesting = (now == AgentStatus.BLOCKED && old != AgentStatus.BLOCKED &&
                profile.notifyWhenBlocked) ||
                (now == AgentStatus.DONE && old == AgentStatus.WORKING && profile.notifyWhenDone)
            if (interesting) {
                val alert = AgentAlert(
                    hostId = profile.id,
                    hostName = profile.displayName,
                    agent = agent,
                    workspaceLabel = next.workspace(agent.workspaceId)?.label,
                )
                _alerts.tryEmit(alert)
                deps.notifier.agentAlert(alert)
            }
        }
    }

    /** A simulated herdr server on this phone, for trying the app without a machine. */
    private fun openDemo(profile: HostProfile): RemoteShell =
        DemoShell().also { transport = ActiveTransport(it, profile) }

    private suspend fun openSsh(profile: HostProfile): SshSession {
        val tunnel = if (profile.transport == Transport.CLOUDFLARE) {
            CloudflareTunnel(
                hostname = profile.hostname,
                accessClientId = profile.accessClientId,
                accessClientSecret = deps.secrets.get(SecretStore.accessSecretKey(profile.id)),
            )
        } else {
            null
        }
        val session = SshSession(
            host = profile.hostname,
            port = profile.port,
            username = profile.username,
            knownFingerprint = { host, port -> deps.knownHosts.find(host, port)?.fingerprint },
            tunnel = tunnel,
            verifyHostKey = { challenge -> askHostKey(challenge, profile) },
        )
        // Own the transport before authentication or any UI prompt can suspend.
        transport = ActiveTransport(session, profile)
        try {
            session.connect(credential(profile))
            return session
        } catch (e: Throwable) {
            session.close()
            throw e
        }
    }

    private suspend fun credential(profile: HostProfile): SshCredential = when (profile.auth) {
        AuthMethod.KEY -> {
            val keyId = profile.keyId ?: throw SshAuthException("No SSH key selected for this machine.")
            SshCredential.Key { deps.keys.keyProvider(keyId) }
        }
        AuthMethod.PASSWORD -> {
            val saved = deps.secrets.get(SecretStore.passwordKey(profile.id))
            if (saved != null) {
                SshCredential.Password(saved)
            } else {
                val answer = ask<PasswordAnswer> { UserPrompt.Password(profile.target, CompletableDeferred()) }
                    ?: throw SshAuthException("Password entry cancelled.")
                if (answer.remember) deps.secrets.put(SecretStore.passwordKey(profile.id), answer.password)
                SshCredential.Password(answer.password)
            }
        }
    }

    private suspend fun askHostKey(challenge: HostKeyChallenge, profile: HostProfile): Boolean {
        // A pinned key (from wooloo's QR code) is trusted as if the user had accepted it.
        val accepted = challenge.fingerprint in profile.hostKeyFingerprints ||
            (ask<Boolean> { UserPrompt.HostKey(challenge, CompletableDeferred()) } ?: false)
        if (accepted) {
            deps.knownHosts.trust(
                KnownHost(challenge.host, challenge.port, challenge.keyType, challenge.fingerprint)
            )
        }
        return accepted
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> ask(make: () -> UserPrompt): T? {
        val prompt = make()
        _prompt.value = prompt
        deps.notifier.promptPending(profile)
        return try {
            withTimeoutOrNull(PROMPT_TIMEOUT_MS) {
                when (prompt) {
                    is UserPrompt.Mode -> prompt.answer.await()
                    is UserPrompt.HostKey -> prompt.answer.await()
                    is UserPrompt.Password -> prompt.answer.await()
                }
            } as T?
        } finally {
            cancelPrompt(prompt)
            _prompt.compareAndSet(prompt, null)
        }
    }

    private fun cancelPrompt(prompt: UserPrompt) {
        when (prompt) {
            is UserPrompt.Mode -> prompt.answer.complete(null)
            is UserPrompt.HostKey -> prompt.answer.complete(false)
            is UserPrompt.Password -> prompt.answer.complete(null)
        }
    }

    private fun closeTransport() {
        quotas.invalidate()
        val (old, oldCore) = synchronized(remoteStateLock) {
            val prevCore = _core.value
            _core.value = null
            coreVersion = ""
            api = null
            _snapshotHealth.value = SnapshotHealth(stale = true)
            val old = transport
            transport = null
            old to prevCore
        }
        old?.ssh?.close()
        oldCore?.close()
    }

    private fun classify(e: Throwable): FailureKind {
        val chain = generateSequence(e) { it.cause }.toList()
        return when {
            chain.any { it is SecretReadException } -> FailureKind.SECURE_STORAGE
            chain.any { it is SshAuthException } -> FailureKind.AUTH
            chain.any { it is CloudflareTunnelException && it.isAccessDenied } -> FailureKind.AUTH
            chain.any { it is HostKeyRejectedException } -> FailureKind.HOST_KEY
            chain.any { it is HerdrNotFoundException } -> FailureKind.HERDR_MISSING
            chain.any { it is HerdrApiException && it.code == "unsupported_version" } -> FailureKind.OUTDATED
            chain.any { it is HerdrApiException && it.code == "server_not_running" } -> FailureKind.SERVER_DOWN
            chain.any {
                it is UnknownHostException || it is ConnectException || it is SocketTimeoutException ||
                    it is NoRouteToHostException || it is java.io.IOException
            } -> FailureKind.NETWORK
            else -> FailureKind.OTHER
        }
    }

    private fun friendlyMessage(e: Throwable): String {
        val chain = generateSequence(e) { it.cause }.toList()
        if (chain.any { it is SecretReadException }) return SecretReadException().message.orEmpty()
        chain.firstOrNull { it is CloudflareTunnelException }?.let { return it.message.orEmpty() }
        if (profile.transport == Transport.CLOUDFLARE) tunnelMessage(chain)?.let { return it }
        chain.firstOrNull { it is UnknownHostException }?.let {
            return "Can't resolve ${profile.hostname}. Check the hostname and your network."
        }
        chain.firstOrNull { it is ConnectException }?.let {
            return "Connection refused by ${profile.hostname}:${profile.port}."
        }
        chain.firstOrNull { it is SocketTimeoutException }?.let {
            return "Timed out reaching ${profile.hostname}."
        }
        return e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
    }

    private fun tunnelMessage(chain: List<Throwable>): String? {
        val host = profile.hostname
        val quick = host.endsWith(".trycloudflare.com", ignoreCase = true)
        return when {
            chain.any { it is UnknownHostException } && quick ->
                "Cloudflare tunnel $host no longer exists. Quick tunnel hostnames change every time " +
                    "Remote Access restarts: scan the new QR code in wooloo."
            chain.any { it is UnknownHostException } ->
                "Can't resolve $host. Check the tunnel hostname and your network."
            chain.any { it is SocketTimeoutException || it is ConnectException } ->
                "Cloudflare tunnel $host not reachable. Is Remote Access on in wooloo?"
            else -> null
        }
    }

    companion object {
        private const val REFRESH_DEBOUNCE_MS = 120L
        private const val SAFETY_POLL_MS = 20_000L
        private const val PROMPT_TIMEOUT_MS = 5 * 60_000L
    }
}

/**
 * Runs the host probe and returns its output and whether it finished. GPU lines come last and
 * an nvidia-smi stuck in the driver never ends the output, so on a timeout the complete lines
 * already read still make a sample, just without the GPU row.
 */
internal suspend fun readHostProbe(shell: RemoteShell, command: String, timeoutMs: Long): Pair<String, Boolean> {
    val received = java.io.ByteArrayOutputStream()
    val finished = withTimeoutOrNull(timeoutMs) {
        val channel = shell.exec(command)
        try {
            channel.channelIo {
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val read = channel.stdout.read(buffer)
                    if (read < 0) break
                    synchronized(received) {
                        if (received.size() + read > 64 * 1024) throw java.io.IOException("Remote response exceeds the size limit")
                        received.write(buffer, 0, read)
                    }
                }
            }
        } finally {
            channel.closeBounded()
        }
    } != null
    val output = synchronized(received) { received.toString(Charsets.UTF_8.name()) }
    return (if (finished) output else output.substringBeforeLast('\n', "")) to finished
}

/** Whether the server refused a message because the agent asks something. */
internal fun Throwable.isAgentAsking(): Boolean =
    (this is HerdrApiException && code == "agent_blocked") || (this is CoreRpcException && kind == "blocked")

/**
 * A pane's text as read: [asked] lines of history were asked for (0: the screen alone). Only Core says the rest:
 * [complete] false when part of it may be missing, [how] "screen", "history" or "stitched", [why] why only the screen.
 */
data class PaneText(
    val text: String,
    val asked: Int,
    val complete: Boolean? = null,
    val how: String? = null,
    val why: String? = null,
    val core: Boolean = false,
)
