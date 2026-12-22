package dev.herdroid.ui.session

import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.window.DialogProperties
import dev.herdroid.connection.ConnectionManager
import dev.herdroid.connection.UserPrompt
import dev.herdroid.data.HostProfile
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.herdroid.connection.Notifier
import dev.herdroid.connection.SnapshotHealth
import dev.herdroid.data.UiPreferences
import dev.herdroid.ui.components.failureTitle
import dev.herdroid.ui.components.fixedInMachineSettings
import dev.herdroid.ui.components.ReadableWidth
import androidx.compose.foundation.background
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.layout.FlowRow
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.AgentInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DashboardCustomize
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.herdroid.app
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.TabInfo
import androidx.compose.runtime.rememberCoroutineScope
import dev.herdroid.ssh.channelReaper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import dev.herdroid.herdr.WorkspaceInfo
import dev.herdroid.ui.components.SnapshotBanner
import dev.herdroid.ui.components.ConnectionBanner
import dev.herdroid.ui.components.ConnectionPrompts
import dev.herdroid.ui.components.EmptyState
import dev.herdroid.ui.components.StatusLabel
import dev.herdroid.ui.components.SessionListRow
import dev.herdroid.ui.components.ListRowPosition

/**
 * A machine's herdr session: its spaces (herdr workspaces), in the order reported by herdr. Spaces are
 * the top of the hierarchy, as in herdr's sidebar; agents live inside them ([SpaceScreen]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(
    hostId: String,
    onBack: () -> Unit,
    onOpenSpace: (String) -> Unit,
    onEditHost: () -> Unit,
) {
    val app = LocalContext.current.app
    var connects by remember { mutableIntStateOf(0) }
    val connection = remember(hostId, connects) { app.connections.connect(hostId) }
    if (connection == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val disconnected = isDisconnected(app.connections, connection)
    val liveStatus by connection.status.collectAsState()
    // Whatever state it ended in, nothing about it can be retried.
    val status = if (disconnected) ConnectionStatus.Idle else liveStatus
    val core by connection.core.collectAsState()
    val snapshot by connection.snapshot.collectAsState()
    val snapshotHealth by connection.snapshotHealth.collectAsState()
    val prompt by connection.prompt.collectAsState()
    // Disconnected from this screen's menu: it is closing, so there is nothing to explain.
    var leaving by remember { mutableStateOf(false) }
    val onConnect = if (disconnected && !leaving) ({ connects++; Unit }) else null
    val snackbar = remember { SnackbarHostState() }
    val ui = rememberSessionUi(connection, snackbar)
    val layoutLocked = core != null && snapshot?.layoutUnreadable == true
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var startingTerminal by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                expandedHeight = maxOf(64.dp, 48.dp * LocalDensity.current.fontScale),
                title = {
                    Column {
                        Text(connection.profile.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            subtitle(status, snapshot, connection, isCore = core != null),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                },
                actions = {
                    if (!layoutLocked) IconButton(onClick = { ui.dialog = SessionDialog.NewSpace }, enabled = status == ConnectionStatus.Connected) {
                        Icon(Icons.Outlined.DashboardCustomize, "New space")
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (!connection.profile.demo && status == ConnectionStatus.Connected) DropdownMenuItem(
                                text = { Text("Change session mode") },
                                onClick = { menu = false; connection.switchSessionMode() },
                            )
                            if (!connection.profile.demo) DropdownMenuItem(
                                text = { Text("Edit machine") },
                                leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                onClick = { menu = false; onEditHost() },
                            )
                            DropdownMenuItem(
                                text = { Text("Disconnect") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Logout, null) },
                                onClick = {
                                    menu = false
                                    leaving = true
                                    channelReaper.launch { app.connections.disconnect(hostId) }
                                    onBack()
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                val activeCore = core
                RefreshBox(connection) {
                    val snap = snapshot
                    when {
                        snap == null -> MissingContent(status, snapshotHealth, onRetry = { connection.retryNow() },
                            onRefresh = { connection.requestRefresh() }, onEditHost = onEditHost, onConnect = onConnect)
                        snap.workspaces.isEmpty() -> if (activeCore != null && layoutLocked) {
                            EmptyState(
                                icon = Icons.Outlined.Workspaces,
                                title = "No spaces yet",
                                body = "This herdr-core session has no live terminals yet. Start a terminal to begin.",
                            ) {
                                FilledTonalButton(
                                    enabled = status == ConnectionStatus.Connected && !startingTerminal,
                                    onClick = {
                                        if (startingTerminal) return@FilledTonalButton
                                        startingTerminal = true
                                        scope.launch {
                                            try {
                                                activeCore.newTerminal()
                                                connection.requestRefresh()
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                scope.launch { snackbar.showSnackbar(e.message ?: "Could not start terminal") }
                                            } finally {
                                                startingTerminal = false
                                            }
                                        }
                                    },
                                ) { Text("New terminal") }
                            }
                        } else {
                            EmptyState(
                                icon = Icons.Outlined.Workspaces,
                                title = "No spaces yet",
                                body = "This herdr session is empty. Create a space to start a shell or an agent.",
                            ) {
                                FilledTonalButton(
                                    enabled = status == ConnectionStatus.Connected,
                                    onClick = { ui.dialog = SessionDialog.NewSpace },
                                ) { Text("New space") }
                            }
                        }
                        else -> SpacesContent(
                            snapshot = snap,
                            onOpenSpace = onOpenSpace,
                            onSpaceAction = if (!layoutLocked) { { ui.dialog = it } } else null,
                            details = {
                                Column {
                                    HostStatsCard(connection)
                                    // Nothing is signed in on the demo machine.
                                    if (!connection.profile.demo) AgentQuotaCard(connection)
                                }
                            },
                        )
                    }
                }
            }
            if (layoutLocked) LayoutLockedBanner()
            StatusBanners(status, snapshotHealth, contentMissing = snapshot == null, onRetry = { connection.retryNow() },
                onRefresh = { connection.requestRefresh() }, onEditHost = onEditHost, onConnect = onConnect)
        }
    }

    ConnectionPrompts(connection, prompt)
    SessionOverlays(ui, connection, onOpenPane = {})
    AlertsOffer(offersAlerts(connection.profile, status, prompt, busy = ui.dialog != null), app.preferences, snackbar)
}

@Composable
internal fun LayoutLockedBanner() {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().background(colors.tertiaryContainer)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            "Space layout locked",
            color = colors.onTertiaryContainer,
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            "This machine's Space layout can't be read, so structural changes are turned off.",
            color = colors.onTertiaryContainer,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Pull to re-read the snapshot from herdr. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RefreshBox(connection: HerdrConnection, content: @Composable () -> Unit) {
    val health by connection.snapshotHealth.collectAsState()
    PullToRefreshBox(
        isRefreshing = health.refreshing,
        onRefresh = { connection.requestRefresh() },
        modifier = Modifier.fillMaxSize(),
    ) { content() }
}

private fun subtitle(
    status: ConnectionStatus,
    snapshot: SessionSnapshot?,
    connection: HerdrConnection,
    isCore: Boolean = false,
): String =
    when (status) {
        ConnectionStatus.Connected -> {
            val version = snapshot?.version?.takeIf { it.isNotBlank() }
            listOfNotNull(
                // Named only when it isn't herdr's default session, which needs no mention.
                connection.profile.session.takeIf { it != "default" }?.let { "Session $it" },
                if (isCore) listOfNotNull("herdr-core", version).joinToString(" ")
                else version?.let { "herdr $it" },
            ).joinToString(", ").ifEmpty { "Connected" }
        }
        is ConnectionStatus.Connecting -> "Connecting…"
        is ConnectionStatus.Reconnecting -> "Offline, showing the last known state"
        is ConnectionStatus.Failed -> "Not connected"
        ConnectionStatus.Idle -> ""
    }

/**
 * Whether [connection] was ended, for example from its notification. It can't be retried, only replaced by a
 * new one. Its status doesn't tell: one that is about to start is idle too, but still the manager's.
 */
