package dev.herdroid.ui.terminal

import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.herdroid.data.BuiltInKey
import dev.herdroid.data.OwnKey
import dev.herdroid.data.TerminalInputMode
import dev.herdroid.data.TerminalKey
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.herdroid.data.repeatsWhileHeld
import dev.herdroid.terminal.ModifierState
import dev.herdroid.terminal.SpecialKey
import dev.herdroid.ui.theme.Mono
import kotlinx.coroutines.delay

/**
 * The keys a phone keyboard lacks. Ctrl/Alt/Shift are sticky (tap = next key, double-tap = lock),
 * arrows auto-repeat while held, and the composer button opens the prompt sheet.
 *
 * The first seven of [keys] (at first esc, tab, the four arrows and Enter) are always in view without scrolling, beside the pinned
 * keyboard and composer keys: on a screen narrower than nine 48 dp keys (432 dp) those nine share its
 * width, down to 40 dp each (360 dp), still 48 dp tall. The rest scroll after them.
 *
 * Without [inputEnabled] (watching a pane, or one that isn't live) the keys that write to it are disabled,
 * which also ends a held key's repeats and lets go of Ctrl, Alt and Shift; the row still scrolls and the
 * composer still opens. While the pane is only [opening], the keys that were on keep their look for
 * [OPENING_LOOK_MS]: otherwise the bar would blink at every pane switch. [keyboardEnabled] is the keyboard
 * toggle's own state.
 */
