package dev.herdroid.ui.terminal

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import dev.herdroid.ui.session.paneNumberDescription
import dev.herdroid.ui.session.paneNumbers
import android.os.Build
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import dev.herdroid.ui.components.CancelInputs
import dev.herdroid.ui.components.rememberPressedClick
import dev.herdroid.ui.components.StatusDot
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.view.WindowCompat
import dev.herdroid.app
import dev.herdroid.connection.AgentAlert
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.data.UiPreferences
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.herdr.PaneInfo
import dev.herdroid.herdr.PaneLayoutRect
import dev.herdroid.herdr.PaneLayoutSnapshot
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.TabInfo
import dev.herdroid.herdr.RemoteCommand
import dev.herdroid.terminal.KittyImage
import dev.herdroid.terminal.PerPrompt
import dev.herdroid.terminal.PromptAsks
import dev.herdroid.terminal.SelectionCopy
import dev.herdroid.terminal.SelectionPlace
import dev.herdroid.terminal.TerminalView
import dev.herdroid.terminal.TerminalViewListener
import dev.herdroid.ui.components.AgentKeyReplies
import dev.herdroid.ui.components.ComposerDrafts
import dev.herdroid.ui.components.ComposerSheet
import dev.herdroid.ui.components.DiscardClosedPaneDrafts
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.ShellQuickReplies
import dev.herdroid.ui.components.checkStillOpen
import dev.herdroid.ui.components.millisSinceInput
import dev.herdroid.ui.components.rememberFinishOpening
import dev.herdroid.ui.components.draftKey
import dev.herdroid.ui.components.failedActionNotice
import dev.herdroid.ui.components.rememberOpenPanes
import dev.herdroid.ui.components.showMessageFailed
import dev.herdroid.ui.components.showReplyFailed
import dev.herdroid.ui.components.showReplySent
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.ui.components.ConfirmDialog
import dev.herdroid.ui.components.SnapshotBanner
import dev.herdroid.ui.components.ConnectionBanner
import dev.herdroid.ui.components.ConnectionPrompts
import dev.herdroid.ui.components.FieldSpec
import dev.herdroid.ui.components.FormDialog
import dev.herdroid.ui.components.ImageAttachments
import dev.herdroid.ui.components.StatusPill
import dev.herdroid.ui.components.fadingEdges
import dev.herdroid.ui.components.verticalFadingEdges
import dev.herdroid.ui.session.SheetItem
import dev.herdroid.ui.session.PaneLines
import dev.herdroid.ui.session.TICKS_DROPPED
import dev.herdroid.ui.theme.WoolooMobileTheme
import dev.herdroid.ui.theme.LocalStatusColors
import dev.herdroid.ui.theme.Mono
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * The terminal is always dark, whatever the system theme: light chrome around a dark terminal
 * reads as two different apps.
 */
