package dev.herdroid.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.herdroid.app
import dev.herdroid.data.BuiltInKey
import dev.herdroid.data.KeyPress
import dev.herdroid.data.KeyProblem
import dev.herdroid.data.MAX_KEY_NAME
import dev.herdroid.data.MAX_OWN_KEYS
import dev.herdroid.data.OwnKey
import dev.herdroid.data.PressedKey
import dev.herdroid.data.TerminalInputMode
import dev.herdroid.data.TerminalKey
import dev.herdroid.data.TerminalKeys
import dev.herdroid.terminal.ModifierState
import dev.herdroid.ui.components.ReadableWidth
import dev.herdroid.ui.terminal.ExtraKeysBar
import dev.herdroid.ui.terminal.SCROLLING_GUARANTEED_KEYS
import dev.herdroid.ui.theme.Mono
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.launch

/** Where the keys under the terminal are chosen. Each change is saved as it is made. */
@Composable
fun TerminalKeysScreen(onBack: () -> Unit) {
    val prefs = LocalContext.current.app.preferences
    val keys by prefs.terminalKeys.collectAsState()
    TerminalKeysEditor(keys, prefs::setTerminalKeys, onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TerminalKeysEditor(keys: TerminalKeys, onChange: (TerminalKeys) -> Unit, onBack: () -> Unit) {
    // The id of the own key being edited, or "" for a new one.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    // Kept while one is edited.
    val list = rememberLazyListState()
    editing?.let { id ->
        val key = keys.own.firstOrNull { it.id == id }
        KeyEditor(keys, key, onSave = { press, name ->
            onChange(if (key == null) keys.add(press, name) else keys.edit(key, press, name))
            editing = null
        }, onDelete = {
            if (key != null) onChange(keys.delete(key))
            editing = null
        }, onBack = { editing = null })
        return
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(onChange)
    // An offer to undo is for what was there before: it would take this change back too.
    val change = remember(snackbar) { { to: TerminalKeys -> snackbar.currentSnackbarData?.dismiss(); latest(to) } }
    val current by rememberUpdatedState(keys)
    val drag = remember(list) { KeyDrag(list) { current } }
    // While one is dragged, in the order it would leave them.
    val shown = drag.moved(keys).shown
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                expandedHeight = maxOf(64.dp, 48.dp * LocalDensity.current.fontScale),
                title = { Text("Terminal keys") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More options") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Restore original keys") }, enabled = keys != keys.original(), onClick = {
                            menu = false
                            val before = keys
                            change(keys.original())
                            scope.launch {
                                val answer = snackbar.showSnackbar("Original keys restored", "Undo", duration = SnackbarDuration.Long)
                                if (answer == SnackbarResult.ActionPerformed) latest(before)
                            }
                        })
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            KeysPreview(shown)
            ReadableWidth(Modifier.weight(1f).fillMaxWidth(), minimum = 0.dp) { gutter ->
                LazyColumn(
                    Modifier.fillMaxSize().testTag("terminal keys"),
                    state = list,
                    contentPadding = PaddingValues(gutter, 0.dp, gutter, padding.calculateBottomPadding() + 24.dp),
                ) {
                    item("shown") {
                        // Above the list and not over it, where it would cover the switches.
                        FlowRow(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                            Heading("In the row")
                            if (keys.own.size < MAX_OWN_KEYS) TextButton(onClick = { editing = "" }, Modifier.padding(top = 8.dp)) {
                                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                                Text("Add key", Modifier.padding(start = 8.dp))
                            }
                        }
                        if (BuiltInKey.ENTER in keys.hidden) Note("Enter is hidden. The phone keyboard's Enter still works.")
                        if (BuiltInKey.ESCAPE in keys.hidden) Note("Esc is hidden, so this row can't cancel an agent's question.")
                        if (keys.own.size >= MAX_OWN_KEYS) Note(KeyProblem.TooMany.message)
                    }
                    shown.forEachIndexed { place, key ->
                        if (place == SCROLLING_GUARANTEED_KEYS) item("line") { InViewLine(Modifier.animateItem()) }
                        item(key.id) {
                            val dragged = drag.id == key.id
                            fun move(to: Int): Boolean { change(keys.move(key.id, to)); return true }
                            KeyLine(
                                key, place = "Place ${place + 1} of ${shown.size}", shown = true,
                                onShown = { change(keys.hide(key.id)) },
                                onEdit = (key as? OwnKey)?.let { { editing = it.id } },
                                actions = listOfNotNull(
                                    CustomAccessibilityAction("Move up") { move(place - 1) }.takeIf { place > 0 },
                                    CustomAccessibilityAction("Move down") { move(place + 1) }.takeIf { place < shown.lastIndex },
                                    CustomAccessibilityAction("Move to start") { move(0) }.takeIf { place > 0 },
                                    CustomAccessibilityAction("Move to end") { move(shown.lastIndex) }.takeIf { place < shown.lastIndex },
                                ),
                                handle = Modifier.pointerInput(key.id) {
                                    detectVerticalDragGestures(
                                        onDragStart = { drag.start(key.id) },
                                        onDragEnd = { drag.end(key.id)?.takeIf { it != current }?.let(change) },
                                        onDragCancel = { drag.end(key.id) },
                                    ) { pointer, by -> pointer.consume(); drag.by(key.id, by) }
                                },
                                modifier = if (dragged) Modifier.zIndex(1f).graphicsLayer { translationY = drag.translation() } else Modifier.animateItem(),
                                lifted = dragged,
                            )
                        }
                    }
                    if (keys.hidden.isNotEmpty()) {
                        item("hidden") { Heading("Hidden") }
                        keys.hidden.forEach { key -> item(key.id) {
                            KeyLine(key, place = "Hidden", shown = false, onShown = { change(keys.show(key.id)) },
                                onEdit = (key as? OwnKey)?.let { { editing = it.id } }, modifier = Modifier.animateItem())
                        } }
                    }
                }
            }
        }
        if (drag.id != null) LaunchedEffect(drag) { while (true) withFrameNanos { drag.frame() } }
    }
}