@Composable
fun ExtraKeysBar(
    modifiers: ModifierState,
    haptics: Boolean,
    onSpecial: (SpecialKey) -> Boolean,
    onText: (String) -> Unit,
    onPaste: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onComposer: () -> Unit,
    composerHighlighted: Boolean,
    inputMode: TerminalInputMode,
    onInputModeChange: (TerminalInputMode) -> Unit,
    modifier: Modifier = Modifier,
    onModifier: () -> Unit = {},
    inputEnabled: Boolean = true,
    keyboardEnabled: Boolean = true,
    opening: Boolean = false,
    keys: List<TerminalKey> = BuiltInKey.entries,
    /** An [OwnKey]'s press, with the modifiers that were on. False: it didn't go out, so a held key stops. */
    onOwn: (String) -> Boolean = { false },
    /** Null: the row has no way to where its keys are chosen. */
    onEditKeys: (() -> Unit)? = null,
    /** Only shows the keys, as they look in a live pane: they do nothing. */
    preview: Boolean = false,
) {
    LaunchedEffect(modifiers, inputEnabled) { if (!inputEnabled) modifiers.release() }
    var lookedOn by remember { mutableStateOf(true) }
    LaunchedEffect(inputEnabled, opening) {
        if (!inputEnabled && opening && lookedOn) delay(OPENING_LOOK_MS)
        lookedOn = inputEnabled
    }
    var ctrl by remember(modifiers) { mutableStateOf(modifiers.ctrl) }
    var alt by remember(modifiers) { mutableStateOf(modifiers.alt) }
    var shift by remember(modifiers) { mutableStateOf(modifiers.shift) }
    var ctrlLocked by remember(modifiers) { mutableStateOf(modifiers.ctrlLocked) }
    var altLocked by remember(modifiers) { mutableStateOf(modifiers.altLocked) }
    var shiftLocked by remember(modifiers) { mutableStateOf(modifiers.shiftLocked) }
    DisposableEffect(modifiers) {
        val update = {
            ctrl = modifiers.ctrl; alt = modifiers.alt; shift = modifiers.shift
            ctrlLocked = modifiers.ctrlLocked; altLocked = modifiers.altLocked
            shiftLocked = modifiers.shiftLocked
        }
        modifiers.onChange = update
        update()
        onDispose { if (modifiers.onChange === update) modifiers.onChange = null }
    }
    val haptic = LocalHapticFeedback.current
    fun buzz() { if (haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }

    CompositionLocalProvider(LocalKeepsLook provides (preview || !inputEnabled && opening && lookedOn)) {
    BoxWithConstraints(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
    val share = guaranteedKeyWidth(constraints.maxWidth, LocalDensity.current)
    Row(
        Modifier
            .fillMaxWidth()
            // The last cap's own 2dp half-gap keeps it off the edge; no room for more when the keys share the width.
            .padding(start = (maxWidth - share * GUARANTEED_KEYS).coerceIn(0.dp, 2.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val scroll = rememberScrollState()
        val clear = with(LocalDensity.current) { (share * minOf(keys.size, SCROLLING_GUARANTEED_KEYS)).toPx() }
        Row(Modifier.weight(1f).scrollFade(scroll, clear).horizontalScroll(scroll)) {
            keys.forEachIndexed { place, item -> key(item.id) {
                // The first ones share the width, whichever they are.
                val width = share.takeIf { place < SCROLLING_GUARANTEED_KEYS }
                when (item) {
                    BuiltInKey.PASTE -> IconKey(Icons.Outlined.ContentPaste, item.spoken, width = width, enabled = inputEnabled, onTap = { buzz(); onPaste() })
                    BuiltInKey.CTRL -> ModifierKey(item.label, item.spoken, ctrl, ctrlLocked, inputEnabled, width,
                        onTap = {
                            buzz(); onModifier()
                            modifiers.ctrl = !modifiers.ctrl
                            modifiers.ctrlLocked = false
                            modifiers.onChange?.invoke()
                        },
                        onDoubleTap = {
                            buzz(); onModifier()
                            modifiers.ctrl = true
                            modifiers.ctrlLocked = true
                            modifiers.onChange?.invoke()
                        },
                    )
                    BuiltInKey.SHIFT -> ModifierKey(item.label, item.spoken, shift, shiftLocked, inputEnabled, width,
                        onTap = {
                            buzz(); onModifier()
                            modifiers.shift = !modifiers.shift
                            modifiers.shiftLocked = false
                            modifiers.onChange?.invoke()
                        },
                        onDoubleTap = {
                            buzz(); onModifier()
                            modifiers.shift = true
                            modifiers.shiftLocked = true
                            modifiers.onChange?.invoke()
                        },
                    )
                    BuiltInKey.ALT -> ModifierKey(item.label, item.spoken, alt, altLocked, inputEnabled, width,
                        onTap = {
                            buzz(); onModifier()
                            modifiers.alt = !modifiers.alt
                            modifiers.altLocked = false
                            modifiers.onChange?.invoke()
                        },
                        onDoubleTap = {
                            buzz(); onModifier()
                            modifiers.alt = true
                            modifiers.altLocked = true
                            modifiers.onChange?.invoke()
                        },
                    )
                    // Images attach from the composer.
                    BuiltInKey.INPUT_MODE -> InputModeTooltip { InputModeKey(inputMode, width) { next ->
                        buzz()
                        onInputModeChange(next)
                    } }
                    is OwnKey -> KeyButton(item.label, item.spoken, width = width, repeat = item.press.repeats, enabled = inputEnabled, onPress = {
                        buzz()
                        val (withCtrl, withAlt, withShift) = modifiers.consume()
                        onOwn(item.press.encoded(withCtrl, withAlt, withShift))
                    })
                    is BuiltInKey -> {
                        val special = item.special
                        KeyButton(item.label, item.spoken, width = width, repeat = special != null && repeatsWhileHeld(special), enabled = inputEnabled,
                            onPress = {
                                buzz()
                                if (special != null) onSpecial(special) else { item.text?.let(onText); true }
                            })
                    }
                }
            } }
            if (onEditKeys != null) IconKey(Icons.Outlined.Edit, "Edit keys", onTap = { buzz(); onEditKeys() })
        }
        IconKey(Icons.Outlined.Keyboard, "Toggle keyboard", width = share, enabled = keyboardEnabled, onTap = onToggleKeyboard)
        IconKey(
            Icons.AutoMirrored.Outlined.Chat,
            "Compose prompt",
            width = share,
            highlighted = composerHighlighted,
            onTap = { buzz(); onComposer() },
        )
    }
    }
    }
}

/** So that none of them applies by surprise to the first key once the pane takes keys again. */
private fun ModifierState.release() {
    ctrl = false; alt = false; shift = false
    ctrlLocked = false; altLocked = false; shiftLocked = false
    onChange?.invoke()
}

/** Whether disabled keys don't show it yet. */
private val LocalKeepsLook = compositionLocalOf { false }

/** Longer than a pane takes to open on an ordinary connection. */
internal const val OPENING_LOOK_MS = 600L

/** At first esc, tab, four arrows and Enter: the keys in view without scrolling. */
internal const val SCROLLING_GUARANTEED_KEYS = 7

/** Those and the pinned keyboard and composer keys. */
internal const val GUARANTEED_KEYS = SCROLLING_GUARANTEED_KEYS + 2

/**
 * How wide each always-visible key's touch box is on a bar [widthPx] wide: 48 dp, or a ninth of the
 * width when that is less (in whole pixels, so nine never overflow it), down to 40 dp. Deliberately
 * below the 48 dp guideline in width only, and only under 432 dp, so Enter and the arrows need no
 * scroll; the height stays 48 dp.
 */
internal fun guaranteedKeyWidth(widthPx: Int, density: Density): Dp =
    with(density) { (widthPx / GUARANTEED_KEYS).toDp() }.coerceIn(MinGuaranteedKeyWidth, 48.dp)

internal val MinGuaranteedKeyWidth = 40.dp

/**
 * labelLarge in the mono face, sized for a glyph key [room] wide: it follows the font scale while the
 * label fits, otherwise stays at its own unscaled size (smaller still only if even that wouldn't fit).
 * These are glyphs, never ellipsized or clipped.
 */
@Composable
private fun glyphStyle(label: String, room: Dp, base: TextStyle = MaterialTheme.typography.labelLarge.copy(fontFamily = Mono)): TextStyle {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(label, room, base, density) {
        val roomPx = with(density) { room.toPx() }
        fun width(style: TextStyle) = measurer.measure(label, style, maxLines = 1, softWrap = false).size.width
        if (width(base) <= roomPx) return@remember base
        val scale = density.fontScale.coerceAtLeast(1f)
        val own = base.copy(fontSize = base.fontSize / scale, lineHeight = base.lineHeight / scale)
        val ownWidth = width(own)
        if (ownWidth <= roomPx) own
        else own.copy(fontSize = own.fontSize * (roomPx / ownWidth), lineHeight = own.lineHeight * (roomPx / ownWidth))
    }
}

@Composable
private fun InputModeKey(mode: TerminalInputMode, width: Dp?, onSelect: (TerminalInputMode) -> Unit) {
    val command = mode == TerminalInputMode.COMMAND
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .keySize(width)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = if (command) "Use prose mode in this pane" else "Use command mode in this pane") {
                onSelect(if (command) TerminalInputMode.PROSE else TerminalInputMode.COMMAND)
            }
            .semantics {
                contentDescription = "Terminal input mode"
                stateDescription = if (command) "Command" else "Prose"
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.padding(horizontal = KeyCapInset).heightIn(min = 38.dp).widthIn(min = width?.let { it - KeyCapInset * 2 } ?: 44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (command) colors.primaryContainer else colors.surfaceContainerHighest)
                .padding(horizontal = if (width == null) 5.dp else 1.dp),
            contentAlignment = Alignment.Center,
        ) {
            val label = if (command) "Cmd" else "Prose"
            Text(
                label,
                Modifier.clearAndSetSemantics { },
                color = if (command) colors.onPrimaryContainer else colors.onSurface,
                maxLines = 1,
                softWrap = false,
                style = MaterialTheme.typography.labelMedium.let { if (width == null) it else glyphStyle(label, width - KeyCapInset * 2 - 2.dp, it) },
            )
        }
    }
}

@Composable
private fun KeyButton(
    label: String,
    description: String = label,
    // A fixed touch box width (always-visible keys), or null for at least 48 dp.
    width: Dp? = null,
    repeat: Boolean = false,
    enabled: Boolean = true,
    onTap: () -> Unit = {},
    /** [onTap], telling whether a held key goes on. */
    onPress: () -> Boolean = { onTap(); true },
) {
    val currentOnPress by rememberUpdatedState(onPress)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .keySize(width)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = description
                if (enabled) onClick { currentOnPress(); true } else disabled()
            }
            .then(
                if (enabled) Modifier.pointerInput(repeat) {
                    detectKeyGestures(repeat, onPressed = { pressed = it }, onTap = { currentOnPress() },
                        // Not once the app or another screen came over the row, whose finger may still be down.
                        mayGoOn = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) })
                } else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val colors = MaterialTheme.colorScheme
        val background = if (pressed) colors.primaryContainer else colors.surfaceContainerHighest
        if (width == null) KeyCap(background, minWidth = 44.dp, enabled) {
            Text(label, Modifier.padding(horizontal = 7.dp), fontFamily = Mono, style = MaterialTheme.typography.labelLarge)
        } else KeyCap(background, minWidth = width - KeyCapInset * 2, enabled) {
            val padding = 2.dp
            Text(label, Modifier.padding(horizontal = padding), maxLines = 1, softWrap = false,
                style = glyphStyle(label, width - KeyCapInset * 2 - padding * 2))
        }
    }
}