@Composable
fun TerminalScreen(
    hostId: String,
    initialPaneId: String,
    onBack: () -> Unit,
    onEditHost: () -> Unit,
    onOpenInSpace: (workspaceId: String, paneId: String) -> Unit,
    onPaneClosed: () -> Unit,
    onEditKeys: () -> Unit = {},
) {
    val view = LocalView.current
    val darkTheme = isSystemInDarkTheme()
    DisposableEffect(view, darkTheme) {
        val window = (view.context as? Activity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose {
            bars?.isAppearanceLightStatusBars = !darkTheme
            bars?.isAppearanceLightNavigationBars = !darkTheme
        }
    }
    WoolooMobileTheme(darkTheme = true) {
        // Surface resets LocalContentColor, which otherwise leaks in from the app's light theme.
        Surface(color = MaterialTheme.colorScheme.surface) {
            TerminalScreenContent(hostId, initialPaneId, onBack, onEditHost, onOpenInSpace, onPaneClosed, onEditKeys)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TerminalScreenContent(
    hostId: String,
    initialPaneId: String,
    onBack: () -> Unit,
    onEditHost: () -> Unit,
    onOpenInSpace: (workspaceId: String, paneId: String) -> Unit,
    onPaneClosed: () -> Unit,
    onEditKeys: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    var popped by remember { mutableStateOf(false) }
    fun popOnce() {
        if (!popped) {
            popped = true
            onBack()
        }
    }
    val connection = remember(hostId) { app.connections.connect(hostId) }
    if (connection == null) {
        LaunchedEffect(Unit) { popOnce() }
        return
    }
    var paneId by rememberSaveable { mutableStateOf(initialPaneId) }
    val core by connection.core.collectAsState()
    val isCore = core != null
    val status by connection.status.collectAsState()
    val snapshot by connection.snapshot.collectAsState()
    val layoutLocked = isCore && snapshot?.layoutUnreadable == true
    val snapshotHealth by connection.snapshotHealth.collectAsState()
    val prompt by connection.prompt.collectAsState()
    val fontSize by app.preferences.fontSize.collectAsState()
    val keepScreenOn by app.preferences.keepScreenOn.collectAsState()
    val haptics by app.preferences.haptics.collectAsState()
    val inputSetting by app.preferences.terminalInputSetting.collectAsState()
    val chosenInputModes by app.preferences.paneInputModes.collectAsState()
    val pane = snapshot?.pane(paneId)
    val agent = snapshot?.agentFor(paneId)
    // Known once the snapshot lists the pane: both herdrs list an agent's pane among the agents,
    // from when it starts until it ends. Until then the last kind seen for this pane holds, also
    // across a recreation that comes back without a snapshot. A pane not listed yet, such as one
    // just split off, starts unknown.
    val paneIsAgent = pane?.let { agent != null }
    var lastKnownAgent by rememberSaveable(paneId) { mutableStateOf<Boolean?>(null) }
    SideEffect { if (paneIsAgent != null) lastKnownAgent = paneIsAgent }
    val inputMode = paneInputMode(inputSetting, chosenInputModes[UiPreferences.paneKey(hostId, paneId)],
        paneIsAgent ?: lastKnownAgent)
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val terminalKeys by app.preferences.terminalKeys.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    // Of a sheet that closed as its space gave way to this terminal.
    val sheets = remember(connection) { PaneLines.of(connection) }
    LaunchedEffect(sheets.dropped) { if (sheets.takeDropped()) scope.launch { snackbar.showReplyFailed(TICKS_DROPPED) } }

    val controller = remember(hostId, paneId) { TerminalController(connection, paneId) }
    // Outside the quick answers, which a frame without the prompt removes for a moment.
    val answerLock = remember(controller) { AnswerLock() }
    SideEffect { controller.agentStatus(agent?.agentStatus, agent?.stateChangeSeq) }
    val claudeAgent = isClaudeAgent(agent?.agent, agent?.displayAgent, pane?.agentName)
    val blocked = agent?.agentStatus == AgentStatus.BLOCKED
    // The screen only shows the active prompt while scrolled to the bottom.
    val detectOptions = (pane?.scroll?.offsetFromBottom ?: 0L) == 0L && (claudeAgent || blocked)
    val paneRect = pane?.let { p -> paneRectIn(snapshot?.layout(p.tabId), p.paneId) }
    LaunchedEffect(controller, paneRect, isCore) {
        controller.setPaneSize(if (isCore) null else paneRect?.width, if (isCore) null else paneRect?.height)
    }
    var fitScreen by rememberSaveable { mutableStateOf(false) }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    DisposableEffect(controller) { onDispose { controller.dispose() } }
    LaunchedEffect(isCore, paneId, controller.state, agent?.agentStatus, agent?.stateChangeSeq, lifecycleState) {
        if (lifecycleState == Lifecycle.State.RESUMED &&
            isCore &&
            controller.state == PaneState.Live &&
            agent?.agentStatus == AgentStatus.DONE
        ) {
            connection.markPaneSeen(paneId)
        }
    }

    var terminalView by remember { mutableStateOf<TerminalView?>(null) }
    var composer by remember { mutableStateOf(false) }
    var readingTerminal by remember(controller) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var longPress by remember { mutableStateOf<PressedText?>(null) }
    // Where the text selected on the terminal is, while a selection holds its screen.
    var selection by remember(controller) { mutableStateOf<SelectionPlace?>(null) }
    var history by remember(controller) { mutableStateOf(false) }
    // The terminal's image shown large, which stays while the pane goes on.
    var viewedImage by remember(controller) { mutableStateOf<KittyImage?>(null) }
    // The terminal shows what scrolled off its screen, not the live one.
    var scrolledBack by remember(controller) { mutableStateOf(false) }
    // Whether this pane is known to show its primary screen: then Core can read its history without scrolling it.
    val onPrimaryScreen = { target: String ->
        target == paneId && controller.painted &&
            synchronized(controller.model.lock) { !controller.model.emulator.alternateScreen }
    }
    val fullScreen = { synchronized(controller.model.lock) { controller.model.emulator.alternateScreen } }
    val selectionClipboard = remember(context) {
        SelectionClipboard(context.getSystemService(android.content.ClipboardManager::class.java))
    }
    var renaming by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val retainInputFocus = lifecycleState == Lifecycle.State.RESUMED &&
        controller.state is PaneState.Live && !controller.readOnly &&
        !composer && !readingTerminal && !history && viewedImage == null && !menu && longPress == null && !renaming && !closing && prompt == null

    // Keep the screen awake while watching a pane, if enabled.
    DisposableEffect(keepScreenOn) {
        val window = (context as? Activity)?.window
        if (keepScreenOn) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    // Surface other agents that need attention without leaving this pane.
    LaunchedEffect(connection) {
        presentAlerts(
            connection.alerts,
            banner = { alert -> alertBanner(alert, paneId, connection.snapshot.value?.pane(paneId)?.workspaceId) },
            // A banner that waited may be about the pane opened meanwhile (Open on the blocked one).
            stillWanted = { it.paneId != paneId },
        ) { banner ->
            val result = snackbar.showSnackbar(AlertVisuals(banner))
            if (result == SnackbarResult.ActionPerformed) {
                // Same space: switch in place. Another space: go through it, so back leads there.
                if (banner.elsewhere) onOpenInSpace(banner.workspaceId, banner.paneId)
                else paneId = banner.paneId
            }
        }
    }

    fun runAction(label: String, block: suspend dev.herdroid.connection.HerdrConnection.() -> Result<Unit>) {
        scope.launch {
            connection.block().onFailure {
                snackbar.showSnackbar("$label failed: ${it.message}")
            }
        }
    }

    // One notice that input was dropped at a time: another comes only once it has gone.
    // Up or on its way, from the moment it is asked for: input dropped and a tap on the answers in the same frame
    // say it once.
    val dropNoticeUp = remember { booleanArrayOf(false) }
    fun showDropNotice() {
        if (dropNoticeUp[0]) return
        dropNoticeUp[0] = true
        scope.launch {
            try { snackbar.showReplyFailed(PromptChangedException().message.orEmpty()) } finally { dropNoticeUp[0] = false }
        }
    }

    fun copyRecentOutput(target: String) {
        scope.launch {
            val result = connection.readPaneText(target, RecentLines) { onPrimaryScreen(target) }
            if (target != paneId) return@launch
            result.onSuccess { read ->
                clipboard.setText(AnnotatedString(read.text))
                val screenOnly = screenOnlyNote(read, fullScreen())
                if (screenOnly != null) snackbar.showSnackbar("Copied the screen. $screenOnly")
                else if (Build.VERSION.SDK_INT < 33) snackbar.showSnackbar("Copied ${read.text.lines().size} lines")
            }.onFailure {
                val action = snackbar.showSnackbar(
                    message = "Could not copy recent output: ${it.message}",
                    actionLabel = "Retry",
                    withDismissAction = true,
                    duration = SnackbarDuration.Long,
                )
                if (action == SnackbarResult.ActionPerformed && target == paneId) copyRecentOutput(target)
            }
        }
    }

    // A pane that disappears from the session (closed elsewhere) sends us back. Only once we
    // have seen it: a pane we just created by splitting isn't in the snapshot yet.
    var paneSeen by remember(paneId) { mutableStateOf(false) }
    var closingLocally by remember(paneId) { mutableStateOf(false) }
    LaunchedEffect(snapshot, paneId, status, snapshotHealth.stale, composer) {
        val snap = snapshot ?: return@LaunchedEffect
        if (snap.pane(paneId) != null) {
            paneSeen = true
        } else if (paneSeen && status == ConnectionStatus.Connected && !snapshotHealth.stale && !popped && !closingLocally &&
            // The composer says so itself, and still has what was written.
            !composer
        ) {
            // The root pops this screen and says why, so the message outlives it.
            popped = true
            onPaneClosed()
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            TerminalTopBar(
                pane = pane,
                snapshot = snapshot,
                agentName = agent?.displayName,
                agentStatus = agent?.agentStatus,
                agentLabel = agent?.statusLabel(),
                metrics = { PaneMetrics(connection, agent?.agent ?: pane?.agent) },
                onBack = ::popOnce,
                menu = menu,
                onMenu = { menu = it },
                readOnly = controller.readOnly,
                onToggleReadOnly = { controller.toggleWatching() },
                fitScreen = fitScreenMenu(controller.readOnly && controller.oversizeFrame, fitScreen),
                onFitScreen = { fitScreen = !fitScreen },
                onFont = { delta ->
                    val next = (fontSize + delta).coerceIn(TerminalView.MIN_FONT_SP, TerminalView.MAX_FONT_SP)
                    app.preferences.setFontSize(next)
                    terminalView?.setFontSize(next)
                },
                onCopy = {
                    clipboard.setText(AnnotatedString(controller.model.screenText()))
                    if (Build.VERSION.SDK_INT < 33) scope.launch { snackbar.showSnackbar("Screen copied") }
                },
                onRead = { readingTerminal = true },
                onZoom = if (isCore) null else ({ runAction("Zoom") { zoomPane(paneId) } }),
                onSplit = if (layoutLocked) null else { dir ->
                    scope.launch {
                        connection.splitPane(paneId, dir)
                            .onSuccess { created -> created?.let { paneId = it } }
                            .onFailure { snackbar.showSnackbar(failedActionNotice("Split", it)) }
                    }
                },
                onRename = { renaming = true },
                onClosePane = if (closingLocally) null else ({ closing = true }),
                onReconnect = { controller.open() },
                onSwipeAgent = { step ->
                    val panes = snapshot?.let { snap -> pane?.let { snap.panesInLayoutOrder(it.workspaceId) } }.orEmpty()
                    val index = panes.indexOfFirst { it.paneId == paneId }
                    panes.getOrNull(if (index < 0) 0 else (index + step).mod(panes.size))?.let { paneId = it.paneId }
                },
            )
            ConnectionBanner(status, onRetry = { connection.retryNow() }, onEditHost = onEditHost)
            if (status == ConnectionStatus.Connected) {
                SnapshotBanner(snapshotHealth, onRetry = { connection.requestRefresh() })
            }
            snapshot?.let { snap ->
                pane?.let { PaneSwitcher(snap, it) { id -> paneId = id } }
            }
            val prompt = steadyPrompt(if (detectOptions) controller.promptOptions else PromptOptions(), controller)
            val options = prompt.options
            val claudeReview = claudeAgent && isSubmitMenu(options)
            // Only what was read from the screen: a number alone wouldn't say what it answers.
            val answering = controller.state == PaneState.Live && !controller.readOnly && options.isNotEmpty() && (claudeReview || blocked)
            var answersHeight by remember { mutableStateOf(0) }
            // Of the screen, not of a pane: it is where the fingers are.
            val uncovered = remember { UncoveredAnswers() }
            // This view's own row height, whatever size the pane has.
            var rowHeight by remember { mutableStateOf(0) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                key(controller) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        TerminalView(ctx, controller.model, controller.modifiers).apply {
                            setPadding(8, 4, 8, 4)
                            setFontSize(fontSize, notify = false)
                            this.inputMode = inputMode
                        }
                    },
                    update = { view ->
                        terminalView = view
                        view.panWide = controller.readOnly
                        view.fitScreen = fitScreen
                        view.coveredBottom = if (answering && !scrolledBack) answersHeight else 0
                        view.promptOnScreen = detectOptions
                        view.inputMode = inputMode
                        view.inputEnabled = retainInputFocus
                        view.retainInputFocus = retainInputFocus
                        controller.onHistory = view::showHistory
                        controller.onHistoryFailed = {
                            scope.launch { snackbar.showSnackbar("Couldn't read the history") }
                        }
                        view.listener = object : TerminalViewListener {
                            override fun onHistory(shown: Boolean) {
                                // As when a selection ends: the answers come back over what was being touched.
                                if (!shown) answerLock.guard.quiet()
                                scrolledBack = shown
                            }
                            override fun isHistoryLoading(): Boolean = controller.historyLoading
                            override fun onInput(data: String) {
                                answerLock.inputSent(controller.promptOptions)
                                controller.input(data)
                            }
                            override fun onGridSizeChanged(cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {
                                rowHeight = cellHeightPx
                                controller.onGridSize(cols, rows, cellWidthPx, cellHeightPx)
                            }
                            override fun pressCounts(yInWindow: Int, ago: Long) = uncovered.press(yInWindow, ago)
                            override fun onScroll(up: Boolean, lines: Int, column: Int, row: Int) =
                                controller.scroll(up, lines, column, row)
                            // A link read when the tap came, so the sheet shows the one that left the keyboard as it was.
                            private var tappedLink: PressedText? = null
                            private var tappedImage: KittyImage? = null
                            override fun tapOpensOwn(column: Int, row: Int): Boolean {
                                tappedLink = view.pressed(column, row).takeIf { it.link != null }
                                tappedImage = if (tappedLink == null) view.imageAt(column, row) else null
                                return tappedLink != null || tappedImage != null
                            }
                            override fun onTap(column: Int, row: Int) {
                                val link = tappedLink ?: view.pressed(column, row).takeIf { it.link != null }
                                val image = tappedImage
                                tappedLink = null
                                tappedImage = null
                                if (link != null) longPress = link else if (image != null) viewedImage = image else {
                                    answerLock.inputSent(controller.promptOptions) // a click can move the focus
                                    controller.tap(column, row)
                                }
                            }
                            override fun onReadScreen() { readingTerminal = true }
                            override fun onSelection(place: SelectionPlace?) {
                                // Answers back in view wait as for a new question, whatever came meanwhile.
                                if (place == null) answerLock.guard.quiet()
                                selection = place
                            }
                            override fun onInputDropped() = showDropNotice()
                            // The notice again if it went while input is still being dropped.
                            override fun onInputStillDropped() = showDropNotice()
                            override fun onScrollHeld() {
                                scope.launch {
                                    snackbar.currentSnackbarData?.dismiss()
                                    snackbar.showSnackbar("Selection holds the screen. Tap outside to scroll.")
                                }
                            }
                            override fun onFontSizeChanged(sp: Float) = app.preferences.setFontSize(sp)
                        }
                        // Re-report the grid so a freshly created controller (pane switch) opens its stream.
                        val (cols, rows) = view.currentGrid()
                        if (cols > 0 && controller.state is PaneState.WaitingForLayout) {
                            controller.onGridSize(cols, rows, 0, 0)
                        }
                    },
                    onRelease = { view ->
                        selection = null
                        scrolledBack = false
                        controller.onHistory = null
                        controller.onHistoryFailed = null
                        view.retainInputFocus = false
                        view.listener = null
                        if (terminalView === view) terminalView = null
                    },
                )
                }
                PaneOverlay(recoveryUi(status, controller.state), onTakeOver = { controller.open(takeover = true) },
                    onWatch = { controller.open(observeOnly = true) },
                    onRetry = { controller.open() },
                    onBack = onBack)
                // Over the terminal, never beside it: their height follows what the pane shows, so if
                // it resized the pane, an agent that folds its list to fit would loop forever.
                // Not over a held screen, which a question may have left: its space stays, so nothing moves.
                if (answering && selection == null && !scrolledBack) {
                    QuickAnswersBar(
                        rowHeight, onHeight = { answersHeight = it }, asks = prompt.asks, uncovered = uncovered,
                    ) { oneRow ->
                        QuickAnswers(options, prompt.advance, prompt.asks, prompt.appearance, claude = claudeAgent, lock = answerLock,
                            turn = agent?.stateChangeSeq?.takeIf { blocked },
                            current = { if (detectOptions) controller.promptOptions else PromptOptions() },
                            oneRow = oneRow,
                            // Once for quick taps.
                            onChanged = { showDropNotice() },
                            onAnswer = { controller.asAnswer { terminalView?.sendRaw(it) == true } })
                    }
                }
                if (scrolledBack) {
                    FilledTonalButton(
                        onClick = { terminalView?.endHistory() },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                    ) { Text("Back to live") }
                    BackHandler { terminalView?.endHistory() }
                } else if (controller.historyLoading) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                        shape = MaterialTheme.shapes.medium, tonalElevation = 6.dp,
                    ) { Text("Reading the history…", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall) }
                }
                selection?.let { place ->
                    SelectionBar(
                        place,
                        onCopy = {
                            val copy = terminalView?.selectionCopy()
                            terminalView?.clearSelection()
                            if (copy != null) {
                                // The rows one line each at once; their breaks put right when the read comes, if
                                // nothing was copied since.
                                val plain = copy.text()
                                val mark = selectionClipboard.put(plain)
                                if (copy.couldJoin) scope.launch {
                                    val text = copyText(copy) { lines -> connection.readPaneText(paneId, lines) { onPrimaryScreen(paneId) }.map { it.text } }
                                    if (text != plain) selectionClipboard.replace(mark, text)
                                }
                            }
                        },
                        onMore = {
                            val pressed = terminalView?.pressedText()
                            terminalView?.clearSelection()
                            pressed?.let { longPress = PressedText(it.line, it.link, it.screen, it.copy) }
                        },
                    )
                    BackHandler { terminalView?.clearSelection() }
                }
                // A closed pane's screen is gone; one that reconnects keeps the held copy.
                LaunchedEffect(controller.state is PaneState.Closed) {
                    if (controller.state is PaneState.Closed) { terminalView?.clearSelection(); terminalView?.endHistory() }
                }
                // Over the top rows of the terminal: the switcher, quick answers, extra keys and the
                // prompt at the bottom of the pane stay visible and usable.
                SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).padding(top = 4.dp)) { data ->
                    TerminalSnackbar(data)
                }
            }
            if (controller.state == PaneState.Live && controller.readOnly) {
                WatchingBar(controller.controlMoved, onTakeControl = { controller.takeControl() })
            }
            val takesKeys = controller.state == PaneState.Live && !controller.readOnly
            ExtraKeysBar(
                modifiers = controller.modifiers,
                haptics = haptics,
                onSpecial = { key -> terminalView?.sendSpecial(key) == true },
                onText = { text -> terminalView?.sendText(text) },
                keys = terminalKeys.shown,
                onOwn = { input -> terminalView?.sendRaw(input) == true },
                onEditKeys = onEditKeys,
                onModifier = { terminalView?.prepareModifierInput() },
                onPaste = {
                    clipboard.getText()?.text?.takeIf { it.isNotEmpty() }?.let { text ->
                        // Bracketed paste keeps shells and agents from executing line by line.
                        terminalView?.sendPaste(text)
                    }
                },
                onToggleKeyboard = {
                    val view = terminalView ?: return@ExtraKeysBar
                    val imeVisible = androidx.core.view.ViewCompat.getRootWindowInsets(view)
                        ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
                    if (imeVisible) view.hideKeyboard() else view.showKeyboard()
                },
                onComposer = { terminalView?.clearSelection(); terminalView?.endHistory(); composer = true },
                composerHighlighted = agent?.agentStatus == AgentStatus.BLOCKED,
                inputMode = inputMode,
                onInputModeChange = { mode ->
                    // This pane only, and only until the app's process ends: Settings keeps the default.
                    app.preferences.setPaneInputMode(hostId, paneId, mode)
                    // Say what changed: only the keyboard's layout, never how keys reach the pane.
                    scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        snackbar.showSnackbar(InputModeCopy.switched(mode), duration = SnackbarDuration.Short)
                    }
                },
                inputEnabled = takesKeys,
                // A pane that takes no keys can't open the keyboard, only hide one left open from before.
                keyboardEnabled = takesKeys || WindowInsets.isImeVisible,
                opening = !controller.readOnly &&
                    (controller.state == PaneState.WaitingForLayout || controller.state == PaneState.Opening),
            )
        }
    }

    ConnectionPrompts(connection, prompt)
    DiscardClosedPaneDrafts(connection, ComposerDrafts.shared)

    if (history) {
        TerminalHistoryDialog(
            fullScreen = fullScreen,
            load = { connection.readPaneText(paneId, HistoryLines) { onPrimaryScreen(paneId) } },
            onDismiss = { history = false },
        )
    }
    viewedImage?.let { TerminalImageDialog(it, onDismiss = { viewedImage = null }) }
    if (readingTerminal) {
        TerminalTextDialog(
            model = controller.model,
            loadHistory = { connection.readPaneText(paneId, RecentLines) { onPrimaryScreen(paneId) } },
            onDismiss = { readingTerminal = false },
        )
    }

    // The open composer's snackbars: the sheet covers the screen's.
    var composerSnackbar by remember { mutableStateOf<SnackbarHostState?>(null) }
    if (composer) key(paneId) {
        // Once the pane closed, still what it was.
        val opened = remember { arrayOf(agent) }
        if (pane != null) opened[0] = agent
        val composedAgent = opened[0]
        val isAgent = composedAgent != null
        val context by connection.remoteContext.collectAsState()
        val draftKey = connection.draftKey(context, paneId)
        val terminalId = rememberOpenPanes(connection, context)?.get(paneId)
        val replies = remember { SnackbarHostState() }
        DisposableEffect(replies) {
            composerSnackbar = replies
            onDispose { if (composerSnackbar === replies) composerSnackbar = null }
        }
        val recipient = composedAgent?.displayName ?: pane?.displayTitle ?: paneId
        val offered = if (detectOptions) controller.promptOptions else PromptOptions()
        val latestOffered by rememberUpdatedState { if (detectOptions) controller.promptOptions else PromptOptions() }
        ComposerSheet(
            title = if (isAgent) "Message $recipient" else "Send to $recipient",
            agentStatus = composedAgent?.agentStatus,
            isAgent = isAgent,
            onDismiss = { composer = false },
            onFailedAfterClose = { reason, closed ->
                scope.launch { (composerSnackbar ?: snackbar).showMessageFailed(recipient, reason, closed) }
            },
            answers = composerAnswers(offered, claudeAgent),
            asking = AskedQuestion(offered, agent?.stateChangeSeq?.takeIf { blocked }, answerLock.answered),
            terminalExcerpt = offered.excerpt,
            watchOnly = controller.readOnly,
            canTakeControl = controller.state == PaneState.Live,
            onTakeControl = { controller.takeControl() },
            snackbar = replies,
            drafts = ComposerDrafts.shared,
            draftKey = draftKey,
            terminalId = terminalId,
            onQuickReply = { reply ->
                val result = controller.sendReply(reply, claudeAgent, answerLock, offered, latestOffered())
                scope.launch {
                    result.onSuccess { replies.showReplySent("Sent ${reply.label}") }
                        .onFailure { replies.showReplyFailed(it.message.orEmpty()) }
                }
            },
            onSend = { text, images, uploads ->
                answerLock.inputSent(controller.promptOptions)
                runCatching {
                    when {
                        isAgent -> {
                            val paths = ImageAttachments.upload(connection, images, uploads)
                            connection.checkStillOpen(draftKey, terminalId)
                            // Not the pane shown by now: a split may have finished during the upload.
                            connection.promptAgent(draftKey.paneId, ImageAttachments.withPaths(text, paths)).getOrThrow()
                        }
                        else -> {
                            check(controller.state == PaneState.Live && !controller.readOnly) { "Terminal is not accepting input" }
                            val paths = ImageAttachments.upload(connection, images, uploads).joinToString(" ") { RemoteCommand.shellQuote(it) }
                            val input = if (images.isEmpty()) text.replace("\n", "\r") + "\r"
                            else listOf(text.trim(), paths).filter { it.isNotEmpty() }.joinToString(" ").replace("\n", "\r") + "\r"
                            connection.checkStillOpen(draftKey, terminalId)
                            check(controller.tryInput(input)) { "Terminal is not accepting input" }
                        }
                    }
                }.also { result ->
                    if (result.exceptionOrNull() is CancellationException) throw result.exceptionOrNull()!!
                }
            },
        )
    }

    longPress?.let { (line, link, screen, selection) ->
        val sheetState = rememberModalBottomSheetState()
        val opening = rememberFinishOpening(sheetState) { longPress = null }
        ModalBottomSheet(onDismissRequest = opening.close, sheetState = sheetState) {
            opening.Marker()
            Column(Modifier.padding(bottom = 24.dp)) {
                if (line.isNotBlank()) {
                    Text(
                        line,
                        fontFamily = Mono,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                if (link != null) {
                    val safeWebLink = link.takeIf {
                        runCatching { Uri.parse(it).scheme?.lowercase(java.util.Locale.ROOT) }
                            .getOrNull() in setOf("http", "https")
                    }
                    Text(
                        link,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                    if (safeWebLink != null) {
                        SheetItem(Icons.Outlined.OpenInBrowser, "Open link") {
                            opening.close()
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeWebLink))) }
                                .onFailure { scope.launch { snackbar.showSnackbar("No app available to open this link") } }
                        }
                    }
                    SheetItem(Icons.Outlined.ContentCopy, "Copy link") {
                        opening.close()
                        clipboard.setText(AnnotatedString(link))
                    }
                }
                if (selection != null) {
                    // As drawn at once; once the pane's unwrapped text is read, with the terminal's own wraps exact.
                    var oneLine by remember(selection) { mutableStateOf(selection.oneLine()) }
                    // Exact only where every row ran on, by the terminal's marks or the read: otherwise a guess.
                    var exact by remember(selection) { mutableStateOf(selection.exact()) }
                    LaunchedEffect(selection) {
                        if (!selection.couldJoin) return@LaunchedEffect
                        val read = withTimeoutOrNull(CopyReadMillis) {
                            connection.readPaneText(paneId, CopyReadLines) { onPrimaryScreen(paneId) }.getOrNull()
                        }
                        if (read != null) {
                            oneLine = selection.oneLine(read.text)
                            exact = selection.exact(read.text)
                        }
                    }
                    oneLine?.let { text ->
                        // What it copies, shown: the rule that joins the rows can be wrong for a command.
                        ListItem(
                            modifier = Modifier.clickable {
                                opening.close()
                                clipboard.setText(AnnotatedString(text))
                            },
                            leadingContent = { Icon(Icons.Outlined.ContentCopy, null) },
                            headlineContent = { Text("Copy as one line") },
                            supportingContent = {
                                // A guess is shown whole: a wrong join can be anywhere in it.
                                if (exact) Text(oneLinePreview(text), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, maxLines = 4)
                                else Text(text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()))
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
                SheetItem(Icons.Outlined.ContentCopy, "Copy line") {
                    opening.close()
                    clipboard.setText(AnnotatedString(line))
                }
                SheetItem(Icons.Outlined.ContentCopy, "Copy screen") {
                    opening.close()
                    clipboard.setText(AnnotatedString(screen ?: controller.model.screenText()))
                }
                SheetItem(Icons.Outlined.ContentCopy, "Copy recent output (400 lines)") {
                    opening.close()
                    copyRecentOutput(paneId)
                }
                SheetItem(Icons.Outlined.ContentCopy, "Select from history") {
                    opening.close()
                    history = true
                }
            }
        }
    }

    if (renaming) {
        FormDialog(
            title = "Rename pane",
            fields = listOf(FieldSpec("Label", pane?.label.orEmpty())),
            confirm = "Rename",
            onDismiss = { renaming = false },
        ) { (label) -> renaming = false; runAction("Rename") { renamePane(paneId, label) } }
    }
    if (closing) {
        ConfirmDialog(
            title = "Close this pane?",
            body = "Its process will be stopped.",
            confirm = "Close pane",
            onDismiss = { closing = false },
        ) {
            closing = false
            closingLocally = true
            scope.launch {
                connection.closePane(paneId)
                    .onSuccess { popOnce() }
                    .onFailure {
                        closingLocally = false
                        snackbar.showSnackbar("Close pane failed: ${it.message}")
                    }
            }
        }
    }
}

/**
 * [copy]'s text. Where a row of it may have run on to the next, the pane's unwrapped text, from [read], says whether it
 * did; one that fails, or takes longer than [CopyReadMillis], leaves the rows one line each.
 */
internal suspend fun copyText(copy: SelectionCopy, read: suspend (lines: Int) -> Result<String>): String {
    if (!copy.couldJoin) return copy.text()
    val text = withTimeoutOrNull(CopyReadMillis) { read(CopyReadLines).getOrNull() }
    return copy.text(text)
}

internal const val CopyReadMillis = 1_000L
/** What Copy recent output and Read recent output ask for. */
private const val RecentLines = 400
/** Enough for the screen and what scrolled it on since: Core counts the lines above the screen, classic all of them. */
private const val CopyReadLines = 200

/**
 * The line and link under the finger, read when pressed: the screen can scroll on under the sheet. From a selection,
 * also the [screen] it held.
 */
private data class PressedText(val line: String, val link: String?, val screen: String? = null, val copy: SelectionCopy? = null)

/** [text] to show whole if short, else its start and its end, which a long command's mistakes are likeliest at. */
internal fun oneLinePreview(text: String, keep: Int = 70): String =
    if (text.length <= 2 * keep + 3) text else text.take(keep) + " … " + text.takeLast(keep)

/** The line at [row] and the link at the cell, from the same frame. */
private fun TerminalView.pressed(column: Int, row: Int) = pressedAt(column, row).let { (line, link) -> PressedText(line, link) }

@Composable
internal fun TerminalTopBar(
    pane: PaneInfo?,
    snapshot: SessionSnapshot?,
    agentName: String?,
    agentStatus: AgentStatus?,
    agentLabel: String?,
    onBack: () -> Unit,
    menu: Boolean,
    onMenu: (Boolean) -> Unit,
    readOnly: Boolean,
    onToggleReadOnly: () -> Unit,
    onFont: (Float) -> Unit,
    onCopy: () -> Unit,
    onZoom: (() -> Unit)? = null,
    onSplit: ((String) -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onClosePane: (() -> Unit)? = null,
    onReconnect: () -> Unit,
    onSwipeAgent: ((Int) -> Unit)? = null,
    fitScreen: Boolean? = null,
    onFitScreen: () -> Unit = {},
    metrics: @Composable () -> Unit = {},
    onRead: () -> Unit = {},
) {
    val expanded = LocalDensity.current.fontScale > 1.3f || LocalConfiguration.current.screenWidthDp < 360
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
            // Swipe the title sideways to move between this space's agents.
            Column(
                Modifier
                    .weight(1f)
                    .padding(vertical = 4.dp)
                    .then(
                        if (onSwipeAgent == null) Modifier
                        else Modifier
                            .pointerInput(onSwipeAgent) {
                                var dragged = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { dragged = 0f },
                                    onDragEnd = {
                                        if (dragged <= -SWIPE_PX) onSwipeAgent(1) else if (dragged >= SWIPE_PX) onSwipeAgent(-1)
                                    },
                                ) { _, delta -> dragged += delta }
                            }
                            .semantics {
                                customActions = listOf(
                                    CustomAccessibilityAction("Next agent in this space") { onSwipeAgent(1); true },
                                    CustomAccessibilityAction("Previous agent in this space") { onSwipeAgent(-1); true },
                                )
                            }
                    ),
            ) {
                Text(
                    pane?.let { snapshot?.workspace(it.workspaceId) }?.let { it.label.ifBlank { "Space ${it.number}" } }
                        ?: agentName ?: pane?.displayTitle ?: "Terminal",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = if (expanded) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (agentStatus != null && agentLabel != null) StatusPill(agentStatus, agentLabel)
            }
            // One line at most, beside the title at any font scale: never a row of its own.
            metrics()
            if (readOnly) {
                Icon(Icons.Outlined.Visibility, "Watching", Modifier.padding(horizontal = 6.dp), tint = MaterialTheme.colorScheme.tertiary)
            }
            Box {
                IconButton(onClick = { onMenu(true) }) { Icon(Icons.Outlined.MoreVert, "Pane actions") }
                DropdownMenu(expanded = menu, onDismissRequest = { onMenu(false) }) {
                    Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = { onFont(-1f) }) { Icon(Icons.Outlined.TextDecrease, "Smaller text") }
                        IconButton(onClick = { onFont(1f) }) { Icon(Icons.Outlined.TextIncrease, "Larger text") }
                    }
                    HorizontalDivider()
                    MenuItem(Icons.Outlined.Terminal, "Read terminal text") { onMenu(false); onRead() }
                    MenuItem(Icons.Outlined.ContentCopy, "Copy screen") { onMenu(false); onCopy() }
                    MenuItem(if (readOnly) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        if (readOnly) "Take control" else "Watch only") { onMenu(false); onToggleReadOnly() }
                    if (fitScreen != null) {
                        MenuItem(Icons.Outlined.FitScreen, if (fitScreen) "Actual size" else "Fit to screen") {
                            onMenu(false); onFitScreen()
                        }
                    }
                    onZoom?.let { MenuItem(Icons.Outlined.CropFree, "Toggle zoom") { onMenu(false); it() } }
                    onSplit?.let {
                        MenuItem(Icons.Outlined.ViewColumn, "Split right") { onMenu(false); it("right") }
                        MenuItem(Icons.Outlined.ViewAgenda, "Split down") { onMenu(false); it("down") }
                    }
                    onRename?.let { MenuItem(Icons.Outlined.Edit, "Rename pane") { onMenu(false); it() } }
                    MenuItem(Icons.Outlined.Refresh, "Reconnect pane") { onMenu(false); onReconnect() }
                    onClosePane?.let { MenuItem(Icons.Outlined.Close, "Close pane") { onMenu(false); it() } }
                }
            }
        }
    }
}

