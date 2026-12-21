package dev.herdroid.ui.components

import androidx.compose.runtime.DisposableEffect
import androidx.core.view.WindowCompat
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.heading
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import android.net.Uri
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.VisualTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.AssistChipDefaults
import dev.herdroid.ui.theme.Mono
import androidx.compose.ui.unit.dp
import dev.herdroid.herdr.AgentStatus

/**
 * A quick reply that is typed straight into the pane (raw terminal input). A [quiet] one, an answer
 * granting a standing permission, is shown with less weight than the others.
 */
data class QuickReply(val label: String, val input: String, val quiet: Boolean = false)

private val DefaultAnswers = listOf(QuickReply("1", "1"), QuickReply("2", "2"), QuickReply("3", "3"))

/** The prompt's own [answers], in the terminal bar's order, or 1/2/3 when they aren't known. */
fun agentAnswerReplies(answers: List<QuickReply> = emptyList()): List<QuickReply> = answers.ifEmpty { DefaultAnswers }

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

/** Everything the composer offers an agent: its [answers] first, then the keys. */
fun agentQuickReplies(answers: List<QuickReply> = emptyList()): List<QuickReply> =
    agentAnswerReplies(answers) + agentKeyReplies(answers)

// After [AgentKeyReplies]: top-level values initialize in order.
val AgentQuickReplies = agentQuickReplies()

val ShellQuickReplies = listOf(
    QuickReply("Ctrl‑C", "\u0003"),
    QuickReply("⏎ Enter", "\r"),
    QuickReply("↑ last", "\u001b[A"),
    QuickReply("clear", "clear\r"),
    QuickReply("q", "q"),
)