/** The row as the terminal has it, always dark, on a screen of the app's theme. Its keys do nothing, and the list tells what they are. */
@Composable
private fun KeysPreview(keys: List<TerminalKey>) = WoolooMobileTheme(darkTheme = true) {
    // Surface sets the color of what is on it, which is the app's theme's otherwise.
    Surface(Modifier.fillMaxWidth().testTag("preview").clearAndSetSemantics {}, color = MaterialTheme.colorScheme.surface) {
        ExtraKeysBar(
            remember { ModifierState() }, haptics = false, onSpecial = { true }, onText = {}, onPaste = {}, onToggleKeyboard = {}, onComposer = {},
            composerHighlighted = false, inputMode = TerminalInputMode.COMMAND, onInputModeChange = {},
            inputEnabled = false, keyboardEnabled = false, keys = keys, onEditKeys = {}, preview = true,
            modifier = Modifier.padding(vertical = 8.dp),
        )
    }
}

@Composable
private fun Heading(text: String) = Text(
    text, Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
)

@Composable
private fun Note(text: String) = Text(
    text, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
)

@Composable
private fun InViewLine(modifier: Modifier) = Column(modifier.padding(horizontal = 16.dp)) {
    HorizontalDivider(color = MaterialTheme.colorScheme.primary)
    Text("Keys above this line show without scrolling.", Modifier.padding(vertical = 6.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

/** One key. [handle] is what drags it, if it can be: only its handle, for the list to scroll from anywhere else. */
@Composable
private fun KeyLine(
    key: TerminalKey,
    place: String,
    shown: Boolean,
    onShown: () -> Unit,
    onEdit: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actions: List<CustomAccessibilityAction> = emptyList(),
    handle: Modifier? = null,
    lifted: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().background(if (lifted) colors.surfaceContainerHigh else colors.surface)
            .heightIn(min = 56.dp).padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).then(handle ?: Modifier).testTag("handle ${key.id}"), contentAlignment = Alignment.Center) {
            // A screen reader moves the line with its actions.
            if (handle != null) Icon(Icons.Outlined.DragHandle, null, tint = colors.onSurfaceVariant)
        }
        Row(
            Modifier.weight(1f).heightIn(min = 56.dp)
                .then(if (onEdit != null) Modifier.clickable(onClickLabel = "Edit key", onClick = onEdit) else Modifier)
                .semantics(mergeDescendants = true) {
                    stateDescription = place
                    if (actions.isNotEmpty()) customActions = actions
                }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.sizeIn(minWidth = 56.dp, minHeight = 38.dp).clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceContainerHighest).padding(horizontal = 7.dp).clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                if (key == BuiltInKey.PASTE) Icon(Icons.Outlined.ContentPaste, null)
                else Text(key.label, fontFamily = Mono, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge)
            }
            Column(Modifier.weight(1f)) {
                if (key is OwnKey) {
                    Text(key.name, style = MaterialTheme.typography.bodyLarge)
                    Text(key.press.title, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                } else Text(key.spoken, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Switch(shown, onCheckedChange = { onShown() }, Modifier.semantics { contentDescription = "Show ${key.spoken}" })
    }
}

/** A key of the list that follows the finger, the first of them. The others make room as it passes them. */
@Stable
private class KeyDrag(private val list: LazyListState, private val keys: () -> TerminalKeys) {
    var id by mutableStateOf<String?>(null)
        private set
    /** Its place by now. The keys may change meanwhile, so nothing else is kept of them. */
    private var place by mutableIntStateOf(0)
    /** Where its top is, in the list's view. */
    private var top by mutableFloatStateOf(0f)

    private fun line(id: String?) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    /** [keys] as the drag would leave them. */
    fun moved(keys: TerminalKeys): TerminalKeys = id?.let { keys.move(it, place) } ?: keys

    fun start(id: String) {
        if (this.id != null) return
        top = (line(id) ?: return).offset.toFloat()
        place = keys().shown.indexOfFirst { it.id == id }
        this.id = id
    }

    fun by(id: String, delta: Float) {
        if (id == this.id) top += delta
    }

    fun translation(): Float = line(id)?.let { top - it.offset } ?: 0f

    /** The keys with [id] where it was dropped, or null if it wasn't dragged. */
    fun end(id: String): TerminalKeys? {
        if (id != this.id) return null
        makeRoom()
        return moved(keys()).also { this.id = null }
    }

    private fun makeRoom() {
        val own = line(id) ?: return
        val keys = moved(keys()).shown
        val from = keys.indexOfFirst { it.id == id }
        // A line makes room once this one covers half of it. It lands where it was dropped, and lines of different heights don't take turns.
        val to = list.layoutInfo.visibleItemsInfo.mapNotNull { other ->
            val place = keys.indexOfFirst { it.id == other.key }
            val half = other.offset + other.size / 2f
            place.takeIf { it >= 0 && (it > from && top + own.size > half || it < from && top < half) }
        }.let { passed -> passed.filter { it > from }.maxOrNull() ?: passed.minOrNull() } ?: return
        // The list stays where it is, also when the first line in view is the one that moves.
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        place = to
    }

    /**
     * Goes on through the list at its edges, and makes room as that or the last move needs. Within the frame, before it
     * is composed: the list would be laid out once more in its old order otherwise, and then follow its first line.
     */
    fun frame() {
        scrollAtTheEdge()
        makeRoom()
    }

    private fun scrollAtTheEdge() {
        val own = line(id) ?: return
        val view = list.layoutInfo
        // Not at the very end, where the system's own gestures are.
        val end = view.viewportEndOffset - view.afterContentPadding
        val over = when {
            top < view.viewportStartOffset -> top - view.viewportStartOffset
            top + own.size > end -> top + own.size - end
            else -> return
        }
        list.dispatchRawDelta((over / 2).coerceIn(-24f, 24f))
    }
}

/** One key with its modifiers, and a name: nothing here takes a text or a sequence. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyEditor(
    keys: TerminalKeys, key: OwnKey?, onSave: (KeyPress, String) -> Unit, onDelete: () -> Unit, onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var chosen by rememberSaveable { mutableStateOf(key?.press?.key?.id) }
    var ctrl by rememberSaveable { mutableStateOf(key?.press?.ctrl ?: false) }
    var alt by rememberSaveable { mutableStateOf(key?.press?.alt ?: false) }
    var shift by rememberSaveable { mutableStateOf(key?.press?.shift ?: false) }
    // Null: the one that comes with the key.
    var typed by rememberSaveable { mutableStateOf(key?.name) }
    val press = PressedKey.entries.firstOrNull { it.id == chosen }?.let { KeyPress(it, ctrl, alt, shift) }
    val name = typed ?: press?.shortName.orEmpty()
    val problem = press?.let { keys.problem(it, name, key) }
    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = maxOf(64.dp, 48.dp * LocalDensity.current.fontScale),
                title = { Text(if (key == null) "Add key" else "Edit key") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = { if (key != null) IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "Delete key") } },
            )
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).imePadding().navigationBarsPadding()) {
                ReadableWidth(Modifier.fillMaxWidth()) { gutter ->
                    Row(Modifier.padding(horizontal = gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            problem?.message ?: press?.title.orEmpty(),
                            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Button(enabled = press != null && problem == null, onClick = { if (press != null) onSave(press, name) }) { Text("Save") }
                    }
                }
            }
        },
    ) { padding ->
        ReadableWidth(Modifier.padding(padding).fillMaxSize()) { gutter ->
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = gutter).padding(bottom = 24.dp)) {
                OutlinedTextField(
                    name, onValueChange = { if (it.trim().codePointCount(0, it.trim().length) <= MAX_KEY_NAME) typed = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    label = { Text("Name") }, singleLine = true,
                    isError = problem == KeyProblem.NoName || problem == KeyProblem.NameTaken,
                    supportingText = { Text("Up to ${MAX_KEY_NAME} characters") },
                )
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(ctrl, onClick = { ctrl = !ctrl }, label = { Text("Ctrl") })
                    FilterChip(alt, onClick = { alt = !alt }, label = { Text("Alt") })
                    FilterChip(shift, onClick = { shift = !shift }, label = { Text("Shift") })
                }
                press?.warning?.let {
                    Text(
                        it, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                PressedKey.Group.entries.forEach { group ->
                    Text(group.title, Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PressedKey.entries.filter { it.group == group }.forEach { one ->
                            FilterChip(chosen == one.id, onClick = { chosen = one.id }, label = {
                                Text(one.face, Modifier.semantics { contentDescription = one.title }, fontFamily = Mono)
                            })
                        }
                    }
                }
            }
        }
    }
}
