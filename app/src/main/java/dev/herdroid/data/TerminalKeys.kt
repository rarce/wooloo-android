package dev.herdroid.data

import dev.herdroid.terminal.KeyEncoder
import dev.herdroid.terminal.SpecialKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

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

/** What a [KeyPress] presses: a [special] key, or one that types [char]. */
enum class PressedKey(val id: String, val title: String, val group: Group, val special: SpecialKey? = null, val char: Char? = null) {
    A('a'), B('b'), C('c'), D('d'), E('e'), F('f'), G('g'), H('h'), I('i'), J('j'), K('k'), L('l'), M('m'),
    N('n'), O('o'), P('p'), Q('q'), R('r'), S('s'), T('t'), U('u'), V('v'), W('w'), X('x'), Y('y'), Z('z'),
    ENTER("enter", "Enter", SpecialKey.ENTER), TAB("tab", "Tab", SpecialKey.TAB), ESCAPE("esc", "Esc", SpecialKey.ESCAPE),
    BACKSPACE("backspace", "Backspace", SpecialKey.BACKSPACE), DELETE("delete", "Delete", SpecialKey.DELETE), INSERT("insert", "Insert", SpecialKey.INSERT),
    LEFT("left", "Left", SpecialKey.LEFT), DOWN("down", "Down", SpecialKey.DOWN), UP("up", "Up", SpecialKey.UP), RIGHT("right", "Right", SpecialKey.RIGHT),
    HOME("home", "Home", SpecialKey.HOME), END("end", "End", SpecialKey.END),
    PAGE_UP("pgup", "Page up", SpecialKey.PAGE_UP), PAGE_DOWN("pgdn", "Page down", SpecialKey.PAGE_DOWN),
    F1(1), F2(2), F3(3), F4(4), F5(5), F6(6), F7(7), F8(8), F9(9), F10(10), F11(11), F12(12),
    SPACE("space", "Space", Group.SYMBOLS, char = ' '),
    UNDERSCORE('_', "Underscore"), SLASH('/', "Slash"), HYPHEN('-', "Hyphen"), PIPE('|', "Pipe"), TILDE('~', "Tilde"), COLON(':', "Colon"),
    SEMICOLON(';', "Semicolon"), PERIOD('.', "Period"), COMMA(',', "Comma"), QUESTION('?', "Question mark"), EXCLAMATION('!', "Exclamation mark"),
    AT('@', "At sign"), HASH('#', "Hash"), DOLLAR('$', "Dollar"), PERCENT('%', "Percent"), CARET('^', "Caret"), AMPERSAND('&', "Ampersand"),
    ASTERISK('*', "Asterisk"), PLUS('+', "Plus"), EQUALS('=', "Equals"), BACKSLASH('\\', "Backslash"), BACKTICK('`', "Backtick"),
    QUOTE('\'', "Quote"), DOUBLE_QUOTE('"', "Double quote"), LEFT_PAREN('(', "Left parenthesis"), RIGHT_PAREN(')', "Right parenthesis"),
    LEFT_BRACKET('[', "Left bracket"), RIGHT_BRACKET(']', "Right bracket"), LEFT_BRACE('{', "Left brace"), RIGHT_BRACE('}', "Right brace"),
    LESS('<', "Less than"), GREATER('>', "Greater than"),
    N0('0'), N1('1'), N2('2'), N3('3'), N4('4'), N5('5'), N6('6'), N7('7'), N8('8'), N9('9');

    enum class Group(val title: String) { LETTERS("Letters"), KEYS("Keys"), FUNCTION("Function keys"), SYMBOLS("Symbols"), DIGITS("Digits") }

    constructor(char: Char) : this("char-$char", char.uppercase(), if (char.isDigit()) Group.DIGITS else Group.LETTERS, char = char)
    constructor(char: Char, title: String) : this("char-$char", title, Group.SYMBOLS, char = char)
    constructor(id: String, title: String, special: SpecialKey) : this(id, title, Group.KEYS, special = special)
    constructor(function: Int) : this("f$function", "F$function", Group.FUNCTION, special = SpecialKey.entries[SpecialKey.F1.ordinal + function - 1])