@Composable
private fun MenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, leadingIcon = { Icon(icon, null) }, onClick = onClick)
}

/** Shorten only a whole space prefix, keeping the original label when no suffix remains. */
internal fun paneSwitcherLabel(label: String, space: String): String {
    val prefix = space.trim()
    if (prefix.isEmpty() || !label.startsWith(prefix, ignoreCase = true)) return label
    val rest = label.drop(prefix.length)
    val suffix = rest.dropWhile { it.isWhitespace() || it in "-_/:·›–—." }
    return if (suffix.isNotEmpty() && suffix.length < rest.length) suffix else label
}

/**
 * Every pane of the current space, agents and ordinary terminals alike, in layout order: herdr's
 * state mark for agents, a terminal glyph for shells. The current pane is highlighted. With more
 * than one tab, each tab's panes follow its label, as on the space screen.
 */
@Composable
internal fun PaneSwitcher(snapshot: SessionSnapshot, current: PaneInfo, onSelect: (String) -> Unit) {
    // Only this space's panes: changing space means going back up to the spaces list.
    val groups = snapshot.tabGroupsIn(current.workspaceId).filter { it.panes.isNotEmpty() }
    if (groups.isEmpty()) return
    val labelled = groups.size > 1
    // The item to scroll to for each pane, counting the tab labels before it. A tab's first pane
    // scrolls to its label, so the current pane's tab stays readable.
    val scrollTarget = remember(groups, labelled) {
        buildMap {
            var index = 0
            groups.forEach { group ->
                val label = if (labelled) index++ else null
                group.panes.forEachIndexed { i, pane -> put(pane.paneId, if (i == 0 && label != null) label else index); index++ }
            }
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(current.paneId) {
        scrollTarget[current.paneId]?.let { listState.animateScrollToItem(it) }
    }
    LazyRow(
        state = listState,
        modifier = Modifier.selectableGroup().fadingEdges(listState),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        groups.forEachIndexed { groupIndex, group ->
            if (labelled) {
                item(key = "tab-" + group.tab.tabId) { SwitcherTabLabel(paneSwitcherLabel(group.tab.displayLabel, snapshot.workspace(current.workspaceId)?.label.orEmpty()), divider = groupIndex > 0) }
            }
            val numbers = snapshot.paneNumbers(group.tab.tabId)
            items(group.panes, key = { it.paneId }) { pane ->
                SwitcherChip(snapshot, pane, numbers[pane.paneId], selected = pane.paneId == current.paneId, onSelect = onSelect)
            }
        }
    }
}

@Composable
private fun SwitcherTabLabel(label: String, divider: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (divider) VerticalDivider(Modifier.height(24.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 96.dp),
        )
    }
}

@Composable
private fun SwitcherChip(snapshot: SessionSnapshot, pane: PaneInfo, number: Int?, selected: Boolean, onSelect: (String) -> Unit) {
    val agent = snapshot.agentFor(pane.paneId)
    val shape = RoundedCornerShape(12.dp)
    val interactions = remember { MutableInteractionSource() }
    Row(
        Modifier
            .widthIn(min = 48.dp)
            .selectable(selected, interactionSource = interactions, indication = null, role = Role.Tab) {
                if (!selected) onSelect(pane.paneId)
            }
            .padding(vertical = 4.dp)
            .heightIn(min = 40.dp)
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.surfaceContainerHighest
                else MaterialTheme.colorScheme.surfaceContainer
            )
            .then(if (selected) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, shape) else Modifier)
            .indication(interactions, ripple())
            .padding(start = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (agent != null) {
            StatusDot(agent.agentStatus, size = 9.dp)
        } else {
            Box(Modifier.size(18.dp + 4.dp), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Outlined.Terminal, null,
                    Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // In a split tab, the pane's number from the space screen's map and rows: "2 api" and "3 api"
        // are different shells. Quieter than the label, so a prompt's numbered answers stay the digits
        // that stand out on this screen.
        if (number != null) {
            Text(
                number.toString(),
                style = MaterialTheme.typography.labelMedium,
                fontFamily = Mono,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.clearAndSetSemantics { contentDescription = paneNumberDescription(number) },
            )
        }
        Text(
            paneSwitcherLabel(agent?.displayName ?: pane.displayTitle, snapshot.workspace(pane.workspaceId)?.label.orEmpty()),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontFamily = if (agent == null) Mono else null,
            color = if (selected || agent != null) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp),
        )
    }
}

/**
 * Non-modal note while watching a pane, above the extra keys: who has control and what taking it
 * does. Shown both when another client took control and when the user chose to watch.
 */
@Composable
internal fun WatchingBar(controlMoved: Boolean, onTakeControl: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp),
    ) {
        Row(
            Modifier
                // Announced when control changes hands.
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Visibility, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(
                    if (controlMoved) "Another screen took control" else "Watching only",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    TAKE_CONTROL_RESIZES,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onTakeControl) { Text("Take control") }
        }
    }
}

