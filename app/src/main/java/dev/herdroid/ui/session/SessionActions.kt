package dev.herdroid.ui.session

import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.PaneKeys
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.KeysNotSentException
import dev.herdroid.herdr.KeysUnconfirmedException
import dev.herdroid.herdr.PaneInfo
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.TabInfo
import dev.herdroid.herdr.WorkspaceInfo
import dev.herdroid.ui.components.AnsweredAlreadyException
import dev.herdroid.ui.components.ComposerDrafts
import dev.herdroid.ui.components.ComposerSheet
import dev.herdroid.ui.components.ConfirmDialog
import dev.herdroid.ui.components.DiscardClosedPaneDrafts
import dev.herdroid.ui.components.FieldSpec
import dev.herdroid.ui.components.rememberFinishOpening
import dev.herdroid.ui.components.FormDialog
import dev.herdroid.ui.components.ImageAttachments
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.ui.components.UncheckedReplyException
import dev.herdroid.ui.components.UnseenPromptException
import dev.herdroid.ui.components.checkStillOpen
import dev.herdroid.ui.components.draftKey
import dev.herdroid.ui.components.failedActionNotice
import dev.herdroid.ui.components.rememberOpenPanes
import dev.herdroid.ui.components.showMessageFailed
import dev.herdroid.ui.components.showReplyFailed
import dev.herdroid.ui.components.showReplySent
import dev.herdroid.ui.components.unconfirmedReplyNotice
import dev.herdroid.ui.terminal.PromptOptions
import dev.herdroid.ui.terminal.composerAnswers
import dev.herdroid.ui.terminal.isClaudeAgent
import dev.herdroid.ui.terminal.paneRectIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

/** The height of a pane's screen, or 0 when it isn't known. */
internal fun paneRows(snapshot: SessionSnapshot?, paneId: String): Int {
    val pane = snapshot?.pane(paneId) ?: return 0
    return pane.scroll?.viewportRows?.takeIf { it > 0 }
        ?: paneRectIn(snapshot.layout(pane.tabId), paneId)?.height ?: 0
}

/** The terminal composer's answers, also marking what is checked: here no terminal shows it. All boxes have room for the mark. */
internal fun paneAnswers(prompt: PromptOptions, claude: Boolean): List<QuickReply> =
    composerAnswers(prompt, claude).mapIndexed { index, reply ->
        val checked = prompt.options.getOrNull(index)?.checked ?: return@mapIndexed reply
        reply.copy(checked = checked)
    }

internal const val TICKS_DROPPED = "Not all boxes were ticked: the sheet closed first."

/** A pending dialog on the spaces or space screen. */
internal sealed interface SessionDialog {
    data object NewSpace : SessionDialog
    data class NewTab(val workspace: WorkspaceInfo) : SessionDialog
    data class RenameSpace(val workspace: WorkspaceInfo) : SessionDialog
    data class CloseSpace(val workspace: WorkspaceInfo) : SessionDialog
    data class RenameTab(val tab: TabInfo) : SessionDialog
    data class CloseTab(val tab: TabInfo) : SessionDialog
    data class RenamePane(val pane: PaneInfo) : SessionDialog
    data class ClosePane(val pane: PaneInfo) : SessionDialog
}

/**
 * Dialogs and sheets the spaces and space screens share, plus how they run connection actions.
 * [screenSnackbar] is the screen's own host, which outlives every sheet; [sheetSnackbar] is the
 * host of the composer sheet on screen, if any.
 */
@Stable
internal class SessionUi(
    val screenSnackbar: SnackbarHostState,
    val act: (label: String, block: suspend HerdrConnection.() -> Result<Unit>) -> Unit,
) {
    var dialog by mutableStateOf<SessionDialog?>(null)
    var paneSheet by mutableStateOf<PaneInfo?>(null)
    var composeFor by mutableStateOf<AgentInfo?>(null)
    var sheetSnackbar by mutableStateOf<SnackbarHostState?>(null)

    /** The host the user can see now: an open sheet covers the screen's. */
    val visibleSnackbar: SnackbarHostState get() = sheetSnackbar ?: screenSnackbar
}