@Composable
internal fun isDisconnected(connections: ConnectionManager, connection: HerdrConnection): Boolean {
    val live by connections.connections.collectAsState()
    return live[connection.profile.id] !== connection
}

/**
 * Stands in for content that hasn't been read: progress, or what went wrong with its recovery actions.
 * [StatusBanners] leaves those failures to it, so only one place offers them.
 */
@Composable
internal fun MissingContent(
    status: ConnectionStatus,
    health: SnapshotHealth,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onEditHost: () -> Unit,
    /** Set once the machine was disconnected ([isDisconnected]). */
    onConnect: (() -> Unit)? = null,
) {
    val announced = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    val readError = health.error.takeIf { status == ConnectionStatus.Connected && !health.refreshing }
    when {
        onConnect != null -> EmptyState(
            icon = Icons.Outlined.CloudOff,
            title = "Disconnected",
            body = "The app is no longer connected to this machine.",
            modifier = announced,
        ) {
            Button(onClick = onConnect) { Text("Connect") }
        }
        status is ConnectionStatus.Failed -> EmptyState(
            icon = Icons.Outlined.ErrorOutline,
            title = failureTitle(status.kind),
            body = status.message,
            modifier = announced,
        ) {
            Button(onClick = onRetry) { Text("Retry") }
            if (status.kind.fixedInMachineSettings) TextButton(onClick = onEditHost) { Text("Edit machine") }
        }
        readError != null -> EmptyState(
            icon = Icons.Outlined.ErrorOutline,
            title = "Couldn't read the session",
            body = readError,
            modifier = announced,
        ) {
            Button(onClick = onRefresh) { Text("Retry") }
        }
        status != ConnectionStatus.Idle -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text(
                    when (status) {
                        is ConnectionStatus.Connecting -> status.step
                        ConnectionStatus.Connected -> "Reading the session…"
                        else -> "Waiting for the machine…"
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The connection and snapshot banners, minus what [MissingContent] already shows when [contentMissing]. */
@Composable
internal fun StatusBanners(
    status: ConnectionStatus,
    health: SnapshotHealth,
    contentMissing: Boolean,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onEditHost: () -> Unit,
    onConnect: (() -> Unit)? = null,
) {
    if (!contentMissing && onConnect != null) {
        val colors = MaterialTheme.colorScheme
        Row(
            Modifier.fillMaxWidth().background(colors.tertiaryContainer).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Disconnected. Showing the last known state.",
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.onTertiaryContainer, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onConnect) { Text("Connect", color = colors.onTertiaryContainer) }
        }
    }
    if (!contentMissing || status !is ConnectionStatus.Failed) {
        ConnectionBanner(status, onRetry = onRetry, onEditHost = onEditHost)
    }
    if (!contentMissing && status == ConnectionStatus.Connected) SnapshotBanner(health, onRetry = onRefresh)
}

/** Only for a connected, real machine with an alert on, and never over what else the user has to answer. */
internal fun offersAlerts(profile: HostProfile, status: ConnectionStatus, prompt: UserPrompt?, busy: Boolean) =
    status == ConnectionStatus.Connected && prompt == null && !busy && !profile.demo &&
        (profile.notifyWhenBlocked || profile.notifyWhenDone)

/**
 * Offers agent alerts once, on Android 13 and later, while [eligible] and the permission is missing. Only
 * "Turn on alerts" opens Android's own request. Waits while another screen (the terminal) is in front.
 */
@Composable
internal fun AlertsOffer(eligible: Boolean, preferences: UiPreferences, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val answered by preferences.alertsOfferAnswered.collectAsState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) scope.launch {
            snackbar.showSnackbar("Alerts are off. You can turn them on in Settings, under Notifications.")
        }
    }
    if (!eligible || answered || !lifecycle.isAtLeast(Lifecycle.State.RESUMED) || !Notifier.permissionMissing(context)) return
    AlertDialog(
        // Back only. It can appear just as the user taps a space, which must not dismiss it unread.
        onDismissRequest = preferences::setAlertsOfferAnswered,
        properties = DialogProperties(dismissOnClickOutside = false),
        icon = { Icon(Icons.Outlined.Notifications, null) },
        title = { Text("Know when an agent needs you?") },
        text = {
            Text("wooloo mobile can alert you when an agent needs you or finishes, even with the app in the background. " +
                "You can choose which alerts you get in each machine's settings.")
        },
        confirmButton = {
            Button(onClick = {
                preferences.setAlertsOfferAnswered()
                request.launch(Manifest.permission.POST_NOTIFICATIONS)
            }) { Text("Turn on alerts") }
        },
        dismissButton = { TextButton(onClick = preferences::setAlertsOfferAnswered) { Text("Not now") } },
    )
}

@Composable
internal fun SpacesContent(
    snapshot: SessionSnapshot,
    onOpenSpace: (String) -> Unit,
    onSpaceAction: ((SessionDialog) -> Unit)? = null,
    details: (@Composable () -> Unit)? = null,
) {
    ReadableWidth { gutter ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = gutter, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            item(key = "title") { SectionLabel("Spaces", snapshot.workspaces.size) }
            itemsIndexed(snapshot.workspaces, key = { _, it -> "ws-" + it.workspaceId }) { index, workspace ->
                SpaceCard(workspace, snapshot, ListRowPosition.at(index, snapshot.workspaces.size), onOpen = { onOpenSpace(workspace.workspaceId) }, onAction = onSpaceAction)
            }
            details?.let { item(key = "host-details") { Box(Modifier.padding(top = 12.dp)) { it() } } }
            item { Spacer(Modifier.height(48.dp)) }
        }
    }
}