// herdr sizes a pane to its controlling client: control opens with this view's --cols/--rows and
// its resizes apply, while watchers see the pane at the controller's size.
private const val TAKE_CONTROL_RESIZES = "Taking control resizes the pane to fit this phone."

/** The pane menu's Fit to screen state: null (hidden) unless the remote screen is wider than the view. */
internal fun fitScreenMenu(oversizeFrame: Boolean, fitScreen: Boolean): Boolean? = fitScreen.takeIf { oversizeFrame }

/**
 * The area [paneId] covers in [layout], in cells. herdr's layout snapshot keeps the tiled rects
 * while a tab is zoomed, but draws its focused pane over the whole tab [PaneLayoutSnapshot.area]
 * (ui/panes.rs, compute_pane_infos_for_tab), so that pane gets the area; with no area, the
 * bounding box of all the panes. Rects include herdr's pane borders and scrollbar gutter, so they
 * can be a cell or two larger than the terminal: a watcher asks for slightly more, never less.
 */
internal fun paneRectIn(layout: PaneLayoutSnapshot?, paneId: String): PaneLayoutRect? {
    layout ?: return null
    val own = layout.panes.firstOrNull { it.paneId == paneId }?.rect ?: return null
    if (!layout.zoomed || layout.focusedPaneId != paneId) return own
    if (layout.area.width > 0 && layout.area.height > 0) return layout.area
    val rects = layout.panes.map { it.rect }
    val left = rects.minOf { it.x }
    val top = rects.minOf { it.y }
    return PaneLayoutRect(left, top, rects.maxOf { it.x + it.width } - left, rects.maxOf { it.y + it.height } - top)
}

