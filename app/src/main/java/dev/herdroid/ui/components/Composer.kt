package dev.herdroid.ui.components

import androidx.compose.runtime.DisposableEffect
import androidx.core.view.WindowCompat
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.heading
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.SideEffect
import dev.herdroid.ui.terminal.AskedQuestion
import dev.herdroid.ui.terminal.QuestionGuard
import dev.herdroid.ui.terminal.UncoveredAnswers
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.VisualTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.BottomSheetDefaults
import dev.herdroid.ui.theme.Mono
import androidx.compose.ui.unit.dp
import dev.herdroid.herdr.AgentStatus

/**
 * A quick reply that is typed straight into the pane (raw terminal input). A [quiet] one, an answer
 * granting a standing permission, is shown with less weight than the others. [ticks] is the number of the box
 * that it ticks or unticks, for one that answers nothing yet. With [checked], it is a box that is marked so; its button always has room for the mark, so that none moves as it changes.
 */
data class QuickReply(val label: String, val input: String, val quiet: Boolean = false, val ticks: Int? = null, val checked: Boolean? = null)

/** The raw keys offered to an agent after its answers. */
val AgentKeyReplies = listOf(
    QuickReply("⏎ Enter", "\r"),
    QuickReply("y", "y"),
    QuickReply("n", "n"),
    QuickReply("Esc", "\u001b"),
    QuickReply("⇧Tab", "\u001b[Z"),
    QuickReply("Ctrl‑C", "\u0003"),
)

/**
 * The keys offered to an agent: without y and n while the prompt is a numbered menu (its [answers]
 * were read from the screen), where a letter answers nothing.
 */
fun agentKeyReplies(answers: List<QuickReply> = emptyList()): List<QuickReply> =
    if (answers.isEmpty()) AgentKeyReplies else AgentKeyReplies.filter { it.input != "y" && it.input != "n" }

val ShellQuickReplies = listOf(
    QuickReply("Ctrl‑C", "\u0003"),
    QuickReply("⏎ Enter", "\r"),
    QuickReply("↑ last", "\u001b[A"),
    QuickReply("clear", "clear\r"),
    QuickReply("q", "q"),
)

/** Esc and Ctrl-C only ever cancel; any other key can answer a prompt (Enter takes the focused option). */
internal val CancelInputs = setOf("\u001b", "\u0003")