/**
 * The comfortable way to talk to an agent from a phone: a real multi-line text field with
 * autocorrect, swipe typing and voice input, sent as one prompt. Typing into a TUI
 * keystroke-by-keystroke is reserved for the terminal itself. Images can be attached from the
 * photo picker or inserted from the keyboard; see [ImageAttachments].
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ComposerSheet(
    title: String,
    agentStatus: AgentStatus?,
    isAgent: Boolean,
    onDismiss: () -> Unit,
    onQuickReply: (QuickReply) -> Unit,
    onSend: suspend (text: String, images: List<File>, uploads: AttachmentUploads) -> Result<Unit>,
    answers: List<QuickReply> = emptyList(),
    // What the [answers] answer, as the prompt shows it above them; see [PromptQuestion].
    question: List<String> = emptyList(),
    watchOnly: Boolean = false,
    canTakeControl: Boolean = true,
    onTakeControl: () -> Unit = {},
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<String?>(null) }
    val uploads = remember { AttachmentUploads() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !sending })
    val text = rememberTextFieldState()
    val images = remember { mutableStateListOf<File>() }
    var preparing by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { ImageAttachments.pruneStale(context) }
    }
    // Watching: keystrokes wouldn't reach the pane. A message to an agent goes through herdr instead.
    val shellWatching = watchOnly && !isAgent
    // The keyboard's content receiver is remembered once: it reads the current value through this.
    val attachBlocked by rememberUpdatedState(shellWatching)

    fun attach(uri: Uri): Boolean {
        if (sending || attachBlocked || images.size + preparing >= MAX_IMAGES) return false
        preparing++
        scope.launch {
            try { images += ImageAttachments.prepare(context, uri) }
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
            finally { preparing-- }
        }
        return true
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES)) { uris ->
        uris.take(MAX_IMAGES - images.size).forEach { attach(it) }
    }
    // Images committed by the keyboard (Gboard clipboard, screenshots, stickers) or pasted.
    val receiver = remember {
        ReceiveContentListener { content ->
            if (!content.hasMediaType(MediaType.Image)) return@ReceiveContentListener content
            content.consume { item -> item.uri?.let { attach(it) } ?: false }
        }
    }
    // Decided once, on open: a prompt answered or appearing later doesn't pop the keyboard up.
    val focusOnOpen = remember { !shellWatching && !(isAgent && answers.isNotEmpty()) }
    val canSend = (text.text.isNotBlank() || images.isNotEmpty()) && preparing == 0 && !sending && !shellWatching

    ModalBottomSheet(
        onDismissRequest = { if (!sending) onDismiss() },
        sheetState = sheetState,
        // Tall content (large text, the keyboard up) expands the sheet to the top of its edge-to-edge
        // window. Padded outside the surface, the sheet lays itself out in the window less the status
        // bar: its top edge and drag handle stay below it and its bottom still meets the keyboard.
        modifier = Modifier.statusBarsPadding(),
    ) {
        SnackbarHost(snackbar)
        SheetSystemBarsFollowTheme()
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
                fun replies(replies: List<QuickReply>, modifier: Modifier = Modifier) {
                    // Wrapped, never scrolled sideways: every answer (and "No, and tell Claude…") stays in
                    // view, its whole label wrapping (a chip is as wide as the sheet at most) before any ellipsis.
                    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        replies.forEach { reply ->
                            AssistChip(
                                enabled = !sending && !watchOnly,
                                onClick = { onQuickReply(reply) },
                                label = {
                                    Text(reply.label, maxLines = 4, overflow = TextOverflow.Ellipsis,
                                        fontWeight = if (reply.quiet) FontWeight.Normal else null,
                                        modifier = Modifier.padding(vertical = 4.dp))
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
                    Column(Modifier.semantics { isTraversalGroup = true }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // The sheet covers the prompt: what it asks comes with its answers.
                        if (answers.isNotEmpty() && question.isNotEmpty()) PromptQuestion(question)
                        replies(agentAnswerReplies(answers))
                    }
                    Column(Modifier.semantics { isTraversalGroup = true }) {
                        Text(
                            "Keys",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics { heading() },
                        )
                        replies(agentKeyReplies(answers))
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
                    Text(
                        "Quick keys send immediately to the pane.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (images.isNotEmpty() || preparing > 0) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(images, key = { it.path }) { file ->
                            AttachmentThumbnail(file, enabled = !sending, onRemove = { images -= file; file.delete() })
                        }
                        if (preparing > 0) item {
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
                        attachEnabled = !sending && !shellWatching && images.size + preparing < MAX_IMAGES,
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
                            if (sending) return@send
                            sending = true
                            sendError = null
                            val message = text.text.toString()
                            val attachments = images.toList()
                            scope.launch {
                                try {
                                    onSend(message, attachments, uploads).getOrThrow()
                                    withContext(Dispatchers.IO) { attachments.forEach { it.delete() } }
                                    text.clearText()
                                    images.clear()
                                    sending = false
                                    onDismiss()
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { sendError = e.message ?: "Couldn't send the message" }
                                finally { sending = false }
                            }
                        },
                    ) {
                        if (sending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.AutoMirrored.Outlined.Send, "Send")
                    }
                }
                sendError?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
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
    }
}

/** An outlined multi-line field on [TextFieldState], which keyboard image insertion requires. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposerField(
    state: TextFieldState,
    focus: FocusRequester,
    placeholder: String,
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
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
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
        val window = generateSequence(view.parent) { it.parent }
            .filterIsInstance<DialogWindowProvider>().firstOrNull()?.window
        window?.let { WindowCompat.getInsetsController(it, it.decorView) }?.apply {
            isAppearanceLightStatusBars = lightBars
            isAppearanceLightNavigationBars = lightBars
        }
        onDispose {}
    }
}

/**
 * What a prompt asks, as read from the screen above its answers: the tool, the command indented
 * under it (in the mono face, as code), and the question. Shown as drawn; never summarized.
 */
@Composable
internal fun PromptQuestion(lines: List<String>, modifier: Modifier = Modifier) {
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