/**
 * A composer chip for [this] option: its number and label, sending [input] (the number), quiet when
 * it grants a standing permission.
 */
internal fun PromptOption.asQuickReply(input: String = number.toString()) =
    QuickReply("$number $shownLabel", input, quiet = grantsStanding)

/**
 * The composer's chips for [prompt]: the same answers, in the same order, as the terminal's
 * [QuickAnswers] shows for it, each sending what [PromptOptions.digitInput] does, then its
 * Next/Submit row sending [PromptOptions.advanceInput].
 */
internal fun composerAnswers(prompt: PromptOptions, claude: Boolean): List<QuickReply> =
    prompt.options.map { it.asQuickReply(prompt.digitInput(it.number, claude)).copy(ticks = it.number.takeIf { n -> prompt.ticks(n, claude) }) } +
        listOfNotNull(prompt.advance?.let { row -> prompt.advanceInput?.let { QuickReply(row.label, it) } })

/**
 * Sends the composer's [reply] to the pane, unless it is an answer to [shown] and that isn't on screen as it was
 * ([current]), it is a key that would answer a prompt that came up since,
 * [lock] holds the answers (a second tap would answer the next prompt), or the pane takes no input
 * now: then nothing was sent, and the failure says so.
 */
internal fun TerminalController.sendReply(
    reply: QuickReply, claude: Boolean, lock: AnswerLock, shown: PromptOptions = promptOptions, current: PromptOptions = promptOptions,
): Result<Unit> {
    val key = reply in AgentKeyReplies || reply in ShellQuickReplies
    val answer = composerAnswers(shown, claude).indexOf(reply)
    val option = shown.options.getOrNull(answer)
    val stands = answer >= 0 && if (option != null) lock.stillOffers(shown, option.number, current) else shown.stillAdvances(current)
    // Enter answers too: with a prompt shown, only that one, and without one, none.
    val answersAnother = key && reply.input !in CancelInputs &&
        if (shown.options.isEmpty()) current.options.isNotEmpty() else !shown.isStill(current)
    if (answersAnother || (!key && !stands)) return Result.failure(PromptChangedException())
    if (!key && lock.holds(reply.ticks != null)) return Result.failure(IllegalStateException("Not sent: the last input is still going through."))
    val sent = state == PaneState.Live && !readOnly && when {
        key -> tryInput(reply.input)
        // An answer, unlike a key: Core would take a typed digit for a draft (see [TerminalStream.tryAnswer]).
        option != null -> lock.digit(current, option.number, claude, shown, ::tryAnswer)
        else -> lock.advance(current, shown, ::tryAnswer)
    }
    if (!sent) return Result.failure(IllegalStateException("Not sent: this pane isn't taking input."))
    // Also for the answers of agents and prompts that [AnswerLock.digit] doesn't hold.
    lock.inputSent(current, ticked = reply.ticks != null)
    return Result.success(Unit)
}