@Composable
private fun ModifierKey(
    label: String,
    spokenName: String,
    active: Boolean,
    locked: Boolean,
    enabled: Boolean,
    width: Dp?,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDoubleTap by rememberUpdatedState(onDoubleTap)
    Box(
        Modifier
            .keySize(width)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = spokenName
                stateDescription = when {
                    locked -> "Locked"
                    active -> "On for next key"
                    else -> "Off"
                }
                if (enabled) onClick { currentOnTap(); true } else disabled()
                if (enabled && !locked) customActions = listOf(CustomAccessibilityAction("Lock modifier") {
                    currentOnDoubleTap()
                    true
                })
            }
            .then(
                if (enabled) Modifier.pointerInput(Unit) {
                    detectKeyGestures(onTap = { currentOnTap(); true }, onDoubleTap = { currentOnDoubleTap() })
                } else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val background = when {
            locked -> colors.primary
            active -> colors.primaryContainer
            else -> colors.surfaceContainerHighest
        }
        val padding = if (width == null) 7.dp else 2.dp
        KeyCap(background, minWidth = width?.let { it - KeyCapInset * 2 } ?: 46.dp, enabled) {
            Text(
                label,
                modifier = Modifier.padding(horizontal = padding),
                maxLines = 1,
                softWrap = false,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    locked -> colors.onPrimary
                    active -> colors.onPrimaryContainer
                    else -> colors.onSurface
                },
                style = if (width == null) MaterialTheme.typography.labelLarge.copy(fontFamily = Mono)
                else glyphStyle(label, width - KeyCapInset * 2 - padding * 2),
            )
        }
    }
}

