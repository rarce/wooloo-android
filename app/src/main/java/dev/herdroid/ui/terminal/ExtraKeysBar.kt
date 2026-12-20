package dev.herdroid.ui.terminal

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.AddPhotoAlternate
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
    onAttachImage: () -> Unit = onComposer,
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
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            KeyButton("esc", "Escape", onTap = { buzz(); onSpecial(SpecialKey.ESCAPE) })
            KeyButton("tab", "Tab", onTap = { buzz(); onSpecial(SpecialKey.TAB) })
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
            KeyButton("←", "Left arrow", repeat = true, onTap = { buzz(); onSpecial(SpecialKey.LEFT) })
            KeyButton("↓", "Down arrow", repeat = true, onTap = { buzz(); onSpecial(SpecialKey.DOWN) })
            KeyButton("↑", "Up arrow", repeat = true, onTap = { buzz(); onSpecial(SpecialKey.UP) })
            KeyButton("→", "Right arrow", repeat = true, onTap = { buzz(); onSpecial(SpecialKey.RIGHT) })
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
            KeyButton("⏎", "Enter", onTap = { buzz(); onSpecial(SpecialKey.ENTER) })
            listOf("/" to "Slash", "|" to "Pipe", "-" to "Hyphen", "~" to "Tilde",
                "_" to "Underscore", ":" to "Colon").forEach { (symbol, description) ->
                KeyButton(symbol, description, onTap = { buzz(); onText(symbol) })
            }
            KeyButton("home", "Home", onTap = { buzz(); onSpecial(SpecialKey.HOME) })
            KeyButton("end", "End", onTap = { buzz(); onSpecial(SpecialKey.END) })
            KeyButton("pgup", "Page up", repeat = true, onTap = { buzz(); onSpecial(SpecialKey.PAGE_UP) })
            KeyButton("pgdn", "Page down", repeat = true, onTap = { buzz(); onSpecial(SpecialKey.PAGE_DOWN) })
            IconKey(Icons.Outlined.ContentPaste, "Paste", onTap = { buzz(); onPaste() })
        }
        InputModeKey(inputMode) { next ->
            buzz()
            onInputModeChange(next)
        }
        IconKey(Icons.Outlined.Keyboard, "Toggle keyboard", onTap = onToggleKeyboard)
        IconKey(Icons.Outlined.AddPhotoAlternate, "Attach images", onTap = { buzz(); onAttachImage() })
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
private fun KeyButton(label: String, description: String = label, repeat: Boolean = false, onTap: () -> Unit) {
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
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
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
        KeyCap(if (pressed) colors.primaryContainer else colors.surfaceContainerHighest, minWidth = 44.dp) {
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
private fun IconKey(icon: ImageVector, description: String, highlighted: Boolean = false, onTap: () -> Unit) {
    val currentOnTap by rememberUpdatedState(onTap)
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { currentOnTap(); true }
            }
            .pointerInput(Unit) { detectTapGestures(onTap = { currentOnTap() }) },
        contentAlignment = Alignment.Center,
    ) {
        val colors = MaterialTheme.colorScheme
        KeyCap(if (highlighted) colors.tertiaryContainer else colors.surfaceContainerHighest, minWidth = 44.dp) {
            Icon(icon, null, tint = if (highlighted) colors.onTertiaryContainer else colors.onSurface)
        }
    }
}

@Composable
private fun KeyCap(background: Color, minWidth: Dp, content: @Composable () -> Unit) {
    Box(
        // Each adjacent touch box owns half the visible gap.
        Modifier.padding(horizontal = 2.dp)
            .sizeIn(minWidth = minWidth, minHeight = 38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) { content() }
}