/** An [AlertBanner] as a snackbar: its message, an Open action and a dismiss button, with the agent's state. */
internal class AlertVisuals(val banner: AlertBanner) : SnackbarVisuals {
    override val message: String get() = banner.message
    override val actionLabel: String get() = "Open"
    override val withDismissAction: Boolean get() = true
    override val duration: SnackbarDuration get() = if (banner.brief) SnackbarDuration.Short else SnackbarDuration.Long
    val status: AgentStatus get() = if (banner.blocked) AgentStatus.BLOCKED else AgentStatus.DONE
}

/**
 * The terminal's snackbars in its own dark chrome rather than Material's light inverse surface: a
 * raised container with an outline, the action in the cool accent and, for an agent alert, the
 * agent's state mark beside the words that name it.
 */
@Composable
internal fun TerminalSnackbar(data: SnackbarData) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val visuals = data.visuals
    Snackbar(
        modifier = Modifier.padding(horizontal = 12.dp).border(1.dp, colors.outlineVariant, shape),
        shape = shape,
        containerColor = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        action = visuals.actionLabel?.let { label ->
            {
                TextButton(
                    onClick = { data.performAction() },
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.secondary),
                ) { Text(label) }
            }
        },
        dismissAction = if (visuals.withDismissAction) {
            {
                IconButton(onClick = { data.dismiss() }) {
                    Icon(Icons.Outlined.Close, "Dismiss", tint = colors.onSurfaceVariant)
                }
            }
        } else null,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // The message says the state ("needs you", "finished"): the mark is only its color and shape.
            if (visuals is AlertVisuals) StatusDot(visuals.status, size = 8.dp, description = null)
            Text(visuals.message)
        }
    }
}

/** What an alert about another agent shows over the terminal. */
internal data class AlertBanner(
    val message: String,
    val workspaceId: String,
    val paneId: String,
    val elsewhere: Boolean,
    val blocked: Boolean,
) {
    /** An agent finishing in another space only needs a glance: a short banner. */
    val brief: Boolean get() = elsewhere && !blocked
}

/**
 * The banner for [alert] while [currentPaneId] (in [currentWorkspaceId]) is open, or null for this
 * pane's own alerts. Agents from any space show: the system notification is skipped while the app
 * is in the foreground, so the banner is the only notice.
 */
internal fun alertBanner(alert: AgentAlert, currentPaneId: String, currentWorkspaceId: String?): AlertBanner? {
    val agent = alert.agent
    if (agent.paneId == currentPaneId) return null
    val blocked = agent.agentStatus == AgentStatus.BLOCKED
    val elsewhere = agent.workspaceId != currentWorkspaceId
    val where = alert.workspaceLabel?.takeIf { elsewhere }?.let { " in $it" }.orEmpty()
    val verb = if (blocked) "needs you" else "finished"
    return AlertBanner("${agent.displayName}$where $verb", agent.workspaceId, agent.paneId, elsewhere, blocked)
}

/**
 * Shows each alert worth a [banner] with [show]; a newer one cancels the one on screen. Ignored
 * alerts leave the current banner alone. An agent finishing never hides one that needs input: it
 * waits until that banner is gone, then shows if still [stillWanted] (only the latest one waits).
 */
internal suspend fun presentAlerts(
    alerts: Flow<AgentAlert>,
    banner: (AgentAlert) -> AlertBanner?,
    stillWanted: (AlertBanner) -> Boolean = { true },
    show: suspend (AlertBanner) -> Unit,
): Unit = coroutineScope {
    var current: Job? = null
    var currentBlocked = false
    var waiting: AlertBanner? = null
    alerts.mapNotNull(banner).collect { next ->
        if (current?.isActive == true && currentBlocked && !next.blocked) {
            waiting = next
            return@collect
        }
        current?.cancelAndJoin()
        // A finished banner shown now makes an older waiting one stale.
        if (!next.blocked) waiting = null
        // Set now, not when the job runs: an alert in the same burst must see this one as shown.
        currentBlocked = next.blocked
        current = launch {
            var shown: AlertBanner? = next
            while (shown != null) {
                currentBlocked = shown.blocked
                show(shown)
                shown = waiting.also { waiting = null }?.takeIf(stillWanted)
            }
        }
    }
}

/**
 * [read], or for [PromptGapMillis] the prompt before it when it has none: a frame can catch the screen
 * half redrawn, and the answers would blink. Another [source] has nothing before.
 */
@Composable
internal fun steadyPrompt(read: PromptOptions, source: Any): PromptOptions {
    var last by remember(source) { mutableStateOf(PromptOptions()) }
    LaunchedEffect(source, read) {
        if (read.options.isEmpty() && last.options.isNotEmpty()) delay(PromptGapMillis)
        last = read
    }
    return if (read.options.isEmpty()) last else read
}

internal const val PromptGapMillis = 250L

/**
 * Holds the quick answers over the bottom of the terminal, opaque; [onHeight] gets how much they cover.
 * They take at most [QuickAnswersMaxShare] of its height, so some of the prompt stays in view; taller
 * answers scroll inside, with a fade over the edge that has more. A terminal shorter than
 * [ShortTerminalRows] rows of [rowHeight] pixels (a phone on its side) would lose the command that way:
 * there they are a single row, which [content] scrolls sideways with the state it gets. The form only
 * depends on this view's size, not on what the pane shows. A prompt that [asks] something else starts at its
 * first answer. [uncovered] learns where they are, when they go, and of the presses on them.
 */
@Composable
internal fun QuickAnswersBar(
    rowHeight: Int,
    onHeight: (Int) -> Unit,
    asks: PromptAsks? = null,
    uncovered: UncoveredAnswers? = null,
    content: @Composable (oneRow: ScrollState?) -> Unit,
) {
    DisposableEffect(uncovered) { onDispose { uncovered?.gone() } }
    val topInWindow = remember { intArrayOf(0) }
    val (scroll, sideways) = remember { PerPrompt { ScrollState(0) to ScrollState(0) } }.at(asks)
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val area = constraints.maxHeight
        val short = area < ShortTerminalRows * rowHeight
        val max = if (short) area else (area * QuickAnswersMaxShare).toInt()
        // A Surface also keeps taps between the answers from reaching the terminal under it.
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().heightIn(max = with(LocalDensity.current) { max.toDp() })
                .onSizeChanged { onHeight(it.height) }
                // Told here, not from the height above: that reaches the terminal a frame later.
                .onGloballyPositioned { at ->
                    val top = at.positionInWindow().y.roundToInt()
                    topInWindow[0] = top
                    uncovered?.cover(top, top + at.size.height)
                }
                // They don't get to the terminal, which tells of its own.
                .pointerInput(uncovered) {
                    awaitPointerEventScope {
                        while (true) for (finger in awaitPointerEvent(PointerEventPass.Initial).changes) {
                            if (finger.changedToDownIgnoreConsumed()) uncovered?.press(topInWindow[0] + finger.position.y.toInt(), millisSinceInput(finger.uptimeMillis))
                        }
                    }
                },
        ) {
            Box(Modifier.verticalFadingEdges(scroll).verticalScroll(scroll)) { content(sideways.takeIf { short }) }
        }
    }
}