@Composable
internal fun rememberSessionUi(connection: HerdrConnection, snackbar: SnackbarHostState): SessionUi {
    val scope = rememberCoroutineScope()
    return remember(connection, snackbar) {
        SessionUi(snackbar) { label, block ->
            scope.launch {
                connection.block().onFailure {
                    snackbar.showSnackbar(failedActionNotice(label, it))
                }
            }
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun SessionOverlays(
    ui: SessionUi,
    connection: HerdrConnection,
    onOpenPane: (String) -> Unit,
    drafts: ComposerDrafts = ComposerDrafts.shared,
    readPane: suspend (paneId: String, lines: Int) -> Result<String> = connection::readPane,
    screenRows: (SessionSnapshot?, paneId: String) -> Int = ::paneRows,
    lines: PaneLines = PaneLines.of(connection),
    withPaneKeys: suspend (paneId: String, use: suspend (PaneKeys) -> Result<Unit>) -> Result<Unit> = connection::withPaneKeys,
) {
    val act = ui.act
    val scope = rememberCoroutineScope()
    val core by connection.core.collectAsState()
    val snapshot by connection.snapshot.collectAsState()
    val isCore = core != null
    val layoutLocked = isCore && snapshot?.layoutUnreadable == true
    DiscardClosedPaneDrafts(connection, drafts)
    ui.paneSheet?.let { pane ->
        PaneActionsSheet(
            pane = pane,
            canSplit = !layoutLocked,
            canZoom = !isCore,
            onDismiss = { ui.paneSheet = null },
            onOpen = { ui.paneSheet = null; onOpenPane(pane.paneId) },
            onRename = { ui.paneSheet = null; ui.dialog = SessionDialog.RenamePane(pane) },
            onZoom = { ui.paneSheet = null; act("Zoom") { zoomPane(pane.paneId) } },
            onSplit = { dir -> ui.paneSheet = null; act("Split") { splitPane(pane.paneId, dir).map { } } },
            onClose = { ui.paneSheet = null; ui.dialog = SessionDialog.ClosePane(pane) },
        )
    }

    val dropped = lines.dropped
    LaunchedEffect(dropped) {
        // A sheet opened, or closed, over the notice takes it along.
        if (lines.takeDropped()) scope.launch {
            snapshotFlow { ui.visibleSnackbar }.mapLatest { it.showReplyFailed(TICKS_DROPPED) }.first()
        }
    }

    ui.composeFor?.let { opened -> key(opened.paneId) {
        // Live: the agent can stop waiting, or ask something else, while the sheet is open.
        val agent = snapshot?.agentFor(opened.paneId) ?: opened
        val status by connection.status.collectAsState()
        val context by connection.remoteContext.collectAsState()
        val draftKey = connection.draftKey(context, opened.paneId)
        val terminalId = rememberOpenPanes(connection, context)?.get(opened.paneId)
        val blocked = agent.agentStatus == AgentStatus.BLOCKED
        val pane = snapshot?.pane(agent.paneId)
        val line = remember(lines) { lines.enter(opened.paneId) }
        val prompt = remember(connection, line) {
            PanePrompt({ screenRows(connection.snapshot.value, opened.paneId) }, turn = {
                connection.snapshot.value?.agentFor(opened.paneId)?.let { PanePrompt.Turn(it.agentStatus, it.stateChangeSeq) }
            }, line = line, onDropped = lines::droppedTicks) { rows -> readPane(opened.paneId, rows) }
        }
        LaunchedEffect(prompt, blocked, agent.stateChangeSeq, status == ConnectionStatus.Connected) {
            if (blocked) prompt.refresh() else prompt.forget()
        }
        // Neither a key waiting to know whether it would answer something nor the boxes still to be ticked outlive the sheet.
        DisposableEffect(prompt) { onDispose { prompt.close(); lines.leave(opened.paneId) } }
        val state = prompt.state.takeIf { blocked || prompt.found }
        val shown = state as? PanePrompt.State.Shown
        // While it is read again, what was asked stays in place, turned off.
        val drawn = shown ?: prompt.old.takeIf { state == PanePrompt.State.Reading }
        val claude = isClaudeAgent(agent.agent, agent.displayAgent, pane?.agentName)
        val snackbar = remember(agent.paneId) { SnackbarHostState() }
        DisposableEffect(snackbar) {
            ui.sheetSnackbar = snackbar
            // Another sheet may have taken over already; only clear our own.
            onDispose { if (ui.sheetSnackbar === snackbar) ui.sheetSnackbar = null }
        }
        ComposerSheet(
            snackbar = snackbar,
            title = "Message ${agent.displayName}",
            agentStatus = agent.agentStatus,
            isAgent = true,
            question = drawn?.screen?.question,
            answers = drawn?.let {
                paneAnswers(it.screen.prompt, claude)
            }.orEmpty(),
            asking = drawn?.asked(),
            readingPrompt = state == PanePrompt.State.Reading || prompt.ticking,
            ticking = prompt.ticking,
            checkingPane = prompt.checking,
            maybeAsking = !blocked && state == PanePrompt.State.Unrecognized,
            onOpenTerminal = if (state != PanePrompt.State.Unrecognized) null else ({
                ui.composeFor = null
                onOpenPane(agent.paneId)
            }),
            drafts = drafts,
            draftKey = draftKey,
            terminalId = terminalId,
            onDismiss = { ui.composeFor = null },
            onFailedAfterClose = { reason, closed ->
                scope.launch { ui.visibleSnackbar.showMessageFailed(agent.displayName, reason, closed) }
            },
            onQuickReply = { reply ->
                scope.launch {
                    // The sheet may have closed, reopened or changed agent since the tap, and a
                    // snackbar no host shows never returns: use whichever host is up now.
                    // The agent may have asked something since what is on screen was drawn.
                    fun waiting() = (connection.snapshot.value?.agentFor(opened.paneId) ?: agent).agentStatus == AgentStatus.BLOCKED
                    val result = prompt.send(reply, if (reply.ticks != null) drawn else shown, ::waiting, claude) { withPaneKeys(agent.paneId, it) }
                    val unconfirmed = result.exceptionOrNull() is KeysUnconfirmedException
                    // Unconfirmed, a question that the status doesn't tell of may still wait: nothing else would show it again.
                    val asking = blocked || unconfirmed && shown != null
                    if (reply.ticks != null) launch { prompt.settle(find = !blocked) }
                    else if (asking && (result.isSuccess || unconfirmed)) launch { prompt.refresh(find = !blocked) }
                    result.onSuccess {
                        // The box shows it. Over the question, a notice would keep the next ones from being ticked.
                        if (reply.ticks == null) ui.visibleSnackbar.showReplySent("Sent ${reply.label} to ${agent.displayName}")
                    }.onFailure {
                        if (it !is AnsweredAlreadyException) ui.visibleSnackbar.showReplyFailed(
                            if (unconfirmed) unconfirmedReplyNotice(reply.label, agent.displayName)
                            else if (it is PromptChangedException || it is UnseenPromptException || it is UncheckedReplyException ||
                                it is KeysNotSentException) it.message.orEmpty()
                            else "Send to ${agent.displayName} failed: ${it.message}")
                    }
                }
            },
            onSend = { text, images, uploads ->
                runCatching {
                    val paths = ImageAttachments.upload(connection, images, uploads)
                    connection.checkStillOpen(draftKey, terminalId)
                    connection.promptAgent(agent.paneId, ImageAttachments.withPaths(text, paths)).getOrThrow()
                }.also { result ->
                    if (result.exceptionOrNull() is CancellationException) throw result.exceptionOrNull()!!
                }
            },
        )
    } }

    val dismiss = { ui.dialog = null }
    when (val d = ui.dialog) {
        null -> Unit
        SessionDialog.NewSpace -> NewSpaceDialog(connection, onDismiss = dismiss) { label, cwd ->
            dismiss()
            act("Create space") { createWorkspace(label, cwd) }
        }
        is SessionDialog.NewTab -> FormDialog(
            title = "New tab in ${d.workspace.label}",
            fields = listOf(FieldSpec("Name", placeholder = if (isCore) "Automatic" else "logs")),
            confirm = "Create",
            onDismiss = dismiss,
        ) { (label) -> dismiss(); act("Create tab") { createTab(d.workspace.workspaceId, label) } }
        is SessionDialog.RenameSpace -> FormDialog(
            title = "Rename space",
            fields = listOf(
                FieldSpec(
                    label = "Name",
                    initial = if (isCore && d.workspace.automaticName) "" else d.workspace.label,
                    placeholder = if (isCore) "Automatic (${d.workspace.label})" else "",
                ),
            ),
            confirm = "Rename",
            requireFirst = !isCore,
            onDismiss = dismiss,
        ) { (label) -> dismiss(); act("Rename") { renameWorkspace(d.workspace.workspaceId, label) } }
        is SessionDialog.CloseSpace -> ConfirmDialog(
            title = "Close ${d.workspace.label}?",
            body = "Closes ${count(d.workspace.tabCount, "tab")} and ${count(d.workspace.paneCount, "pane")}, stopping their processes.",
            confirm = "Close space",
            onDismiss = dismiss,
        ) { act("Close space") { closeWorkspace(d.workspace.workspaceId) } }
        is SessionDialog.RenameTab -> FormDialog(
            title = "Rename tab",
            fields = listOf(
                FieldSpec(
                    label = "Name",
                    initial = if (isCore) d.tab.label.takeIf { d.tab.hasStoredLabel }.orEmpty()
                    else d.tab.label.takeIf { d.tab.hasCustomLabel }.orEmpty(),
                    placeholder = if (isCore) "Automatic (${d.tab.displayLabel})" else "",
                ),
            ),
            confirm = "Rename",
            requireFirst = !isCore,
            onDismiss = dismiss,
        ) { (label) -> dismiss(); act("Rename") { renameTab(d.tab.tabId, label) } }
        is SessionDialog.CloseTab -> ConfirmDialog(
            title = "Close ${d.tab.displayLabel}?",
            body = "Closes ${count(d.tab.paneCount, "pane")} and stops their processes.",
            confirm = "Close tab",
            onDismiss = dismiss,
        ) { act("Close tab") { closeTab(d.tab.tabId) } }
        is SessionDialog.RenamePane -> FormDialog(
            title = "Rename pane",
            fields = listOf(FieldSpec("Label", d.pane.label.orEmpty())),
            confirm = "Rename",
            onDismiss = dismiss,
        ) { (label) -> dismiss(); act("Rename") { renamePane(d.pane.paneId, label) } }
        is SessionDialog.ClosePane -> ConfirmDialog(
            title = "Close ${d.pane.displayTitle}?",
            body = "The pane's process will be stopped.",
            confirm = "Close pane",
            onDismiss = dismiss,
        ) { act("Close pane") { closePane(d.pane.paneId) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaneActionsSheet(
    pane: PaneInfo,
    canSplit: Boolean = true,
    canZoom: Boolean = true,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onZoom: () -> Unit,
    onSplit: (String) -> Unit,
    onClose: () -> Unit,
) {
    // Its split rows come and go with the layout's readability, which can change while it opens.
    val sheetState = rememberModalBottomSheetState()
    val opening = rememberFinishOpening(sheetState, onDismiss)
    ModalBottomSheet(onDismissRequest = opening.close, sheetState = sheetState) {
        opening.Marker()
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(
                pane.displayTitle,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            SheetItem(Icons.Outlined.Terminal, "Open terminal", onOpen)
            SheetItem(Icons.Outlined.Edit, "Rename", onRename)
            if (canZoom) SheetItem(Icons.Outlined.CropFree, "Toggle zoom", onZoom)
            if (canSplit) {
                SheetItem(Icons.Outlined.ViewColumn, "Split right") { onSplit("right") }
                SheetItem(Icons.Outlined.ViewAgenda, "Split down") { onSplit("down") }
            }
            SheetItem(Icons.Outlined.Close, "Close pane", onClose)
        }
    }
}

@Composable
fun SheetItem(icon: ImageVector, text: String, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(text) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