    /** On a choice of keys: the symbol itself, which its [title] says. */
    val face: String get() = if (group == Group.SYMBOLS && this != SPACE) char.toString() else title

    /** Left to the phone's keyboard, unless with Ctrl or Alt: a digit by mistake answers an agent's question. */
    val plain: Boolean get() = group == Group.LETTERS || group == Group.DIGITS || this == SPACE
}

private const val SHIFT_TAB = "\u001b[Z"

/** One press of one key, with the modifiers held: never a text, nor several keys. */
data class KeyPress(val key: PressedKey, val ctrl: Boolean = false, val alt: Boolean = false, val shift: Boolean = false) {
    /** What the terminal gets, also with modifiers held besides its own. */
    fun encoded(ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false): String {
        val withCtrl = this.ctrl || ctrl
        val withAlt = this.alt || alt
        val withShift = this.shift || shift
        key.special?.let { return KeyEncoder.special(it, withCtrl, withAlt, withShift) }
        val typed = key.char.toString()
        return KeyEncoder.text(if (withShift) typed.uppercase() else typed, withCtrl, withAlt)
    }

    /** What it does to an agent's question, if that isn't expected of the key. */
    val warning: String? get() = when {
        // Claude's own shortcut, shown in that question.
        encoded() == SHIFT_TAB -> "If Claude asks to edit a file, this accepts all edits in the session."
        // Alt is sent as an Esc before what the key types, and Claude takes it for one.
        alt && key.char != null -> "If an agent is asking something, this can cancel the question."
        else -> null
    }

    /** As a screen reader says it, and the list shows it. */
    val title: String get() = listOfNotNull("Ctrl".takeIf { ctrl }, "Alt".takeIf { alt }, "Shift".takeIf { shift }, key.title).joinToString("-")

    /** A short name to begin with. */
    val shortName: String get() {
        val face = when {
            key.char == ' ' -> "spc"
            key.char != null -> if (ctrl && !alt) key.char.uppercase() else key.char.toString()
            key == PressedKey.BACKSPACE -> "bksp"
            key == PressedKey.DELETE -> "del"
            key == PressedKey.INSERT -> "ins"
            key == PressedKey.ENTER -> "⏎"
            else -> BuiltInKey.entries.firstOrNull { it.special != null && it.special == key.special }?.label ?: key.title
        }
        val shorter = when (key) {
            PressedKey.HOME -> "hm"
            PressedKey.BACKSPACE -> "bs"
            PressedKey.PAGE_UP -> "pu"
            PressedKey.PAGE_DOWN -> "pd"
            else -> face
        }
        val mark = (if (ctrl) "^" else "") + (if (shift) "⇧" else "")
        // The first that fits: "alt-b", "^a-F5", "^⇧a-pu", "^⇧aF10".
        val names = if (alt) listOf("alt-$face", "a-$face", "a-$shorter", "a$shorter") else listOf(face, shorter)
        return names.map { mark + it }.first { it.length <= MAX_KEY_NAME }
    }

    /** Whether it goes on while it is held. */
    val repeats: Boolean get() = key.special?.let { repeatsWhileHeld(it) || it == SpecialKey.BACKSPACE || it == SpecialKey.DELETE } == true

    /**
     * The simplest press that sends the same: another one, if this one can't be told from it (Ctrl-M is Enter, and
     * Ctrl-Enter too, as terminals send them).
     */
    fun simplest(): KeyPress = simplestPresses.getValue(encoded())

    private companion object {
        val simplestPresses: Map<String, KeyPress> by lazy {
            // Fewer modifiers first, then the keys with a name of their own before those that type something.
            val modifiers = listOf(0, 1, 2, 4, 3, 5, 6, 7)
            val keys = PressedKey.entries.sortedBy { it.special == null }
            buildMap {
                for (held in modifiers) for (key in keys) {
                    val press = KeyPress(key, ctrl = held and 1 != 0, alt = held and 2 != 0, shift = held and 4 != 0)
                    putIfAbsent(press.encoded(), press)
                }
            }
        }
    }
}

