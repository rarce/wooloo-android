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
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import dev.herdroid.data.TerminalInputMode
import dev.herdroid.terminal.ModifierState
import dev.herdroid.terminal.SpecialKey
import dev.herdroid.ui.theme.Mono

/**
 * The keys a phone keyboard lacks. Ctrl/Alt/Shift are sticky (tap = next key, double-tap = lock),
 * arrows auto-repeat while held, and the composer button opens the prompt sheet.
 *
 * Without [inputEnabled] (watching a pane) the keys that write to it are disabled; the row still
 * scrolls and the composer still opens. [keyboardEnabled] is the keyboard toggle's own state.
 */
@Composable
fun ExtraKeysBar(
    modifiers: ModifierState,
    haptics: Boolean,
    onSpecial: (SpecialKey) -> Unit,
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
) {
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

    Row(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            // The last cap's own 2dp half-gap keeps it off the edge.
            .padding(start = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val keys = rememberScrollState()
        Row(Modifier.weight(1f).scrollFade(keys).horizontalScroll(keys)) {
            KeyButton("esc", "Escape", enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.ESCAPE) })
            KeyButton("tab", "Tab", enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.TAB) })
            // Arrows and Enter come right after esc and tab: the arrows fit without scrolling on a phone.
            KeyButton("←", "Left arrow", repeat = true, enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.LEFT) })
            KeyButton("↓", "Down arrow", repeat = true, enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.DOWN) })
            KeyButton("↑", "Up arrow", repeat = true, enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.UP) })
            KeyButton("→", "Right arrow", repeat = true, enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.RIGHT) })
            KeyButton("⏎", "Enter", enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.ENTER) })
            // Interrupt and paste are used far more than the modifiers and symbols after them.
            KeyButton("^C", "Control C", enabled = inputEnabled, onTap = { buzz(); onText("\u0003") })
            IconKey(Icons.Outlined.ContentPaste, "Paste", enabled = inputEnabled, onTap = { buzz(); onPaste() })
            ModifierKey("ctrl", "Control", ctrl, ctrlLocked, inputEnabled,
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
            ModifierKey("shift", "Shift", shift, shiftLocked, inputEnabled,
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
            ModifierKey("alt", "Alt", alt, altLocked, inputEnabled,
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
            listOf("/" to "Slash", "|" to "Pipe", "-" to "Hyphen", "~" to "Tilde",
                "_" to "Underscore", ":" to "Colon").forEach { (symbol, description) ->
                KeyButton(symbol, description, enabled = inputEnabled, onTap = { buzz(); onText(symbol) })
            }
            KeyButton("home", "Home", enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.HOME) })
            KeyButton("end", "End", enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.END) })
            KeyButton("pgup", "Page up", repeat = true, enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.PAGE_UP) })
            KeyButton("pgdn", "Page down", repeat = true, enabled = inputEnabled, onTap = { buzz(); onSpecial(SpecialKey.PAGE_DOWN) })
            // Set once and rarely changed, so it scrolls: the fixed tail stays two keys wide and the
            // row shows esc, tab and all four arrows on a phone. Images attach from the composer.
            InputModeTooltip { InputModeKey(inputMode) { next ->
                buzz()
                onInputModeChange(next)
            } }
        }
        IconKey(Icons.Outlined.Keyboard, "Toggle keyboard", enabled = keyboardEnabled, onTap = onToggleKeyboard)
        IconKey(
            Icons.AutoMirrored.Outlined.Chat,
            "Compose prompt",
            highlighted = composerHighlighted,
            onTap = { buzz(); onComposer() },
        )
    }
}