private const val QuickAnswersMaxShare = 2f / 3

/** From here on, a third of the terminal still shows the start of a prompt. A phone on its side has about 13. */
private const val ShortTerminalRows = 18

/**
 * One-tap answers for a blocked agent's numbered prompt, above the extra keys (which have esc).
 * Each button sends its option's number. All have the same outline, so none reads as the default;
 * the prompt's focused option gets a heavier outline and a ❯ marker. An answer that grants a standing
 * permission ("Yes, and don't ask again") is quieter: a neutral outline and regular-weight text, still
 * one tap. A multi-select question's
 * checkbox items are toggles (the number toggles that item; the next frame shows the result), and
 * its [advance] row ("Next"/"Submit") is the last button. They share the width when every label
 * fits whole in two lines, and stack one per row when one doesn't, or scroll sideways when given
 * [oneRow]. [onAnswer] gets the exact keys to send, without modifiers, and says whether they went out. The keys are worked out when tapped, from [current]: the latest prompt
 * read from the screen, which may be newer than the one composed.
 * A question that has just appeared ignores taps at first (see [QuestionGuard]).
 */
@Composable
internal fun QuickAnswers(
    options: List<PromptOption>,
    advance: AdvanceRow? = null,
    asks: PromptAsks? = null,
    appearance: Int = 0,
    // A Claude agent's multi-select free-text field takes digits as text (see [PromptOptions.digitInput]).
    claude: Boolean = false,
    // Owned by the caller so a frame without the prompt doesn't drop it.
    lock: AnswerLock = remember { AnswerLock() },
    current: (() -> PromptOptions)? = null,
    // Never stacked: answers that don't fit side by side scroll sideways with this, each label whole.
    oneRow: ScrollState? = null,
    // The agent's, while its status says that it waits: another one is another question, even in the same words.
    turn: Long? = null,
    // A box, Next or Submit was tapped on a prompt that changed since, so nothing went out.
    onChanged: () -> Unit = {},
    onAnswer: (String) -> Boolean,
) {
    val blocked = LocalStatusColors.current.blocked
    val shape = RoundedCornerShape(12.dp)
    val spacing = 6.dp
    val prompt = PromptOptions(options, advance, asks = asks, appearance = appearance)
    val advanceInput = prompt.advanceInput
    val composed by rememberUpdatedState(prompt)
    val latest = current ?: { composed }
    LaunchedEffect(lock, prompt) { lock.observe(prompt) }
    SideEffect { lock.guard.show(AskedQuestion(prompt, turn, lock.answered)) }
    val holds = lock.holds
    // In case the keys were lost and the screen never changes; a deadline that passed while the
    // buttons were hidden ends at once.
    if (holds.isNotEmpty()) LaunchedEffect(lock, holds) {
        // Until it is gone: a timer can be early by the lock's clock.
        while (lock.holds === holds) {
            delay((holds.minOf { it.until } - lock.now()).coerceAtLeast(1))
            lock.expire()
        }
    }
    val pending = holds.isNotEmpty()
    // Dimmed only if the wait shows: the next question usually replaces the buttons sooner.
    val alpha by animateFloatAsState(
        if (pending) 0.38f else 1f,
        tween(durationMillis = 150, delayMillis = if (pending) 300 else 0),
        label = "pending",
    )
    val count = options.size + if (advanceInput != null) 1 else 0
    val labelStyle = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val bold = labelStyle.copy(fontWeight = FontWeight.Bold)
    // Measured, so they grow with the font scale like the text does.
    val markerWidth = with(density) { measurer.measure("❯", bold).size.width.toDp() } + 4.dp
    val numberWidth = with(density) { measurer.measure("8", bold).size.width.toDp() }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp)) {
        // Side by side only when every label fits whole in two lines; otherwise one answer per row.
        // Where rows are scarce, one line.
        val sharedLines = if (oneRow != null) 1 else 2
        val slot = (maxWidth - spacing * (count - 1)) / count
        val inRow = slot >= QuickAnswerMinWidth && options.all { option ->
            val reserved = QuickAnswerPadding * 2 + markerWidth + numberWidth + 6.dp + (if (option.checked != null) 22.dp else 0.dp)
            val width = with(density) { (slot - reserved).roundToPx() }
            width > 0 && !measurer.measure(
                option.shownLabel, bold, maxLines = sharedLines,
                constraints = Constraints(maxWidth = width),
            ).hasVisualOverflow
        } && (advance == null || advanceInput == null || with(density) {
            measurer.measure(advance.label, bold, maxLines = 1,
                constraints = Constraints(maxWidth = (slot - QuickAnswerPadding * 2 - markerWidth).roundToPx().coerceAtLeast(1)),
            ).hasVisualOverflow.not()
        })
        val scrolling = oneRow != null && !inRow

        @Composable
        fun answer(
            modifier: Modifier,
            marked: Boolean,
            quiet: Boolean = false,
            semantics: Modifier,
            role: Role,
            clickLabel: String,
            enabled: Boolean,
            onClick: () -> Unit,
            content: @Composable RowScope.() -> Unit,
        ) {
            val interactions = remember { MutableInteractionSource() }
            val click = rememberPressedClick(lock.guard::press, onClick)
            Row(
                modifier
                    .then(semantics)
                    .then(click.modifier)
                    .clickable(interactionSource = interactions, indication = null, enabled = enabled,
                        onClickLabel = clickLabel, role = role, onClick = click)
                    .padding(vertical = 2.dp)
                    .heightIn(min = 44.dp)
                    .clip(shape)
                    // Every answer has the same outline: none looks like the default. The prompt's
                    // own selection gets a heavier outline and a marker, never a fill. A standing
                    // grant's outline is neutral, so it doesn't read as the answer to reach for.
                    .border(if (marked) 2.dp else 1.dp, if (quiet) MaterialTheme.colorScheme.outline else blocked, shape)
                    .indication(interactions, ripple())
                    .padding(horizontal = QuickAnswerPadding, vertical = 4.dp),
                horizontalArrangement = if (inRow || scrolling) Arrangement.Center else Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val marker = @Composable {
                    Box(Modifier.width(markerWidth)) {
                        if (marked) Text("❯", style = labelStyle, fontWeight = FontWeight.Bold, color = blocked)
                    }
                }
                if (inRow || scrolling) {
                    marker()
                    content()
                } else {
                    // Centred in the button as a whole, but a label that wraps keeps its marker,
                    // number and checkbox on its first line.
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.Top) {
                        marker()
                        content()
                    }
                }
            }
        }

        @Composable
        fun answers(slotModifier: Modifier) {
            options.forEach { option ->
                val marked = option.focused
                val quiet = option.grantsStanding
                val color = if (quiet) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                val checked = option.checked
                val highlight = Modifier.semantics {
                    selected = marked
                    if (marked) stateDescription = when (checked) {
                        null -> "Highlighted in the prompt"
                        true -> "Checked, highlighted in the prompt"
                        false -> "Not checked, highlighted in the prompt"
                    }
                }
                answer(
                    modifier = slotModifier,
                    marked = marked,
                    quiet = quiet,
                    // The next remote frame supplies the updated checkbox state.
                    semantics = if (checked == null) highlight else highlight.semantics { toggleableState = ToggleableState(checked) },
                    role = if (checked == null) Role.Button else Role.Checkbox,
                    clickLabel = if (checked == null) "Answer ${option.number}" else "Toggle ${option.number}",
                    enabled = holds.all { it.ticked } && prompt.ticks(option.number, claude) || !pending,
                    onClick = {
                        val now = latest()
                        if (!lock.digit(now, option.number, claude, prompt, onAnswer) && checked != null &&
                            !lock.holds(tick = true) && !lock.stillOffers(prompt, option.number, now)) onChanged()
                    },
                ) {
                    if (checked != null) {
                        Icon(
                            if (checked) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                            contentDescription = null,
                            tint = color,
                            modifier = Modifier.padding(end = 4.dp).size(18.dp),
                        )
                    }
                    Text(
                        option.number.toString(),
                        style = labelStyle,
                        fontWeight = if (quiet) FontWeight.Medium else FontWeight.Bold,
                        color = color,
                    )
                    Text(
                        option.shownLabel,
                        style = labelStyle,
                        fontWeight = when {
                            marked -> FontWeight.Bold
                            quiet -> FontWeight.Normal
                            else -> FontWeight.Medium
                        },
                        color = color,
                        // Side by side they fit in two lines (checked above). Stacked, a label gets
                        // every line it needs: what is left out could be part of what it grants.
                        maxLines = if (scrolling) 1 else if (inRow) 2 else Int.MAX_VALUE,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (inRow) TextAlign.Center else TextAlign.Start,
                        // A scrolling row has no width to share out.
                        modifier = Modifier.padding(start = 6.dp).then(if (scrolling) Modifier else Modifier.weight(1f, fill = !inRow)),
                    )
                }
            }
            if (advance != null && advanceInput != null) {
                val color = MaterialTheme.colorScheme.onSurface
                val marked = advance.focused
                val clickLabel = if (advance.label == "Submit") "Submit" else "Next question"
                answer(
                    modifier = slotModifier,
                    marked = marked,
                    semantics = Modifier.semantics {
                        selected = marked
                        if (marked) stateDescription = "Highlighted in the prompt"
                    },
                    role = Role.Button,
                    clickLabel = clickLabel,
                    enabled = !pending,
                    onClick = {
                        val now = latest()
                        if (!lock.advance(now, prompt, onAnswer) && !lock.held && !prompt.stillAdvances(now)) onChanged()
                    },
                ) {
                    Text(
                        advance.label,
                        style = labelStyle,
                        fontWeight = FontWeight.Bold,
                        color = color,
                        maxLines = 1,
                    )
                }
            }
        }

        if (inRow) {
            Row(Modifier.fillMaxWidth().alpha(alpha), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                answers(Modifier.weight(1f))
            }
        } else if (oneRow != null) {
            Row(
                Modifier.fillMaxWidth().alpha(alpha).fadingEdges(oneRow).horizontalScroll(oneRow),
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                answers(Modifier.widthIn(min = QuickAnswerMinWidth))
            }
        } else {
            Column(Modifier.fillMaxWidth().alpha(alpha), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                answers(Modifier.fillMaxWidth())
            }
        }
    }
}