/** Keep server order and surface any agent that needs attention in this space. */
@Composable
private fun SpaceCard(
    workspace: WorkspaceInfo,
    snapshot: SessionSnapshot,
    position: ListRowPosition,
    onOpen: () -> Unit,
    onAction: ((SessionDialog) -> Unit)?,
) {
    var menu by remember { mutableStateOf(false) }
    SessionListRow(
        onOpen = onOpen,
        onLongClick = onAction?.let { { menu = true } },
        actionLabel = "Space actions",
        position = position,
        leading = {
            Box(Modifier.size(44.dp, 30.dp), contentAlignment = Alignment.Center) {
                val tabId = snapshot.activeTabId(workspace)
                if (tabId != null) {
                    TabMiniature(snapshot, tabId, Modifier.fillMaxSize()
                        .semantics { contentDescription = "Active tab layout of ${workspace.label}" })
                } else {
                    Icon(Icons.Outlined.Workspaces, "Tab layout unavailable", tint = MaterialTheme.colorScheme.outline)
                }
            }
        },
        focused = workspace.focused,
        trailing = {
            if (onAction != null) {
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Outlined.MoreVert, "Actions for ${workspace.label.ifBlank { "Space ${workspace.number}" }}")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        SpaceMenuItems(workspace, onAction) { menu = false }
                    }
                }
            }
        },
    ) {
        Text(workspace.label.ifBlank { "Space ${workspace.number}" },
            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val attention = spaceAttention(snapshot.agentsIn(workspace.workspaceId))
        if (attention != null) {
            StatusLabel(attention.first, attention.second)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatusLabel(workspace.agentStatus)
                Text("${count(workspace.tabCount, "tab")}, ${count(workspace.paneCount, "pane")}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Name the first agent in server order at the highest attention level. */
internal fun spaceAttention(agents: List<AgentInfo>): Pair<AgentStatus, String>? {
    val status = if (agents.any { it.agentStatus == AgentStatus.BLOCKED }) AgentStatus.BLOCKED else AgentStatus.DONE
    val group = agents.filter { it.agentStatus == status }
    val first = group.firstOrNull()?.displayName ?: return null
    val message = when {
        group.size == 1 && status == AgentStatus.BLOCKED -> "$first needs you"
        group.size == 1 -> "$first is done"
        status == AgentStatus.BLOCKED -> "$first + ${group.size - 1} more need you"
        else -> "$first + ${group.size - 1} more are done"
    }
    return status to message
}

/** New tab, rename and close: the same actions from the spaces list and from inside a space. */
@Composable
internal fun SpaceMenuItems(workspace: WorkspaceInfo, onAction: (SessionDialog) -> Unit, onDismiss: () -> Unit) {
    DropdownMenuItem(
        text = { Text("New tab") },
        leadingIcon = { Icon(Icons.Outlined.Add, null) },
        onClick = { onDismiss(); onAction(SessionDialog.NewTab(workspace)) },
    )
    DropdownMenuItem(
        text = { Text("Rename space") },
        leadingIcon = { Icon(Icons.Outlined.Edit, null) },
        onClick = { onDismiss(); onAction(SessionDialog.RenameSpace(workspace)) },
    )
    DropdownMenuItem(
        text = { Text("Close space") },
        leadingIcon = { Icon(Icons.Outlined.Close, null) },
        onClick = { onDismiss(); onAction(SessionDialog.CloseSpace(workspace)) },
    )
}

internal fun count(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"

/**
 * "workspace › tab › extra", skipping parts that add nothing: the tab when it has herdr's default
 * numeric label and is the workspace's only tab, and repeats (a cwd named like its workspace).
 */
internal fun breadcrumb(workspace: WorkspaceInfo?, tab: TabInfo?, extra: String? = null): String =
    listOfNotNull(
        workspace?.label?.takeIf { it.isNotBlank() },
        tab?.takeIf { it.hasCustomLabel || (workspace?.tabCount ?: 0) > 1 }?.displayLabel,
        extra?.takeIf { it.isNotBlank() },
    ).distinct().joinToString(" › ")

@Composable
internal fun SectionLabel(text: String, count: Int) {
    Row(
        Modifier.padding(top = 4.dp, bottom = 10.dp, start = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(
            count.toString(),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
