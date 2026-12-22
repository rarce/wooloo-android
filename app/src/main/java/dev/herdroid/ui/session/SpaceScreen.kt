package dev.herdroid.ui.session

import androidx.compose.runtime.mutableIntStateOf
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.components.ReadableWidth
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.Workspaces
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.herdroid.app
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.PaneInfo
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.TabPanes
import dev.herdroid.ui.components.ConnectionPrompts
import dev.herdroid.ui.components.EmptyState
import dev.herdroid.ui.components.StatusDot
import dev.herdroid.ui.components.SessionListRow
import dev.herdroid.ui.components.ListRowPosition
import dev.herdroid.ui.theme.Mono

/** Inside one space: its tabs, each listing its panes (agents and shells) in layout order. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceScreen(
    hostId: String,
    workspaceId: String,
    onBack: () -> Unit,
    onOpenPane: (String) -> Unit,
    onEditHost: () -> Unit,
) {
    val app = LocalContext.current.app
    var popped by remember { mutableStateOf(false) }
    fun popOnce() {
        if (!popped) {
            popped = true
            onBack()
        }
    }
    var connects by remember { mutableIntStateOf(0) }
    val connection = remember(hostId, connects) { app.connections.connect(hostId) }
    if (connection == null) {
        LaunchedEffect(Unit) { popOnce() }
        return
    }
    val core by connection.core.collectAsState()
    val disconnected = isDisconnected(app.connections, connection)
    val liveStatus by connection.status.collectAsState()
    // Whatever state it ended in, nothing about it can be retried.
    val status = if (disconnected) ConnectionStatus.Idle else liveStatus
    val snapshot by connection.snapshot.collectAsState()
    val snapshotHealth by connection.snapshotHealth.collectAsState()
    val prompt by connection.prompt.collectAsState()
    val onConnect = if (disconnected) ({ connects++; Unit }) else null
    val snackbar = remember { SnackbarHostState() }
    val ui = rememberSessionUi(connection, snackbar)
    var menu by remember { mutableStateOf(false) }
    val isCore = core != null
    val layoutLocked = isCore && snapshot?.layoutUnreadable == true
    val workspace = snapshot?.workspace(workspaceId)

    // The space was closed (here or on the desktop): go back up to the spaces.
    var seen by remember { mutableStateOf(false) }
    LaunchedEffect(workspace, status, snapshotHealth.stale) {
        if (workspace != null) seen = true
        else if (seen && status == ConnectionStatus.Connected && !snapshotHealth.stale) popOnce()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                expandedHeight = maxOf(64.dp, 48.dp * LocalDensity.current.fontScale),
                title = {
                    Column {
                        Text(
                            workspace?.let { it.label.ifBlank { "Space ${it.number}" } } ?: "Space",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            connection.profile.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = ::popOnce) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to spaces") }
                },
                actions = {
                    if (workspace != null && !layoutLocked) {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Space actions") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                SpaceMenuItems(workspace, onAction = { ui.dialog = it }) { menu = false }
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                RefreshBox(connection) {
                    val snap = snapshot
                    if (snap != null && workspace == null && status == ConnectionStatus.Connected && !snapshotHealth.stale && !seen) {
                        EmptyState(
                            icon = Icons.Outlined.Workspaces,
                            title = "Space not found",
                            body = "This space is no longer open.",
                        ) {
                            FilledTonalButton(onClick = ::popOnce) { Text("Back to spaces") }
                        }
                    } else if (snap == null || workspace == null) {
                        MissingContent(status, snapshotHealth, onRetry = { connection.retryNow() },
                            onRefresh = { connection.requestRefresh() }, onEditHost = onEditHost, onConnect = onConnect)
                    } else {
                        SpaceContent(
                            snapshot = snap,
                            workspaceId = workspaceId,
                            stale = status !is ConnectionStatus.Connected || snapshotHealth.stale,
                            onOpenPane = onOpenPane,
                            onPaneMenu = { ui.paneSheet = it },
                            onCompose = { ui.composeFor = it },
                            onAction = if (layoutLocked) null else ({ ui.dialog = it }),
                            onSplit = if (layoutLocked) null else ({ pane, dir -> ui.act("Split") { splitPane(pane.paneId, dir).map { } } }),
                        )
                    }
                }
            }
            if (layoutLocked) LayoutLockedBanner()
            StatusBanners(status, snapshotHealth, contentMissing = workspace == null, onRetry = { connection.retryNow() },
                onRefresh = { connection.requestRefresh() }, onEditHost = onEditHost, onConnect = onConnect)
        }
    }

    ConnectionPrompts(connection, prompt)
    SessionOverlays(ui, connection, onOpenPane)
}

@Composable
internal fun SpaceContent(
    snapshot: SessionSnapshot,
    workspaceId: String,
    stale: Boolean,
    onOpenPane: (String) -> Unit,
    onPaneMenu: ((PaneInfo) -> Unit)? = null,
    onCompose: (AgentInfo) -> Unit,
    onAction: ((SessionDialog) -> Unit)? = null,
    onSplit: ((PaneInfo, String) -> Unit)? = null,
) {
    val groups = snapshot.tabGroupsIn(workspaceId)
    // A lone tab without a stored name of its own is just the space: a plain list of its panes.
    val plain = groups.size == 1 && !groups[0].tab.hasStoredLabel
    ReadableWidth { gutter ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = gutter, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            if (groups.none { group -> group.panes.any { snapshot.agentFor(it.paneId) != null } }) {
                item(key = "no-agents") {
                    Text(
                        "No agents here yet. Open a pane and start one, like claude or codex.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp),
                    )
                }
            }
            groups.forEachIndexed { groupIndex, group ->
                item(key = "tab-" + group.tab.tabId) {
                    TabHeader(
                        group = group,
                        plain = plain,
                        snapshot = snapshot,
                        onOpenPane = onOpenPane,
                        onAction = onAction,
                        onSplit = onSplit,
                        modifier = Modifier.padding(top = if (groupIndex == 0) 0.dp else 20.dp),
                    )
                }
                // A split tab's map opens its card, on the rows' surface: it shows where they sit.
                val mapped = (snapshot.layout(group.tab.tabId)?.panes?.size ?: 0) > 1
                if (mapped) {
                    item(key = "map-" + group.tab.tabId) {
                        TabMap(snapshot, group, plain, onOpenPane)
                    }
                }
                val numbers = snapshot.paneNumbers(group.tab.tabId)
                itemsIndexed(group.panes, key = { _, it -> "pane-" + it.paneId }) { index, pane ->
                    val agent = snapshot.agentFor(pane.paneId)
                    val position = ListRowPosition.at(index, group.panes.size).let { if (mapped) it.copy(first = false) else it }
                    val number = numbers[pane.paneId]
                    if (agent != null) {
                        AgentRow(
                            agent = agent,
                            number = number,
                            position = position,
                            canReply = !stale,
                            onOpen = { onOpenPane(pane.paneId) },
                            onReply = { onCompose(agent) },
                            onLongClick = onPaneMenu?.let { menuAction -> { menuAction(pane) } },
                        )
                    } else {
                        ShellRow(
                            pane = pane,
                            number = number,
                            position = position,
                            onOpen = { onOpenPane(pane.paneId) },
                            onLongClick = onPaneMenu?.let { menuAction -> { menuAction(pane) } },
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(48.dp)) }
        }
    }
}

/**
 * A split tab's layout, as the first block of its card. Touch still opens a tile, but screen readers
 * get one node: the rows below carry the actions.
 */