/** A key that the user made, shown as [name]. */
data class OwnKey(override val id: String, val name: String, val press: KeyPress) : TerminalKey {
    override val label: String get() = name
    override val spoken: String get() = if (name.equals(press.title, ignoreCase = true) || name == press.shortName) press.title else "$name, ${press.title}"
}

/** Why a key can't be added. */
sealed interface KeyProblem {
    val message: String

    data object Plain : KeyProblem { override val message = "Letters, digits and Space need Ctrl or Alt." }
    data class SameAs(val other: String) : KeyProblem { override val message = "This sends the same as $other." }
    data object NoName : KeyProblem { override val message = "Give it a name." }
    data object NameTaken : KeyProblem { override val message = "Another key has this name." }
    data object TooMany : KeyProblem { override val message = "Up to $MAX_OWN_KEYS own keys." }
}

const val MAX_OWN_KEYS = 12
const val MAX_KEY_NAME = 6

// Letters and a symbol that draw nothing: Hangul fillers and the empty Braille cell.
private val BLANKS = setOf(0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800)

/** [text] as a key's name: on one line, without what can't be seen, and short enough for the row. */
fun keyName(text: String): String {
    val seen = StringBuilder()
    text.codePoints().forEach { point ->
        when (Character.getType(point).toByte()) {
            Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
            Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> Unit
            else -> if (point !in BLANKS) seen.appendCodePoint(point)
        }
    }
    val trimmed = seen.trim().toString()
    val length = trimmed.codePointCount(0, trimmed.length)
    // Only spaces and accents on nothing.
    if (trimmed.codePoints().allMatch { Character.getType(it).toByte() in listOf(Character.SPACE_SEPARATOR, Character.NON_SPACING_MARK, Character.ENCLOSING_MARK) }) return ""
    return if (length <= MAX_KEY_NAME) trimmed else trimmed.substring(0, trimmed.offsetByCodePoints(0, MAX_KEY_NAME)).trimEnd()
}

/** The row under the terminal: the keys [shown], in order, and the [hidden] ones. Each key is in one of them, once. */
data class TerminalKeys(val shown: List<TerminalKey> = BuiltInKey.entries, val hidden: List<TerminalKey> = emptyList()) {
    val own: List<OwnKey> get() = (shown + hidden).filterIsInstance<OwnKey>()

    /** Why [press] can't be a key named [name], in place of [editing] if any. */
    fun problem(press: KeyPress, name: String, editing: OwnKey? = null): KeyProblem? {
        val others = own.filter { it.id != editing?.id }
        if (press.key.plain && !press.ctrl && !press.alt) return KeyProblem.Plain
        val simplest = press.simplest()
        if (simplest != press) return KeyProblem.SameAs(simplest.title)
        val sends = press.encoded()
        // One that a later version puts in the row itself stays the user's.
        val taken = BuiltInKey.entries.takeIf { editing?.press != press }?.firstOrNull { key -> (key.special?.let(KeyEncoder::special) ?: key.text) == sends }?.spoken
            ?: others.firstOrNull { it.press.encoded() == sends }?.name
        if (taken != null) return KeyProblem.SameAs(taken)
        val clean = keyName(name)
        if (clean.isEmpty()) return KeyProblem.NoName
        if (others.any { it.name.equals(clean, ignoreCase = true) }) return KeyProblem.NameTaken
        if (others.size >= MAX_OWN_KEYS) return KeyProblem.TooMany
        return null
    }

    /** With a new key at the end of the row, if nothing is against it. */
    fun add(press: KeyPress, name: String): TerminalKeys {
        if (problem(press, name) != null) return this
        val used = own.map { it.id }.toSet()
        val id = generateSequence(1) { it + 1 }.map { "$OWN$it" }.first { it !in used }
        return copy(shown = shown + OwnKey(id, keyName(name), press))
    }

