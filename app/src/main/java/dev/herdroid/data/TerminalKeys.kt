package dev.herdroid.data

import dev.herdroid.terminal.SpecialKey

/** A key of the row under the terminal. [id] is what is saved, and never changes. [spoken] is its name for a screen reader. */
sealed interface TerminalKey {
    val id: String
    val label: String
    val spoken: String
}

/** The keys that the row comes with, in their original order. */
enum class BuiltInKey(override val id: String, override val label: String, override val spoken: String) : TerminalKey {
    ESCAPE("esc", "esc", "Escape"),
    TAB("tab", "tab", "Tab"),
    // Arrows and Enter come right after esc and tab, all in view without scrolling.
    LEFT("left", "←", "Left arrow"),
    DOWN("down", "↓", "Down arrow"),
    UP("up", "↑", "Up arrow"),
    RIGHT("right", "→", "Right arrow"),
    ENTER("enter", "⏎", "Enter"),
    // Interrupt and paste are used far more than the modifiers and symbols after them.
    CTRL_C("ctrl-c", "^C", "Control C"),
    PASTE("paste", "Paste", "Paste"),
    CTRL("ctrl", "ctrl", "Control"),
    SHIFT("shift", "shift", "Shift"),
    ALT("alt", "alt", "Alt"),
    SLASH("slash", "/", "Slash"),
    PIPE("pipe", "|", "Pipe"),
    HYPHEN("hyphen", "-", "Hyphen"),
    TILDE("tilde", "~", "Tilde"),
    UNDERSCORE("underscore", "_", "Underscore"),
    COLON("colon", ":", "Colon"),
    HOME("home", "home", "Home"),
    END("end", "end", "End"),
    PAGE_UP("pgup", "pgup", "Page up"),
    PAGE_DOWN("pgdn", "pgdn", "Page down"),
    // Set once and rarely changed, so it comes last.
    INPUT_MODE("input-mode", "Cmd", "Terminal input mode");

    /** What it presses, for the ones that are a key of a keyboard. */
    val special: SpecialKey? get() = when (this) {
        ESCAPE -> SpecialKey.ESCAPE
        TAB -> SpecialKey.TAB
        LEFT -> SpecialKey.LEFT
        DOWN -> SpecialKey.DOWN
        UP -> SpecialKey.UP
        RIGHT -> SpecialKey.RIGHT
        ENTER -> SpecialKey.ENTER
        HOME -> SpecialKey.HOME
        END -> SpecialKey.END
        PAGE_UP -> SpecialKey.PAGE_UP
        PAGE_DOWN -> SpecialKey.PAGE_DOWN
        else -> null
    }

    /** What it types, for the others that send something of their own. */
    val text: String? get() = when (this) {
        CTRL_C -> "\u0003"
        SLASH, PIPE, HYPHEN, TILDE, UNDERSCORE, COLON -> label
        else -> null
    }
}

/** Whether [key] goes on while it is held. */
internal fun repeatsWhileHeld(key: SpecialKey): Boolean = when (key) {
    SpecialKey.LEFT, SpecialKey.DOWN, SpecialKey.UP, SpecialKey.RIGHT, SpecialKey.PAGE_UP, SpecialKey.PAGE_DOWN -> true
    else -> false
}
