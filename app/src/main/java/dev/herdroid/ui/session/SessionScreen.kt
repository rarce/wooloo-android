package dev.herdroid.ui.session

import androidx.compose.foundation.background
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.draw.alpha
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
import android.widget.Toast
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
    val connection = remember(hostId) { app.connections.connect(hostId) }
    if (connection == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val status by connection.status.collectAsState()
    val core by connection.core.collectAsState()
    val snapshot by connection.snapshot.collectAsState()
    val snapshotHealth by connection.snapshotHealth.collectAsState()
    val prompt by connection.prompt.collectAsState()
    val ui = rememberSessionUi(connection)
    val layoutLocked = core != null && snapshot?.layoutUnreadable == true
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var startingTerminal by remember { mutableStateOf(false) }

    Scaffold(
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
                        snap == null -> LoadingOrEmpty(status)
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
                                                Toast.makeText(
                                                    context,
                                                    e.message ?: "Could not start terminal",
                                                    Toast.LENGTH_LONG,
                                                ).show()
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
                            stale = status !is ConnectionStatus.Connected || snapshotHealth.stale,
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
            ConnectionBanner(status, onRetry = { connection.retryNow() }, onEditHost = onEditHost)
            if (status == ConnectionStatus.Connected) {
                SnapshotBanner(snapshotHealth, onRetry = { connection.requestRefresh() })
            }
        }
    }

    ConnectionPrompts(connection, prompt)
    SessionOverlays(ui, connection, onOpenPane = {})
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
        ConnectionStatus.Connected -> buildString {
            append("Session ").append(connection.profile.session)
            if (isCore) {
                append(", herdr-core")
                snapshot?.let { if (it.version.isNotBlank()) append(" ").append(it.version) }
            } else {
                snapshot?.let { if (it.version.isNotBlank()) append(", herdr ").append(it.version) }
            }
        }
        is ConnectionStatus.Connecting -> "Connecting…"
        is ConnectionStatus.Reconnecting -> "Offline, showing the last known state"
        is ConnectionStatus.Failed -> "Not connected"
        ConnectionStatus.Idle -> ""
    }

@Composable
internal fun LoadingOrEmpty(status: ConnectionStatus) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (status is ConnectionStatus.Connecting || status is ConnectionStatus.Reconnecting) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text(
                    (status as? ConnectionStatus.Connecting)?.step ?: "Waiting for the machine…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun SpacesContent(
    snapshot: SessionSnapshot,
    stale: Boolean,
    onOpenSpace: (String) -> Unit,
    onSpaceAction: ((SessionDialog) -> Unit)? = null,
    details: (@Composable () -> Unit)? = null,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().alpha(if (stale) 0.6f else 1f),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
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

/** The workspace's server state and order are authoritative, including unknown/idle. */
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
        androidx.compose.foundation.layout.Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatusLabel(workspace.agentStatus)
            Text("${count(workspace.tabCount, "tab")}, ${count(workspace.paneCount, "pane")}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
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