/**
 * The comfortable way to talk to an agent from a phone: a real multi-line text field with
 * autocorrect, swipe typing and voice input, sent as one prompt. Typing into a TUI
 * keystroke-by-keystroke is reserved for the terminal itself. Images can be attached from the
 * photo picker or inserted from the keyboard; see [ImageAttachments].
 *
 * What is written stays in [drafts] under [draftKey] until it is sent, however the sheet closes.
 * An agent's prompt shows as its [question] and [answers]; while it is being read ([readingPrompt])
 * or when it can't be ([onOpenTerminal], which leads to it), no answer can be given and only the keys
 * that cancel work: the others would answer it unseen. [answers] given while reading are the last
 * question's, which stay where they are, turned off. Those of a question that has just appeared, as [asking] tells
 * it from others, ignore taps at first (see [QuestionGuard]); the keys don't. Nothing takes the taps that go on
 * where the answers were, here or under the sheet once it closed (see [StrayTouches]).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ComposerSheet(
    title: String,
    agentStatus: AgentStatus?,
    isAgent: Boolean,
    onDismiss: () -> Unit,
    onQuickReply: (QuickReply) -> Unit,
    onSend: suspend (text: String, images: List<File>, uploads: AttachmentUploads) -> Result<Unit>,
    answers: List<QuickReply> = emptyList(),
    /** What the [answers] answer, for them to ignore taps while it is new. Null: they never do. */
    asking: AskedQuestion? = null,
    now: () -> Long = SystemClock::uptimeMillis,
    watchOnly: Boolean = false,
    canTakeControl: Boolean = true,
    onTakeControl: () -> Unit = {},
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    /** Everything the [answers] answer, whole. */
    question: String? = null,
    /** From the terminal's own composer only, instead of [question]: it can be shortened. */
    terminalExcerpt: List<String> = emptyList(),
    readingPrompt: Boolean = false,
    /** With [readingPrompt]: only the boxes ticked here change it, so more can be ticked meanwhile. */
    ticking: Boolean = false,
    /** Whether a key that could answer waits until the pane tells if it would: until then, no other. */
    checkingPane: Boolean = false,
    /** With [onOpenTerminal]: it isn't sure that there is a question, so the keys stay on and look again. */
    maybeAsking: Boolean = false,
    onOpenTerminal: (() -> Unit)? = null,
    drafts: ComposerDrafts = remember { ComposerDrafts() },
    draftKey: DraftKey = DraftKey("", null, ""),
    /** The pane's terminal in a current snapshot (see [ComposerDrafts.of]). */
    terminalId: String? = null,
    /** A send failed after this sheet closed: only the screen, if it's still there, can say so. */
    onFailedAfterClose: (error: Throwable, paneClosed: Boolean) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sendError by remember { mutableStateOf<String?>(null) }
    // Not another draft if the terminal changes: this one says that its pane closed.
    val draft = remember(drafts, draftKey) { drafts.of(draftKey, terminalId) }
    LaunchedEffect(draft, terminalId) { drafts.note(draftKey, draft, terminalId) }
    DisposableEffect(draft) {
        draft.sheetOpened()
        onDispose { draft.sheetClosed() }
    }
    val sending = draft.sending
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val opening = rememberFinishOpening(sheetState, onDismiss)
    val text = draft.text
    val images = draft.images
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        val keep = drafts.images
        withContext(Dispatchers.IO) { ImageAttachments.pruneStale(context, keep) }
    }
    // Watching: keystrokes wouldn't reach the pane. A message to an agent goes through herdr instead.
    val shellWatching = watchOnly && !isAgent
    // The keyboard's content receiver is remembered once: it reads the current value through this.
    val attachBlocked by rememberUpdatedState(shellWatching)

    fun attach(uri: Uri): Boolean {
        if (draft.sending || draft.paneClosed || attachBlocked || images.size + draft.preparing >= MAX_IMAGES) return false
        // Started at once and not cancelled with the sheet: the image belongs to the draft.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            draft.preparing++
            try { withContext(NonCancellable) { draft.add(ImageAttachments.prepare(context, uri)) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                scope.launch {
                    val result = snackbar.showSnackbar(
                        message = "Couldn't attach image: ${e.message}",
                        actionLabel = "Retry",
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) attach(uri)
                }
            }
            finally { draft.preparing-- }
        }
        return true
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES)) { uris ->
        uris.take(MAX_IMAGES - images.size).forEach { attach(it) }
    }
    // Images committed by the keyboard (Gboard clipboard, screenshots, stickers) or pasted.
    val receiver = remember(draft) {
        ReceiveContentListener { content ->
            if (!content.hasMediaType(MediaType.Image)) return@ReceiveContentListener content
            content.consume { item -> item.uri?.let { attach(it) } ?: false }
        }
    }
    // Decided once, on open: a prompt answered or appearing later doesn't pop the keyboard up.
    val focusOnOpen = remember { !shellWatching && !(isAgent && (answers.isNotEmpty() || readingPrompt)) }
    // The answers are the last question's, kept in their place.
    val readingAgain = readingPrompt && answers.isNotEmpty()
    // Its own: here a question appears as the sheet opens, whatever the terminal showed before.
    val guard = remember { QuestionGuard(now) }
    // Where the answers were, for this sheet's touches and for those of the screen under it once it closed.
    val screen = LocalContext.current.activity()?.window
    val uncovered = remember(screen) { screen?.let { StrayTouches.of(it).answers } ?: UncoveredAnswers() }
    val handle = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // Of what is in view of the question, and of the notices.
    var questionAt by remember { mutableStateOf(Rect.Zero) }
    var noticeAt by remember { mutableStateOf(Rect.Zero) }
    // Nothing answers a question that a notice is over, until it goes.
    val covered by remember { derivedStateOf { !questionAt.intersect(noticeAt).isEmpty } }
    val asked = question != null || terminalExcerpt.isNotEmpty()
    val questionCovered = answers.isNotEmpty() && asked && covered
    val canSend = (text.text.isNotBlank() || images.isNotEmpty()) && draft.preparing == 0 && !sending && !shellWatching && !draft.paneClosed

    ModalBottomSheet(
        // Also while sending, which goes on without the sheet.
        onDismissRequest = opening.close,
        sheetState = sheetState,
        // Tall content (large text, the keyboard up) expands the sheet to the top of its edge-to-edge
        // window. Padded outside the surface, the sheet lays itself out in the window less the status
        // bar: its top edge and drag handle stay below it and its bottom still meets the keyboard.
        modifier = Modifier.statusBarsPadding(),
        dragHandle = { Box(Modifier.onPlaced { handle[0] = it }) { BottomSheetDefaults.DragHandle() } },
    ) {
        opening.Marker()
        val view = LocalView.current
        DisposableEffect(view, uncovered) {
            view.dialogWindow()?.let { StrayTouches.of(it, uncovered) }?.canDrag = { y ->
                handle[0]?.takeIf { it.isAttached }?.let { y >= it.positionOnScreen().y } == true
            }
            onDispose {}
        }
        SheetSystemBarsFollowTheme()
        Box {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                // Pinned: the title and the agent's state stay in view while the rest scrolls.
                Row(
                    Modifier.padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (agentStatus != null) StatusPill(agentStatus, agentStatus.name.lowercase())
                }
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    @Composable
                    fun replies(replies: List<QuickReply>, modifier: Modifier = Modifier, accepts: (ago: Long) -> Boolean = { true }, allowed: (QuickReply) -> Boolean = { true }) {
                        // Wrapped, never scrolled sideways: every answer (and "No, and tell Claude…") stays in
                        // view, its whole label wrapping (a chip is as wide as the sheet at most), never cut short.
                        FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            replies.forEach { reply ->
                                // With the prompt this callback was for, so it can tell that it changed.
                                val click = rememberPressedClick(accepts) { onQuickReply(reply) }
                                AssistChip(
                                    // Told as a state, which a screen reader also says as it changes, and not read as part of the label.
                                    modifier = if (reply.checked == null) click.modifier else Modifier.semantics {
                                        role = Role.Checkbox
                                        toggleableState = ToggleableState(reply.checked)
                                    }.then(click.modifier),
                                    enabled = !sending && !watchOnly && !draft.paneClosed && allowed(reply),
                                    onClick = click,
                                    label = {
                                        val weight = if (reply.quiet) FontWeight.Normal else null
                                        Box(Modifier.padding(vertical = 4.dp)) {
                                            val marked = reply.label + " ✓"
                                            if (reply.checked != null) Text(marked, Modifier.alpha(if (reply.checked) 1f else 0f).clearAndSetSemantics {}, fontWeight = weight)
                                            Text(reply.label, Modifier.alpha(if (reply.checked == true) 0f else 1f), fontWeight = weight)
                                        }
                                    },
                                    // A standing grant reads as the lesser answer, as in the terminal's bar.
                                    colors = if (reply.quiet) AssistChipDefaults.assistChipColors(
                                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ) else AssistChipDefaults.assistChipColors(),
                                )
                            }
                        }
                    }
                    if (isAgent) {
                        // The answers as their own group, in the terminal bar's order; the raw keys (y and n
                        // among them) after a label, so neither reads as part of the other.
                        if (answers.isNotEmpty() || readingPrompt || onOpenTerminal != null) Column(
                            Modifier.semantics { isTraversalGroup = true },
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (answers.isNotEmpty()) {
                                // The sheet covers the prompt: what it asks comes with its answers.
                                if (asked) Column(Modifier.onGloballyPositioned { questionAt = it.boundsInWindow() }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    question?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                                    if (terminalExcerpt.isNotEmpty()) TerminalPromptExcerpt(terminalExcerpt)
                                }
                                // While it is read again, it isn't known yet what is asked.
                                if (asking != null && !readingPrompt) SideEffect { guard.show(asking) }
                                DisposableEffect(uncovered) { onDispose { uncovered.gone() } }
                                val place = Modifier.onGloballyPositioned {
                                    // What is scrolled out of view isn't there.
                                    val inView = it.boundsInWindow()
                                    val window = (it.positionOnScreen().y - it.positionInWindow().y).toInt()
                                    if (inView.isEmpty) uncovered.gone() else uncovered.cover(window + inView.top.toInt(), window + inView.bottom.toInt())
                                }
                                replies(answers, place, accepts = { ago -> asking == null || guard.press(ago) }) { (!readingPrompt || ticking && it.ticks != null) && !questionCovered }
                            } else if (readingPrompt) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text(READING, style = MaterialTheme.typography.bodyMedium)
                                }
                            } else if (onOpenTerminal != null) {
                                Text(if (maybeAsking) "The pane may be showing a question." else "The agent's question can't be shown here.", style = MaterialTheme.typography.bodyMedium)
                                OutlinedButton(onClick = onOpenTerminal, enabled = !sending && !draft.paneClosed) { Text("Open terminal to answer") }
                            }
                        }
                        val unseenPrompt = readingPrompt || (onOpenTerminal != null && !maybeAsking)
                        Column(Modifier.semantics { isTraversalGroup = true }) {
                            Text(
                                "Keys",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.semantics { heading() },
                            )
                            replies(agentKeyReplies(answers)) { !(unseenPrompt || checkingPane || questionCovered) || it.input in CancelInputs }
                            if (unseenPrompt && !readingAgain) Text(
                                "Enter, y, n and ⇧Tab are off: they could answer a question you can't see here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        replies(ShellQuickReplies)
                    }
                    if (watchOnly) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Watching only, take control to send keys.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            // Only a live pane can be taken over, as in the watching bar.
                            if (canTakeControl) TextButton(onClick = onTakeControl, enabled = !sending) { Text("Take control") }
                        }
                    } else {
                        val busy = if (checkingPane) "Checking the pane…" else if (readingAgain) READING else null
                        // In the same room, for the buttons above not to move.
                        Box {
                            Text(
                                "Quick keys send immediately to the pane.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = if (busy != null) Modifier.alpha(0f).clearAndSetSemantics { } else Modifier,
                            )
                            if (busy != null) Text(
                                busy,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                    if (images.isNotEmpty() || draft.preparing > 0) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(images, key = { it.path }) { file ->
                                AttachmentThumbnail(file, enabled = !sending, onRemove = { images -= file; file.delete() })
                            }
                            if (draft.preparing > 0) item {
                                Box(Modifier.size(THUMB_SIZE), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ComposerField(
                            state = text,
                            focus = focus,
                            placeholder = if (isAgent) "Ask or instruct the agent…" else "Command to run…",
                            onAttach = {
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            attachEnabled = !sending && !shellWatching && !draft.paneClosed && images.size + draft.preparing < MAX_IMAGES,
                            isAgent = isAgent,
                            enabled = !sending,
                            // A watched shell can't run what is typed: don't pop the keyboard up for it.
                            // Nor over a prompt's answers, which are what the sheet opened for.
                            autoFocus = focusOnOpen,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp, max = 220.dp)
                                .focusRequester(focus)
                                .contentReceiver(receiver),
                        )
                        FilledIconButton(
                            enabled = canSend,
                            onClick = send@ {
                                if (draft.sending || draft.paneClosed) return@send
                                draft.sendStarted()
                                sendError = null
                                val message = text.text.toString()
                                val attachments = images.toList()
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    // To the end even if the screen goes away: a message that was
                                    // delivered must not come back as a draft and be sent again.
                                    val failure = withContext(NonCancellable) {
                                        // Once, here: after it the draft can already be in another send.
                                        val error = try {
                                            onSend(message, attachments, draft.uploads).getOrThrow()
                                            text.clearText()
                                            images.clear()
                                            null
                                        } catch (e: CancellationException) { throw e }
                                        catch (e: Exception) { e }
                                        finally { draft.sendEnded() }
                                        if (error == null) withContext(Dispatchers.IO) { attachments.forEach { it.delete() } }
                                        else if (!this@launch.isActive) onFailedAfterClose(error, draft.paneClosed)
                                        error
                                    }
                                    if (failure != null) sendError = failure.sendFailure()
                                    // Only this sheet: by now another one may be open.
                                    else if (isActive) opening.close()
                                }
                            },
                        ) {
                            if (sending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else Icon(Icons.AutoMirrored.Outlined.Send, "Send")
                        }
                    }
                    if (draft.paneClosed) Text(
                        "This pane closed, so nothing more can be sent to it. Copy what you need: it goes away with this sheet.",
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error,
                    )
                    sendError?.let {
                        // Under a long question it can be below the sheet's edge.
                        val inView = remember { BringIntoViewRequester() }
                        LaunchedEffect(it) { inView.bringIntoView() }
                        Text(it, Modifier.bringIntoViewRequester(inView).semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.error)
                    }
                    // One helper line is enough: for an agent, the placeholder already says what the field is for.
                    val helper = when {
                        shellWatching -> "Watching only: take control to run commands here."
                        images.isNotEmpty() -> "Images are sent to this machine with your message."
                        isAgent -> null
                        else -> "Runs in this pane when you send."
                    }
                    if (helper != null) {
                        Text(
                            helper,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                    }
                }
            }
            // Over the sheet, not in it: its bottom stays, so a notice that took its own room would move every
            // button as it comes and goes, and a tap would land on another answer. With a question at its other
            // end, over the message field: what is asked can still be read while its answers are on.
            Box(Modifier.matchParentSize().navigationBarsPadding().imePadding()) {
                SnackbarHost(snackbar, Modifier
                    .align(if (answers.isEmpty()) Alignment.TopCenter else Alignment.BottomCenter)
                    .onGloballyPositioned { noticeAt = it.boundsInWindow() })
            }
        }
    }
}