    fun edit(key: OwnKey, press: KeyPress, name: String): TerminalKeys {
        if (problem(press, name, key) != null) return this
        fun List<TerminalKey>.edited() = map { if (it.id == key.id) OwnKey(key.id, keyName(name), press) else it }
        return TerminalKeys(shown.edited(), hidden.edited())
    }

    fun delete(key: OwnKey) = TerminalKeys(shown.filter { it.id != key.id }, hidden.filter { it.id != key.id })

    fun move(id: String, to: Int): TerminalKeys {
        val key = shown.firstOrNull { it.id == id } ?: return this
        val rest = shown - key
        return copy(shown = rest.toMutableList().apply { add(to.coerceIn(0, rest.size), key) })
    }

    fun hide(id: String): TerminalKeys {
        val key = shown.firstOrNull { it.id == id } ?: return this
        return TerminalKeys(shown - key, (hidden + key).inOriginalOrder())
    }

    /** Back in the row, at its end. */
    fun show(id: String): TerminalKeys {
        val key = hidden.firstOrNull { it.id == id } ?: return this
        return TerminalKeys(shown + key, hidden - key)
    }

    /** As it came. The user's own keys aren't lost: they are hidden. */
    fun original() = TerminalKeys(hidden = own.sortedBy { it.id.removePrefix(OWN).toIntOrNull() })

    fun save(): String = storeJson.encodeToString(SavedKeys.serializer(), SavedKeys(
        VERSION, shown.map { it.id }, hidden.map { it.id },
        own.map { SavedKey(it.id, it.name, it.press.key.id, it.press.ctrl, it.press.alt, it.press.shift) },
    ))

    @Serializable
    private data class SavedKeys(
        val version: Int, val shown: List<String>, val hidden: List<String>, val own: List<SavedKey>,
    )

    @Serializable
    private data class SavedKey(
        val id: String, val name: String, val key: String,
        val ctrl: Boolean = false, val alt: Boolean = false, val shift: Boolean = false,
    )

    companion object {
        private const val VERSION = 1
        private const val OWN = "own-"

        private fun List<TerminalKey>.inOriginalOrder() = sortedBy { (it as? BuiltInKey)?.ordinal ?: Int.MAX_VALUE }

        /**
         * What [save] wrote, by this version or another. What this one doesn't know is left out, a key that is nowhere
         * comes at the end of the row (a later version's new ones do), and the original row stands in for what can't be read.
         */
        fun read(saved: String?): TerminalKeys {
            if (saved == null) return TerminalKeys()
            val read = runCatching { storeJson.parseToJsonElement(saved) }.getOrNull() as? JsonObject ?: return TerminalKeys()
            fun list(name: String) = read[name] as? JsonArray ?: JsonArray(emptyList())
            fun ids(name: String) = list(name).mapNotNull { id -> (id as? JsonPrimitive)?.takeIf { it.isString }?.content }.distinct()
            var own = TerminalKeys()
            for (element in list("own")) {
                val key = runCatching { storeJson.decodeFromJsonElement(SavedKey.serializer(), element) }.getOrNull() ?: continue
                val pressed = PressedKey.entries.firstOrNull { it.id == key.key } ?: continue
                val press = KeyPress(pressed, key.ctrl, key.alt, key.shift)
                val kept = OwnKey(key.id, keyName(key.name), press)
                if (!key.id.startsWith(OWN) || own.own.any { it.id == key.id } || own.problem(press, key.name, kept) != null) continue
                own = own.copy(hidden = own.hidden + kept)
            }
            val known = (BuiltInKey.entries + own.own).associateBy { it.id }
            val shown = ids("shown").mapNotNull(known::get)
            val hidden = ids("hidden").mapNotNull(known::get) - shown.toSet()
            val (lostOwn, new) = (known.values - shown.toSet() - hidden.toSet()).partition { it is OwnKey }
            return TerminalKeys(shown + new, hidden + lostOwn)
        }
    }
}