@Composable
private fun InputModeKey(mode: TerminalInputMode, onSelect: (TerminalInputMode) -> Unit) {
    val command = mode == TerminalInputMode.COMMAND
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = if (command) "Use prose mode" else "Use command mode") {
                onSelect(if (command) TerminalInputMode.PROSE else TerminalInputMode.COMMAND)
            }
            .semantics {
                contentDescription = "Terminal input mode"
                stateDescription = if (command) "Command" else "Prose"
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.padding(horizontal = 2.dp).heightIn(min = 38.dp).widthIn(min = 44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (command) colors.primaryContainer else colors.surfaceContainerHighest)
                .padding(horizontal = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (command) "Cmd" else "Prose",
                Modifier.clearAndSetSemantics { },
                color = if (command) colors.onPrimaryContainer else colors.onSurface,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun KeyButton(
    label: String,
    description: String = label,
    repeat: Boolean = false,
    enabled: Boolean = true,
    onTap: () -> Unit,
) {
    val currentOnTap by rememberUpdatedState(onTap)
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = description
                if (enabled) onClick { currentOnTap(); true } else disabled()
            }
            .then(
                if (enabled) Modifier.pointerInput(repeat) {
                    detectKeyGestures(repeat, onPressed = { pressed = it }, onTap = { currentOnTap() })
                } else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val colors = MaterialTheme.colorScheme
        KeyCap(if (pressed) colors.primaryContainer else colors.surfaceContainerHighest, minWidth = 44.dp, enabled) {
            Text(label, Modifier.padding(horizontal = 7.dp), fontFamily = Mono, style = MaterialTheme.typography.labelLarge)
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
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDoubleTap by rememberUpdatedState(onDoubleTap)
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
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
                    detectKeyGestures(onTap = { currentOnTap() }, onDoubleTap = { currentOnDoubleTap() })
                } else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val background = when {
            locked -> colors.primary
            active -> colors.primaryContainer
            else -> colors.surfaceContainerHighest
        }
        KeyCap(background, minWidth = 46.dp, enabled) {
            Text(
                label,
                modifier = Modifier.padding(horizontal = 7.dp),
                fontFamily = Mono,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    locked -> colors.onPrimary
                    active -> colors.onPrimaryContainer
                    else -> colors.onSurface
                },
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun IconKey(
    icon: ImageVector,
    description: String,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    onTap: () -> Unit,
) {
    val currentOnTap by rememberUpdatedState(onTap)
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics {
                role = Role.Button
                contentDescription = description
                if (enabled) onClick { currentOnTap(); true } else disabled()
            }
            .then(
                if (enabled) Modifier.pointerInput(Unit) { detectKeyGestures(onTap = { currentOnTap() }) }
                else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val colors = MaterialTheme.colorScheme
        KeyCap(if (highlighted) colors.tertiaryContainer else colors.surfaceContainerHighest, minWidth = 44.dp, enabled) {
            Icon(icon, null, tint = if (highlighted) colors.onTertiaryContainer else colors.onSurface)
        }
    }
}

@Composable
private fun KeyCap(background: Color, minWidth: Dp, enabled: Boolean, content: @Composable () -> Unit) {
    Box(
        // Each adjacent touch box owns half the visible gap.
        Modifier.padding(horizontal = 2.dp)
            .sizeIn(minWidth = minWidth, minHeight = 38.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .clip(RoundedCornerShape(10.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * A key acts when the finger lifts, so a scroll that starts on it sends nothing. With [repeat], a
 * held key acts after [REPEAT_DELAY_MS] and then every [REPEAT_INTERVAL_MS], and its release adds
 * nothing. The first tap of a double tap acts at once, without waiting for a second: [onDoubleTap]
 * replaces only the second tap.
 */
private suspend fun PointerInputScope.detectKeyGestures(
    repeat: Boolean = false,
    onPressed: (Boolean) -> Unit = {},
    onTap: () -> Unit,
    onDoubleTap: (() -> Unit)? = null,
) {
    var lastTapUp: Long? = null
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        var repeated = false
        var up: PointerInputChange? = null
        onPressed(true)
        try {
            var waiting = true
            while (waiting) {
                try {
                    up = if (repeat) {
                        withTimeout(if (repeated) REPEAT_INTERVAL_MS else REPEAT_DELAY_MS) { awaitRelease(down.id) }
                    } else awaitRelease(down.id)
                    waiting = false
                } catch (_: PointerEventTimeoutCancellationException) {
                    repeated = true
                    onTap()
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
 * the key. A tap may slip over the key's edge by up to the touch slop, the most the row lets pass.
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
 * reads as one that scrolls.
 */
private fun Modifier.scrollFade(state: ScrollState): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val edge = ScrollFadeWidth.toPx()
        if (state.canScrollForward) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - edge, endX = size.width),
                topLeft = Offset(size.width - edge, 0f), size = Size(edge, size.height), blendMode = BlendMode.DstIn,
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
    const val TOOLTIP = "Changes only your keyboard's layout. Cmd: its layout for web addresses, " +
        "handy for commands and paths. Prose: its normal layout, for writing and dictation. " +
        "Keys reach the pane the same way in both."

    /** Said on switching to [mode]. */
    fun switched(mode: TerminalInputMode) = when (mode) {
        TerminalInputMode.COMMAND -> "Cmd: keyboard layout for commands and paths"
        TerminalInputMode.PROSE -> "Prose: normal keyboard layout, for writing and dictation"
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