/** Prose for an agent; a shell gets its command exactly as typed. */
internal fun composerKeyboard(isAgent: Boolean): KeyboardOptions =
    if (isAgent) KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
    else KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)

/** An outlined multi-line field on [TextFieldState], which keyboard image insertion requires. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposerField(
    state: TextFieldState,
    focus: FocusRequester,
    placeholder: String,
    isAgent: Boolean,
    onAttach: () -> Unit,
    attachEnabled: Boolean,
    modifier: Modifier,
    enabled: Boolean = true,
    autoFocus: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val colors = OutlinedTextFieldDefaults.colors()
    val shape = RoundedCornerShape(20.dp)
    BasicTextField(
        state = state,
        enabled = enabled,
        modifier = modifier,
        keyboardOptions = composerKeyboard(isAgent),
        textStyle = LocalTextStyle.current.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        interactionSource = interaction,
        decorator = { inner ->
            OutlinedTextFieldDefaults.DecorationBox(
                value = state.text.toString(),
                innerTextField = inner,
                enabled = enabled,
                singleLine = false,
                visualTransformation = VisualTransformation.None,
                interactionSource = interaction,
                placeholder = { Text(placeholder) },
                leadingIcon = {
                    IconButton(onClick = onAttach, enabled = attachEnabled) {
                        Icon(Icons.Outlined.AddPhotoAlternate, "Attach image")
                    }
                },
                colors = colors,
                container = {
                    OutlinedTextFieldDefaults.ContainerBox(enabled, false, interaction, colors, shape)
                },
            )
        },
    )
    // The bottom sheet composes its content separately. Request focus only
    // after this field's own composition has attached its focus target.
    LaunchedEffect(enabled, autoFocus) { if (enabled && autoFocus) focus.requestFocus() }
}

@Composable
internal fun AttachmentThumbnail(file: File, enabled: Boolean, onRemove: () -> Unit) {
    val px = with(LocalDensity.current) { THUMB_SIZE.roundToPx() }
    val bitmap by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { ImageAttachments.thumbnail(file, px)?.asImageBitmap() }
    }
    Box(Modifier.size(THUMB_SIZE)) {
        bitmap?.let {
            Image(
                it, contentDescription = "Attached image",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
            )
        } ?: Box(
            Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
                .clickable(enabled = enabled, role = Role.Button, onClick = onRemove)
                .padding(2.dp),
            contentAlignment = Alignment.TopEnd,
        ) {
            Box(
                Modifier.size(22.dp).background(MaterialTheme.colorScheme.inverseSurface, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Close, "Remove image", tint = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.size(14.dp))
            }
        }
    }
}

private const val MAX_IMAGES = 5
private const val READING = "Reading the agent's question…"
private val THUMB_SIZE = 64.dp

/**
 * The sheet is its own window, whose status- and navigation-bar icons Material sets once from the
 * system theme. Over the always-dark terminal in light mode that gave dark icons on a dark scrim:
 * make them follow the theme the sheet is drawn in instead.
 */
@Composable
private fun SheetSystemBarsFollowTheme() {
    val view = LocalView.current
    val lightBars = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    DisposableEffect(view, lightBars) {
        val window = view.dialogWindow()
        window?.let { WindowCompat.getInsetsController(it, it.decorView) }?.apply {
            isAppearanceLightStatusBars = lightBars
            isAppearanceLightNavigationBars = lightBars
        }
        onDispose {}
    }
}

/**
 * What a prompt asks, as read from the terminal's screen above its answers: the tool, the command
 * indented under it (in the mono face, as code), and the question. It can be shortened
 * (`PromptOptions.excerpt`), so only over the terminal that shows it whole, never from a space.
 */
@Composable
private fun TerminalPromptExcerpt(lines: List<String>, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        lines.forEach { line ->
            val indented = line.startsWith(" ")
            Text(
                line.trim(),
                style = if (indented) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                fontFamily = if (indented) Mono else null,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = if (indented) Modifier.padding(start = 8.dp) else Modifier,
            )
        }
    }
}
