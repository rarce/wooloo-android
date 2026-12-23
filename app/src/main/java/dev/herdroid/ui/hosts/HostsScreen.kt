package dev.herdroid.ui.hosts

import dev.herdroid.ui.components.ReadableWidth
import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import dev.herdroid.ui.components.StatusDot
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.herdroid.app
import androidx.compose.ui.res.stringResource
import dev.herdroid.R
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.data.HostProfile
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.ui.components.ComposerDrafts
import dev.herdroid.ui.components.EmptyState
import dev.herdroid.ui.components.SessionListRow
import dev.herdroid.ui.components.ListRowPosition
import dev.herdroid.ui.components.AgentStatusSummary
import dev.herdroid.ui.session.count

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostsScreen(
    onOpenHost: (String) -> Unit,
    onOpenAgent: (String, String) -> Unit,
    onAddHost: () -> Unit,
    onScanQr: () -> Unit,
    onEditHost: (String) -> Unit,
    onKeys: () -> Unit,
    onSettings: () -> Unit,
) {
    val app = LocalContext.current.app
    val hosts by app.hosts.hosts.collectAsState()
    val connections by app.connections.connections.collectAsState()
    val scope = rememberCoroutineScope()
    val edits = remember { BackgroundEdit() }
    BusyBackHandler(edits)
    var pendingDelete by remember { mutableStateOf<HostProfile?>(null) }

    val snackbar = remember { SnackbarHostState() }
    Scaffold(
        snackbarHost = { EditSnackbarHost(edits, snackbar) },
        topBar = {
            TopAppBar(
                expandedHeight = maxOf(64.dp, 48.dp * LocalDensity.current.fontScale),
                title = { Text("Machines") },
                actions = {
                    IconButton(onClick = onScanQr) { Icon(Icons.Outlined.QrCodeScanner, "Scan wooloo QR") }
                    IconButton(onClick = onKeys) { Icon(Icons.Outlined.Key, "SSH keys") }
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            if (hosts.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = onAddHost,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    // Material clears the text's semantics: the icon carries the button's name.
                    icon = { Icon(Icons.Outlined.Add, "Add machine") },
                    text = { Text("Add machine") },
                )
            }
        },
    ) { padding ->
        if (hosts.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.Dns,
                title = "Add your first machine",
                body = "Scan the Remote Access QR in wooloo, or add a machine to see its spaces and agents.",
                modifier = Modifier.padding(padding),
            ) {
                Spacer(Modifier.height(8.dp))
                Button(onClick = onScanQr) {
                    Icon(Icons.Outlined.QrCodeScanner, null)
                    Text("  Scan wooloo QR")
                }
                OutlinedButton(onClick = onAddHost) {
                    Icon(Icons.Outlined.Add, null)
                    Text("  Add a machine")
                }
                TextButton(enabled = !edits.busy, onClick = {
                    edits.submit(scope, "Could not add the demo machine. Try again.",
                        work = { app.hosts.demo() },
                        success = { onOpenHost(it.id) })
                }) {
                    Icon(Icons.Outlined.PlayCircle, null)
                    Text("  Try the demo machine")
                }
                Text(
                    "No server needed: a simulated herdr session with agents runs on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            // Agents waiting on the user are the reason to open the app: show them, and remember a collapse.
            var expanded by rememberSaveable { mutableStateOf(true) }
            val waiting = hosts.flatMap { host ->
                key(host.id) {
                    val connection = connections[host.id]
                    val snapshot = connection?.snapshot?.collectAsState()?.value
                    val status = connection?.status?.collectAsState()?.value
                    val stale = connection?.snapshotHealth?.collectAsState()?.value?.stale ?: true
                    snapshot?.waitingAgents().orEmpty().map { agent ->
                        val space = snapshot?.workspace(agent.workspaceId)?.label.orEmpty().ifBlank { agent.workspaceId }
                        WaitingRow(host, agent, space, status is ConnectionStatus.Connected && !stale)
                    }
                }
            }
            // Once nobody waits, the next agent that does is shown again.
            LaunchedEffect(waiting.isEmpty()) { if (waiting.isEmpty()) expanded = true }
            ReadableWidth { gutter ->
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = gutter, end = gutter,
                        top = padding.calculateTopPadding() + 4.dp,
                        bottom = padding.calculateBottomPadding() + 96.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (waiting.isNotEmpty()) {
                        item {
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(role = Role.Button) { expanded = !expanded }
                                    .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                                    .heightIn(min = 48.dp).padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                StatusDot(waiting.first().agent.agentStatus)
                                Text("Needs you", style = MaterialTheme.typography.titleMedium)
                                Text(waiting.size.toString(), Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                            }
                        }
                        if (expanded) {
                            itemsIndexed(waiting, key = { _, row -> "reply:${row.host.id.length}:${row.host.id}:${row.agent.paneId}" }) { index, row ->
                                val top = if (index == 0) 14.dp else 0.dp
                                val bottom = if (index == waiting.lastIndex) 14.dp else 0.dp
                                Surface(
                                    shape = RoundedCornerShape(top, top, bottom, bottom),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                ) {
                                    Column(Modifier.fillMaxWidth().clickable(enabled = row.live, role = Role.Button,
                                        onClickLabel = "Open terminal") { onOpenAgent(row.host.id, row.agent.paneId) }) {
                                        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(row.agent.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(row.agent.subtitle.orEmpty(), style = MaterialTheme.typography.bodyMedium,
                                                minLines = 1, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Text(listOfNotNull(row.host.displayName, row.space, "Cached".takeUnless { row.live })
                                                .joinToString(" · "), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (index < waiting.lastIndex) HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                                    }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(12.dp)) }
                    }
                    itemsIndexed(hosts, key = { _, host -> host.id }) { index, host ->
                        HostCard(
                            host = host,
                            position = ListRowPosition.at(index, hosts.size),
                            connection = connections[host.id],
                            onOpen = { onOpenHost(host.id) },
                            onEdit = { onEditHost(host.id) },
                            onDisconnect = {
                                edits.submit(scope, "Could not disconnect this machine. Try again.",
                                    work = { app.connections.disconnect(host.id) })
                            },
                            onDelete = { if (!edits.busy) pendingDelete = host },
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { host ->
        AlertDialog(
            onDismissRequest = { if (edits.busy) edits.holdBack() else pendingDelete = null },
            title = { Text("Remove ${host.displayName}?") },
            text = {
                Column {
                    Text("This forgets the machine on this phone. Your herdr session and agents keep running.")
                    BusyStatus(edits, "Working…")
                    edits.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !edits.busy, onClick = {
                    if (edits.busy) return@TextButton
                    edits.submit(scope, "Could not remove this machine. Try again.", work = {
                        app.connections.disconnect(host.id)
                        app.preferences.setAgentQuotas(host, false)
                        app.hosts.deleteWithCredentials(host.id, app.secrets)
                    }, success = { pendingDelete = null; ComposerDrafts.shared.discardHost(host.id) })
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(enabled = !edits.busy, onClick = { if (!edits.busy) pendingDelete = null }) { Text("Cancel") } },
        )
    }
}

private data class WaitingRow(val host: HostProfile, val agent: AgentInfo, val space: String, val live: Boolean)

@Composable
private fun HostCard(
    host: HostProfile,
    connection: HerdrConnection?,
    position: ListRowPosition,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDisconnect: () -> Unit,
    onDelete: () -> Unit,
) {
    val status = connection?.status?.collectAsState()?.value ?: ConnectionStatus.Idle
    val snapshot = connection?.snapshot?.collectAsState()?.value
    val stale = connection?.snapshotHealth?.collectAsState()?.value?.stale ?: true
    HostItem(host, status, snapshot, connection != null, onOpen, onEdit, onDisconnect, onDelete, position, stale)
}

/** Machine connection state stays distinct from the agent states received from herdr. */
@Composable
internal fun HostItem(
    host: HostProfile,
    status: ConnectionStatus,
    snapshot: SessionSnapshot?,
    canDisconnect: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDisconnect: () -> Unit,
    onDelete: () -> Unit,
    position: ListRowPosition = ListRowPosition(),
    snapshotStale: Boolean = false,
) {
    var menu by remember { mutableStateOf(false) }
    val live = status is ConnectionStatus.Connected
    SessionListRow(
        onOpen = onOpen,
        onLongClick = { menu = true },
        actionLabel = "Machine actions",
        position = position,
        trailing = {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Outlined.MoreVert, "Machine actions for ${host.displayName}")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    // The demo machine has nothing to configure.
                    if (!host.demo) DropdownMenuItem(text = { Text("Edit") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                        onClick = { menu = false; onEdit() })
                    if (canDisconnect) {
                        DropdownMenuItem(text = { Text("Disconnect") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Logout, null) },
                            onClick = { menu = false; onDisconnect() })
                    }
                    DropdownMenuItem(text = { Text("Remove") }, leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                        onClick = { menu = false; onDelete() })
                }
            }
        },
    ) {
        Text(host.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(host.target + if (host.session != "default") " / ${host.session}" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (live && snapshotStale) stringResource(R.string.snapshot_connected_stale) else statusLine(status, host), style = MaterialTheme.typography.bodySmall,
                color = if (status is ConnectionStatus.Failed) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant)
            if (live && snapshot != null) {
                Text(count(snapshot.workspaces.size, "space"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // A machine on its way to a snapshot keeps the summary's line, so the cards below don't jump
        // when it arrives; an idle or failed one without agents to sum up has none ("Last connected…"
        // was followed by an empty line).
        val awaitingSnapshot = status is ConnectionStatus.Connected || status is ConnectionStatus.Connecting ||
            status is ConnectionStatus.Reconnecting
        if (snapshot != null || awaitingSnapshot) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (snapshot == null) {
                    Text("", style = MaterialTheme.typography.bodySmall)
                } else {
                    if (!live || snapshotStale) Text(stringResource(R.string.snapshot_cached_agents),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AgentStatusSummary(snapshot.agents)
                }
            }
        }
    }
}

private fun statusLine(status: ConnectionStatus, host: HostProfile): String = when (status) {
    is ConnectionStatus.Connecting -> status.step
    is ConnectionStatus.Reconnecting -> "Offline. Reconnecting: ${status.reason}"
    is ConnectionStatus.Failed -> status.message.lineSequence().first()
    ConnectionStatus.Connected -> "Connected"
    ConnectionStatus.Idle -> host.lastConnectedAt?.let { "Last connected ${relativeTime(it)}" }
        ?: "Tap to connect"
}

fun relativeTime(epochMs: Long): String {
    val delta = (System.currentTimeMillis() - epochMs) / 1000
    return when {
        delta < 60 -> "just now"
        delta < 3600 -> "${delta / 60} min ago"
        delta < 86_400 -> "${delta / 3600} h ago"
        else -> "${delta / 86_400} d ago"
    }
}