private val QuickAnswerMinWidth = 84.dp
private val QuickAnswerPadding = 10.dp

/** How long the quick answers wait for the screen to change after a held input before taking taps again. */
internal const val AdvancePendingMillis = 1500L

/** How long they wait after other input to the pane, which may change nothing (Up at the top). */
internal const val StaleInputMillis = 700L

/**
 * Holds the quick answers while the screen may still show the prompt from before an input that
 * changes it, since their keys depend on the screen. Each hold ends when a prompt read from the
 * screen shows the change, or at its deadline:
 * - after a Next, or a digit answering a Claude single-select question: another question with
 *   options (the focus reaching Next first, or a frame without the prompt, keeps it);
 * - after a digit sent with an Up first: any other prompt state with options;
 * - after any other input to the pane ([inputSent]): any other prompt state.
 * Holds start only if the keys went out, and taps check them when they land, not when composed. Those that a tick
 * starts don't hold other ticks, which go out in their order whatever the screen shows by then.
 */
@Stable
internal class AnswerLock(internal val now: () -> Long = SystemClock::uptimeMillis) {
    class Hold internal constructor(
        val until: Long,
        internal val otherInput: Boolean,
        /** From a box ticked. */
        internal val ticked: Boolean,
        /** That moved the focus out of the free-text field first. */
        internal val leftField: Boolean,
        internal val releasedBy: (PromptOptions) -> Boolean,
    )

    var holds by mutableStateOf(emptyList<Hold>())
        private set

    /** For the quick answers over the terminal; the composer has its own. */
    internal val guard = QuestionGuard(now)

    /** The [PromptOptions.appearance] of the last question an answer went out to. A toggle is no answer. */
    internal var answered: Int? = null
        private set

    // While the quick answers send, so their own keys don't count as other input.
    private var sending = false

    /** The boxes ticked lately, as number to appearance, until when the screen can still show them as they were. */
    private val ticked = mutableMapOf<Pair<Int, Int>, Long>()

    internal val held: Boolean get() = holds(tick = false)

    /** Whether it holds an answer, or a [tick]. */
    internal fun holds(tick: Boolean): Boolean = now().let { t -> holds.any { t < it.until && !(tick && it.ticked) } }

    /** [PromptOptions.stillOffers], also for a box that only its last tick here changed since it was [shown]. */
    internal fun stillOffers(shown: PromptOptions, number: Int, current: PromptOptions): Boolean {
        if (shown.stillOffers(number, current)) return true
        val until = ticked[number to current.appearance] ?: return false
        return now() < until && shown.stillOffers(number, current.copy(options = current.options.map {
            if (it.number == number) it.copy(checked = it.checked?.not()) else it
        }))
    }

    // Expired holds go first, and other input replaces its previous hold: typing without a prompt on
    // screen (nothing observes or expires them) keeps at most one.
    private fun hold(millis: Long, otherInput: Boolean = false, ticked: Boolean = false, leftField: Boolean = false, releasedBy: (PromptOptions) -> Boolean) {
        val t = now()
        holds = holds.filter { t < it.until && !(otherInput && it.otherInput) } + Hold(t + millis, otherInput, ticked, leftField, releasedBy)
    }

    private fun sent(input: String, send: (String) -> Boolean): Boolean {
        sending = true
        try {
            return send(input)
        } finally {
            sending = false
        }
    }

    private fun untilAnotherQuestion(current: PromptOptions) {
        hold(AdvancePendingMillis) { it.options.isNotEmpty() && !it.sameQuestion(current) }
    }

    /** A Next tapped on [shown], unless held or [current], now on the screen, is another. Whether it went out. */
    fun advance(current: PromptOptions, shown: PromptOptions, send: (String) -> Boolean): Boolean {
        val input = current.advanceInput ?: return false
        if (held || !shown.stillAdvances(current) || !sent(input, send)) return false
        answered = current.appearance
        untilAnotherQuestion(current)
        return true
    }

    /** Digit [number] tapped on [shown], unless held or not the same on [current], now on the screen. Whether it went out. */
    fun digit(
        current: PromptOptions, number: Int, claude: Boolean, shown: PromptOptions, send: (String) -> Boolean,
    ): Boolean {
        // The prompt may be gone, half redrawn or another one while its answers still show.
        val tick = current.ticks(number, claude)
        if (holds(tick) || !stillOffers(shown, number, current)) return false
        // After a tick that left the field, the screen can still show the focus there.
        val left = tick && now().let { t -> holds.any { it.leftField && t < it.until } }
        val input = if (left) number.toString() else current.digitInput(number, claude)
        if (!sent(input, send)) return false
        if (tick) now().let { t ->
            ticked.values.removeAll { it <= t }
            ticked[number to current.appearance] = t + AdvancePendingMillis
        }
        if (current.options.any { it.number == number && it.checked == null }) answered = current.appearance
        when {
            // It moved the focus: Next and the field's position are stale until the screen shows it.
            input != number.toString() -> hold(AdvancePendingMillis, ticked = tick, leftField = true) { it.options.isNotEmpty() && !it.sameAnswers(current) }
            // It answered the question; a second tap would answer the next one. Toggles don't.
            claude && current.options.none { it.checked != null } ->
                untilAnotherQuestion(current)
        }
        return true
    }

    fun advance(current: PromptOptions, send: (String) -> Boolean) = advance(current, current, send)
    fun digit(current: PromptOptions, number: Int, claude: Boolean, send: (String) -> Boolean) = digit(current, number, claude, current, send)

    /** Other input went to the pane while it showed [current], or a box was [ticked]. */
    fun inputSent(current: PromptOptions, ticked: Boolean = false) {
        if (!sending) hold(StaleInputMillis, otherInput = true, ticked = ticked) { !it.sameAnswers(current) }
    }

    /** A prompt read from the screen. */
    fun observe(prompt: PromptOptions) {
        val left = holds.filterNot { it.releasedBy(prompt) }
        if (left.size != holds.size) holds = left
    }

    fun expire() {
        val t = now()
        val left = holds.filter { t < it.until }
        if (left.size != holds.size) holds = left
    }
}

@Composable
private fun PaneOverlay(
    recovery: PaneRecovery,
    onTakeOver: () -> Unit,
    onWatch: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    when (recovery) {
        PaneRecovery.None -> return
        PaneRecovery.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
        }
        is PaneRecovery.WaitingForHost, is PaneRecovery.Actions -> Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f)).clickable(enabled = false) {},
            contentAlignment = Alignment.Center,
        ) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.padding(24.dp)) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val state = (recovery as? PaneRecovery.Actions)?.state
                    val (title, body) = when {
                        // The banner above has the host's actions; this pane only waits for it.
                        recovery is PaneRecovery.WaitingForHost -> if (recovery.failed) {
                            "Not connected" to "This pane reopens once the connection is back."
                        } else {
                            "Offline" to "Waiting for the connection to come back…"
                        }
                        state is PaneState.Busy -> if (state.afterReconnect) {
                            "Confirm control after reconnecting" to
                                "The previous connection may still hold this pane, or another client may control it. Take control here only if you want to replace that controller, or watch without changing it."
                        } else {
                            "Pane in use" to "Another client is controlling this pane. Take control here, or just watch. $TAKE_CONTROL_RESIZES"
                        }
                        state is PaneState.Closed -> "Stream ended" to (state.reason ?: "The pane stream closed.")
                        else -> "" to ""
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    when {
                        recovery is PaneRecovery.WaitingForHost -> if (!recovery.failed) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                        state is PaneState.Busy -> {
                            Button(onClick = onTakeOver, modifier = Modifier.fillMaxWidth()) { Text("Take control") }
                            OutlinedButton(onClick = onWatch, modifier = Modifier.fillMaxWidth()) { Text("Watch only") }
                        }
                        state is PaneState.Closed -> {
                            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("Reconnect") }
                            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to space") }
                        }
                    }
                }
            }
        }
    }
}

private const val SWIPE_PX = 120f
