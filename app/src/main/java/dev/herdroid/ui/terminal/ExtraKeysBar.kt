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
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.herdroid.data.TerminalInputMode
import dev.herdroid.terminal.ModifierState
import dev.herdroid.terminal.SpecialKey
import dev.herdroid.ui.theme.Mono
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * The keys a phone keyboard lacks. Ctrl/Alt/Shift are sticky (tap = next key, double-tap = lock),
 * arrows auto-repeat while held, and the composer button opens the prompt sheet.
 *
 * esc, tab, the four arrows and Enter are always in view without scrolling, beside the pinned
 * keyboard and composer keys: on a screen narrower than nine 48 dp keys (432 dp) those nine share its
 * width, down to 40 dp each (360 dp), still 48 dp tall. The rest scroll after Enter.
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

    BoxWithConstraints(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
    val key = guaranteedKeyWidth(constraints.maxWidth, LocalDensity.current)
    Row(
        Modifier
            .fillMaxWidth()
            // The last cap's own 2dp half-gap keeps it off the edge; no room for more when the keys share the width.
            .padding(start = (maxWidth - key * GUARANTEED_KEYS).coerceIn(0.dp, 2.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val keys = rememberScrollState()
        val clear = with(LocalDensity.current) { (key * SCROLLING_GUARANTEED_KEYS).toPx() }
        Row(Modifier.weight(1f).scrollFade(keys, clear).horizontalScroll(keys)) {
            KeyButton("esc", "Escape", width = key, onTap = { buzz(); onSpecial(SpecialKey.ESCAPE) })
            KeyButton("tab", "Tab", width = key, onTap = { buzz(); onSpecial(SpecialKey.TAB) })
            // Arrows and Enter come right after esc and tab, all in view without scrolling.
            KeyButton("←", "Left arrow", width = key, repeat = true, onTap = { buzz(); onSpecial(SpecialKey.LEFT) })
            KeyButton("↓", "Down arrow", width = key, repeat = true, onTap = { buzz(); onSpecial(SpecialKey.DOWN) })
            KeyButton("↑", "Up arrow", width = key, repeat = true, onTap = { buzz(); onSpecial(SpecialKey.UP) })
            KeyButton("→", "Right arrow", width = key, repeat = true, onTap = { buzz(); onSpecial(SpecialKey.RIGHT) })
            KeyButton("⏎", "Enter", width = key, onTap = { buzz(); onSpecial(SpecialKey.ENTER) })
            ModifierKey("ctrl", "Control", ctrl, ctrlLocked,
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
            ModifierKey("shift", "Shift", shift, shiftLocked,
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
            ModifierKey("alt", "Alt", alt, altLocked,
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
            KeyButton("^C", "Control C", onTap = { buzz(); onText("\u0003") })
            listOf("/" to "Slash", "|" to "Pipe", "-" to "Hyphen", "~" to "Tilde",
                "_" to "Underscore", ":" to "Colon").forEach { (symbol, description) ->
                KeyButton(symbol, description, onTap = { buzz(); onText(symbol) })
            }
            KeyButton("home", "Home", onTap = { buzz(); onSpecial(SpecialKey.HOME) })
            KeyButton("end", "End", onTap = { buzz(); onSpecial(SpecialKey.END) })
            KeyButton("pgup", "Page up", repeat = true, onTap = { buzz(); onSpecial(SpecialKey.PAGE_UP) })
            KeyButton("pgdn", "Page down", repeat = true, onTap = { buzz(); onSpecial(SpecialKey.PAGE_DOWN) })
            IconKey(Icons.Outlined.ContentPaste, "Paste", onTap = { buzz(); onPaste() })
            // Set once and rarely changed, so it scrolls: the fixed tail stays two keys wide and the
            // row shows esc, tab and all four arrows on a phone. Images attach from the composer.
            InputModeTooltip { InputModeKey(inputMode) { next ->
                buzz()
                onInputModeChange(next)
            } }
        }
        IconKey(Icons.Outlined.Keyboard, "Toggle keyboard", width = key, onTap = onToggleKeyboard)
        IconKey(
            Icons.AutoMirrored.Outlined.Chat,
            "Compose prompt",
            width = key,
            highlighted = composerHighlighted,
            onTap = { buzz(); onComposer() },
        )
    }
    }
}

/** esc, tab, four arrows and Enter: the keys in view without scrolling. */
private const val SCROLLING_GUARANTEED_KEYS = 7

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
private fun glyphStyle(label: String, room: Dp): TextStyle {
    val base = MaterialTheme.typography.labelLarge.copy(fontFamily = Mono)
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
    // A fixed touch box width (always-visible keys), or null for at least 48 dp.
    width: Dp? = null,
    repeat: Boolean = false,
    onTap: () -> Unit,
) {
    val currentOnTap by rememberUpdatedState(onTap)
    var pressed by remember { mutableStateOf(false) }
    if (repeat && pressed) {
        LaunchedEffect(Unit) {
            delay(380)
            while (isActive) {
                currentOnTap()
                delay(55)
            }
        }
    }
    Box(
        Modifier
            .keySize(width)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = description
                onClick { currentOnTap(); true }
            }
            .pointerInput(repeat) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        currentOnTap()
                        tryAwaitRelease()
                        pressed = false
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val colors = MaterialTheme.colorScheme
        val background = if (pressed) colors.primaryContainer else colors.surfaceContainerHighest
        if (width == null) KeyCap(background, minWidth = 44.dp) {
            Text(label, Modifier.padding(horizontal = 7.dp), fontFamily = Mono, style = MaterialTheme.typography.labelLarge)
        } else KeyCap(background, minWidth = width - KeyCapInset * 2) {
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
                onClick { currentOnTap(); true }
                if (!locked) customActions = listOf(CustomAccessibilityAction("Lock modifier") {
                    currentOnDoubleTap()
                    true
                })
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = { currentOnTap() }, onDoubleTap = { currentOnDoubleTap() })
            },
        contentAlignment = Alignment.Center,
    ) {
        val background = when {
            locked -> colors.primary
            active -> colors.primaryContainer
            else -> colors.surfaceContainerHighest
        }
        KeyCap(background, minWidth = 46.dp) {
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
private fun IconKey(icon: ImageVector, description: String, width: Dp? = null, highlighted: Boolean = false, onTap: () -> Unit) {
    val currentOnTap by rememberUpdatedState(onTap)
    Box(
        Modifier
            .keySize(width)
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { currentOnTap(); true }
            }
            .pointerInput(Unit) { detectTapGestures(onTap = { currentOnTap() }) },
        contentAlignment = Alignment.Center,
    ) {
        val colors = MaterialTheme.colorScheme
        KeyCap(if (highlighted) colors.tertiaryContainer else colors.surfaceContainerHighest,
            minWidth = width?.let { it - KeyCapInset * 2 } ?: 44.dp) {
            Icon(icon, null, tint = if (highlighted) colors.onTertiaryContainer else colors.onSurface)
        }
    }
}

/** A key's whole touch box: [width] exactly, or at least 48 dp, and at least 48 dp tall. */
private fun Modifier.keySize(width: Dp?): Modifier =
    if (width == null) sizeIn(minWidth = 48.dp, minHeight = 48.dp) else width(width).heightIn(min = 48.dp)

/** Each adjacent touch box owns half the visible gap between caps. */
private val KeyCapInset = 2.dp

@Composable
private fun KeyCap(background: Color, minWidth: Dp, content: @Composable () -> Unit) {
    Box(
        // Inset inside the touch box, which stays whole.
        Modifier.padding(horizontal = KeyCapInset)
            .sizeIn(minWidth = minWidth, minHeight = 38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) { content() }
}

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