@Composable
private fun IconKey(
    icon: ImageVector,
    description: String,
    width: Dp? = null,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    onTap: () -> Unit,
) {
    val currentOnTap by rememberUpdatedState(onTap)
    Box(
        Modifier
            .keySize(width)
            .semantics {
                role = Role.Button
                contentDescription = description
                if (enabled) onClick { currentOnTap(); true } else disabled()
            }
            .then(
                if (enabled) Modifier.pointerInput(Unit) { detectKeyGestures(onTap = { currentOnTap(); true }) }
                else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val colors = MaterialTheme.colorScheme
        KeyCap(if (highlighted) colors.tertiaryContainer else colors.surfaceContainerHighest,
            minWidth = width?.let { it - KeyCapInset * 2 } ?: 44.dp, enabled) {
            Icon(icon, null, tint = if (highlighted) colors.onTertiaryContainer else colors.onSurface)
        }
    }
}

/** A key's whole touch box: [width] exactly, or at least 48 dp, and 48 dp tall whatever its name draws: the row's height is the pane's. */
private fun Modifier.keySize(width: Dp?): Modifier =
    (if (width == null) widthIn(min = 48.dp) else width(width)).height(48.dp)

/** Each adjacent touch box owns half the visible gap between caps. */
private val KeyCapInset = 2.dp

@Composable
private fun KeyCap(background: Color, minWidth: Dp, enabled: Boolean, content: @Composable () -> Unit) {
    Box(
        // Inset inside the touch box, which stays whole.
        Modifier.padding(horizontal = KeyCapInset)
            .sizeIn(minWidth = minWidth, minHeight = 38.dp)
            .alpha(if (enabled || LocalKeepsLook.current) 1f else DISABLED_ALPHA)
            .clip(RoundedCornerShape(10.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * A key acts when the finger lifts, so a scroll that starts on it sends nothing. With [repeat], a
 * held key acts after [REPEAT_DELAY_MS] and then every [REPEAT_INTERVAL_MS], and its release adds
 * nothing. Once [onTap] tells that it didn't act, the hold is over. The first tap of a double tap acts at once, without waiting for a second: [onDoubleTap]
 * replaces only the second tap.
 */
private suspend fun PointerInputScope.detectKeyGestures(
    repeat: Boolean = false,
    onPressed: (Boolean) -> Unit = {},
    onTap: () -> Boolean,
    onDoubleTap: (() -> Unit)? = null,
    mayGoOn: () -> Boolean = { true },
) {
    var lastTapUp: Long? = null
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        var repeated = false
        var goesOn = true
        var up: PointerInputChange? = null
        onPressed(true)
        try {
            var waiting = true
            while (waiting) {
                try {
                    up = if (repeat && goesOn) {
                        withTimeout(if (repeated) REPEAT_INTERVAL_MS else REPEAT_DELAY_MS) { awaitRelease(down.id) }
                    } else awaitRelease(down.id)
                    waiting = false
                } catch (_: PointerEventTimeoutCancellationException) {
                    repeated = true
                    goesOn = mayGoOn() && onTap()
                }
            }
        } finally {
            onPressed(false)
        }
        up?.consume()
        val previousUp = lastTapUp
        lastTapUp = null
        val release = up
        when {
            release == null || repeated -> Unit
            onDoubleTap != null && previousUp != null &&
                down.uptimeMillis - previousUp < viewConfiguration.doubleTapTimeoutMillis -> onDoubleTap()
            else -> {
                lastTapUp = release.uptimeMillis
                onTap()
            }
        }
    }
}

/**
 * The release of [pointer], or null once the scrolling row takes the drag or the finger is well off
 * the key. A tap may slip over the key's edge by up to the touch slop, the most the row lets pass: it
 * still belongs to the key it started on, however narrow, and the key beside it never sees it.
 */
private suspend fun AwaitPointerEventScope.awaitRelease(pointer: PointerId): PointerInputChange? {
    val slop = Size(viewConfiguration.touchSlop, viewConfiguration.touchSlop)
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == pointer }
        if (change == null || change.isConsumed) return null
        if (change.changedToUp()) return change
        if (change.isOutOfBounds(size, slop)) return null
        // The row handles the same event after its keys: see whether it took it.
        val taken = awaitPointerEvent(PointerEventPass.Final).changes.any { it.id == pointer && it.isConsumed }
        if (taken) return null
    }
}

private const val REPEAT_DELAY_MS = 380L
private const val REPEAT_INTERVAL_MS = 55L
private const val DISABLED_ALPHA = 0.38f

/**
 * Fades the row's ends where more keys are scrolled out of view, so a row cut at a key's edge
 * reads as one that scrolls. The end fade never covers the first [clear] px of the row (the
 * always-visible keys, Enter last) while they are in view: it only fades what follows them.
 */
private fun Modifier.scrollFade(state: ScrollState, clear: Float = 0f): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val edge = ScrollFadeWidth.toPx()
        val from = maxOf(size.width - edge, clear - state.value)
        if (state.canScrollForward && from < size.width) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = from, endX = size.width),
                topLeft = Offset(from, 0f), size = Size(size.width - from, size.height), blendMode = BlendMode.DstIn,
            )
        }
        if (state.canScrollBackward) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = edge),
                size = Size(edge, size.height), blendMode = BlendMode.DstIn,
            )
        }
    }

private val ScrollFadeWidth = 28.dp

/** What the input mode key changes, in a line for its toggle and a tooltip on long press. */
internal object InputModeCopy {
    /** The long-press tooltip: what both modes do. */
    const val TOOLTIP = "Changes only your keyboard's layout, in this pane, until the app restarts. " +
        "Cmd: its layout for web addresses, handy for commands and paths. Prose: its normal layout, " +
        "for writing and dictation. Keys reach the pane the same way in both. " +
        "Settings chooses the mode panes start in."

    /** Said on switching to [mode]. */
    fun switched(mode: TerminalInputMode) = when (mode) {
        TerminalInputMode.COMMAND -> "Cmd in this pane until the app restarts: keyboard layout for commands and paths"
        TerminalInputMode.PROSE -> "Prose in this pane until the app restarts: normal keyboard layout, for writing and dictation"
    }
}

/** A long press on the input mode key explains it; a tap still switches the mode. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InputModeTooltip(content: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(InputModeCopy.TOOLTIP) } },
        state = rememberTooltipState(),
        content = content,
    )
}