@Composable
private fun TabMap(snapshot: SessionSnapshot, group: TabPanes, plain: Boolean, onOpenPane: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val description = "Layout of ${if (plain) "this space" else group.tab.displayLabel}, ${group.panes.size} panes"
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
            .background(colors.surfaceContainer),
    ) {
        LayoutPreview(snapshot, group.tab.tabId, onOpenPane,
            Modifier.padding(10.dp).clearAndSetSemantics { contentDescription = description })
        HorizontalDivider(Modifier.padding(start = 14.dp), color = colors.outlineVariant.copy(alpha = 0.65f))
    }
}

/** How many panes a tab holds, when it holds more than one. */
internal fun paneCountLabel(count: Int): String? = if (count > 1) "$count panes" else null

/** A tab's name, state, pane count and menu. [plain], a lone unnamed tab, is titled "Terminals". */
@Composable
private fun TabHeader(
    group: TabPanes,
    plain: Boolean,
    snapshot: SessionSnapshot,
    onOpenPane: (String) -> Unit,
    onAction: ((SessionDialog) -> Unit)?,
    onSplit: ((PaneInfo, String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val tab = group.tab
    var menu by remember { mutableStateOf(false) }
    Column(modifier.padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!plain) StatusDot(tab.agentStatus, size = 8.dp)
                Text(
                    if (plain) "Terminals" else tab.displayLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (plain || tab.focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                paneCountLabel(group.panes.size)?.let { count ->
                    Text(
                        count,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            if (onAction != null || onSplit != null) {
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Outlined.MoreVert, if (plain) "Tab actions" else "Actions for ${tab.displayLabel}", Modifier.size(20.dp))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        val target = group.panes.firstOrNull { it.focused } ?: group.panes.firstOrNull()
                        if (target != null && onSplit != null) {
                            DropdownMenuItem(
                                text = { Text("Split right") },
                                leadingIcon = { Icon(Icons.Outlined.ViewColumn, null) },
                                onClick = { menu = false; onSplit(target, "right") },
                            )
                            DropdownMenuItem(
                                text = { Text("Split down") },
                                leadingIcon = { Icon(Icons.Outlined.ViewAgenda, null) },
                                onClick = { menu = false; onSplit(target, "down") },
                            )
                        }
                        if (onAction != null) {
                            DropdownMenuItem(
                                text = { Text("Rename tab") },
                                leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                onClick = { menu = false; onAction(SessionDialog.RenameTab(tab)) },
                            )
                            DropdownMenuItem(
                                text = { Text("Close tab") },
                                leadingIcon = { Icon(Icons.Outlined.Close, null) },
                                onClick = { menu = false; onAction(SessionDialog.CloseTab(tab)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Agent and shell rows share a leading slot, so their names line up within a tab. In a split tab the
 * pane's number follows the mark, in a fixed width; screen readers hear "Pane 3" before the name.
 */
@Composable
private fun LeadingSlot(number: Int?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) { content() }
        if (number != null) {
            Text(
                number.toString(),
                style = MaterialTheme.typography.labelMedium,
                fontFamily = Mono,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.widthIn(min = 14.dp).clearAndSetSemantics { contentDescription = paneNumberDescription(number) },
            )
        }
    }
}

/** All agent states use one compact row, so state changes never resize or reorder the list. */
@Composable
internal fun AgentRow(
    agent: AgentInfo,
    position: ListRowPosition,
    number: Int? = null,
    canReply: Boolean,
    onOpen: () -> Unit,
    onReply: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    SessionListRow(
        onOpen = onOpen,
        onLongClick = onLongClick,
        actionLabel = "Pane actions",
        position = position,
        // With large text the row runs to several lines: its mark stays by the name, on the first.
        leading = {
            val largeText = LocalDensity.current.fontScale > 1.3f
            val nameLine = with(LocalDensity.current) { MaterialTheme.typography.titleMedium.lineHeight.toDp() }
            LeadingSlot(number, if (largeText) Modifier.padding(top = ((nameLine - 18.dp) / 2).coerceAtLeast(0.dp)) else Modifier) {
                StatusDot(agent.agentStatus, size = 8.dp)
            }
        },
        leadingAlignment = if (LocalDensity.current.fontScale > 1.3f) Alignment.Top else Alignment.CenterVertically,
        focused = agent.focused,
        trailing = {
            IconButton(onClick = onReply, enabled = canReply) {
                Icon(Icons.AutoMirrored.Outlined.Chat, "Message ${agent.displayName}")
            }
        },
    ) {
        val largeText = LocalDensity.current.fontScale > 1.3f
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(agent.displayName, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!largeText) {
                Text(agent.statusLabel(), modifier = Modifier.widthIn(max = 96.dp), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (largeText) {
            Text(agent.statusLabel(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        agent.subtitle?.takeUnless { it == agent.displayName }?.let { subtitle ->
            // A blocked agent's subtitle is why it waits ("Wants to run: npm run migrate"). With large
            // text it gets up to three lines, so the command isn't cut; at default sizes every row keeps
            // one line, so a state change never resizes the list.
            Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (largeText && agent.agentStatus == AgentStatus.BLOCKED) 3 else 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A pane without an agent (shell, server, logs): terminal glyph, title and working directory. */
@Composable
private fun ShellRow(pane: PaneInfo, number: Int?, position: ListRowPosition, onOpen: () -> Unit, onLongClick: (() -> Unit)?) {
    SessionListRow(
        onOpen = onOpen,
        onLongClick = onLongClick,
        actionLabel = "Pane actions",
        position = position,
        leading = {
            LeadingSlot(number) { Icon(Icons.Outlined.Terminal, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        },
        focused = pane.focused,
    ) {
        Text(pane.displayTitle, style = MaterialTheme.typography.titleMedium, fontFamily = Mono,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        val detail = listOfNotNull(
            pane.terminalTitleStripped?.takeIf { it.isNotBlank() && it != pane.displayTitle },
            pane.foregroundCwd ?: pane.cwd,
        ).firstOrNull()
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = if (detail.startsWith("/") || detail.startsWith("~")) Mono else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
