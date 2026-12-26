package dev.herdroid.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalKeysTest {
    private val original = TerminalKeys()
    private val ctrlR = KeyPress(PressedKey.R, ctrl = true)
    private fun ids(keys: List<TerminalKey>) = keys.map { it.id }

    @Test fun nothingSavedIsTheOriginalRow() {
        assertEquals(BuiltInKey.entries, TerminalKeys.read(null).shown)
        assertEquals(emptyList<TerminalKey>(), original.hidden)
        assertEquals("ids are saved: they never change", listOf("esc", "tab", "left", "down", "up", "right", "enter", "ctrl-c", "paste", "ctrl", "shift", "alt",
            "slash", "pipe", "hyphen", "tilde", "underscore", "colon", "home", "end", "pgup", "pgdn", "input-mode"), ids(original.shown))
        assertEquals(PressedKey.entries.size, PressedKey.entries.map { it.id }.toSet().size)
    }

    @Test fun whatIsSavedComesBack() {
        val keys = original.add(ctrlR, "find").add(KeyPress(PressedKey.F5), "F5").move("own-1", 0).hide("own-2").hide("tab").hide("esc")
        assertEquals(keys, TerminalKeys.read(keys.save()))
        assertEquals("own-1", keys.shown.first().id)
        assertEquals("in their original order, own ones after them", listOf("esc", "tab", "own-2"), ids(keys.hidden))
    }

    @Test fun whatCannotBeReadIsTheOriginalRow() {
        for (saved in listOf("", "{", "[]", "null", "7", "\"esc\"", """{"shown":7}""", """{"shown":[{}]}""")) assertEquals(saved, original, TerminalKeys.read(saved))
    }

    @Test fun whatIsNotKnownIsLeftOutAndWhatIsMissingComesAtTheEnd() {
        val rest = original.shown.map { it.id } - setOf("enter", "esc", "tab")
        val read = TerminalKeys.read("""{"version":9,"later":true,"shown":["enter","warp","enter","esc","own-4"],"hidden":["tab","esc","warp"],
            "own":[{"id":"own-1","name":"find","key":"char-r","ctrl":true},{"id":"own-1","name":"twice","key":"char-t","ctrl":true},
            {"id":"own-2","name":"gone","key":"char-ñ","ctrl":true},{"id":"own-3","key":"f5"},{"id":"esc","name":"esc2","key":"f6"},7,
            {"id":"own-5","name":"yes","key":"char-1"},{"id":"own-6","name":"ret","key":"char-m","ctrl":true},{"id":"own-7","name":"again","key":"char-r","ctrl":true}]}""")
        assertEquals(listOf("enter", "esc") + rest, ids(read.shown))
        assertEquals("an own key without a place isn't put in the row", listOf("tab", "own-1"), ids(read.hidden))
        assertEquals(ctrlR, read.own.single().press)
    }

    @Test fun aBadEntryCostsOnlyItself() {
        val read = TerminalKeys.read("""{"shown":["esc",7,null,{},"own-1","tab"],"hidden":[true,"enter"],"own":[{"id":"own-1","name":"n","key":"f5"},7]}""")
        assertEquals(listOf("esc", "own-1", "tab"), ids(read.shown).take(3))
        assertEquals(listOf("enter"), ids(read.hidden))
        val ownOnly = TerminalKeys.read("""{"shown":7,"own":[{"id":"own-1","name":"n","key":"f5"}]}""")
        assertEquals(BuiltInKey.entries to 1, ownOnly.shown to ownOnly.own.size)
    }

    /** As if this version had added Slash to the row, and an earlier one an own key for it. */
    @Test fun anOwnKeyStaysWhenTheRowGetsItsOwn() {
        val read = TerminalKeys.read("""{"shown":["esc","own-1"],"own":[{"id":"own-1","name":"sl","key":"char-/"}]}""")
        assertEquals("own-1", read.shown[1].id)
        assertEquals(read, TerminalKeys.read(read.save()))
        val key = read.own.single()
        assertEquals("a new name for it", "sla", read.edit(key, key.press, "sla").own.single().name)
        assertEquals("This sends the same as Slash.", original.problem(key.press, "x")?.message)
    }

    /** Whatever is offered either presses something of its own, or is refused. */
    @Test fun noTwoKeysThatAreTakenSendTheSame() {
        val sent = mutableMapOf<String, KeyPress>()
        for (key in PressedKey.entries) for (held in 0..7) {
            val press = KeyPress(key, held and 1 != 0, held and 2 != 0, held and 4 != 0)
            if (original.problem(press, "x") != null) continue
            assertNull("$press and ${sent[press.encoded()]}", sent.put(press.encoded(), press))
            assertTrue("$press answers", press.encoded() !in (0..9).map { "$it" } + listOf("\r", "\u001b", "\u0003", "\t", " ", "y", "n"))
            assertTrue("one press: $press", press.encoded().let { it.length <= 2 || it.startsWith("\u001b[") || it.startsWith("\u001bO") })
        }
        assertEquals("the ones asked for", listOf("\u0012", "\u001bb", "\u001b[15~", "\u001b\r", "\u001b[1;5D"), listOf(
            ctrlR, KeyPress(PressedKey.B, alt = true), KeyPress(PressedKey.F5), KeyPress(PressedKey.ENTER, alt = true), KeyPress(PressedKey.LEFT, ctrl = true),
        ).onEach { assertNull("$it", original.problem(it, "x")) }.map { it.encoded() })
    }

    @Test fun itSaysWhyAKeyIsRefused() {
        fun why(press: KeyPress, name: String = "x", keys: TerminalKeys = original) = keys.problem(press, name)?.message
        for (plain in listOf(KeyPress(PressedKey.A), KeyPress(PressedKey.A, shift = true), KeyPress(PressedKey.N1), KeyPress(PressedKey.N1, shift = true), KeyPress(PressedKey.SPACE)))
            assertEquals("Letters, digits and Space need Ctrl or Alt.", why(plain))
        fun same(as_: String) = "This sends the same as $as_."
        assertEquals(same("Enter"), why(KeyPress(PressedKey.M, ctrl = true)))
        assertEquals(same("Enter"), why(KeyPress(PressedKey.ENTER, ctrl = true)))
        assertEquals(same("Enter"), why(KeyPress(PressedKey.ENTER, shift = true)))
        assertEquals(same("Tab"), why(KeyPress(PressedKey.I, ctrl = true)))
        assertEquals(same("Esc"), why(KeyPress(PressedKey.LEFT_BRACKET, ctrl = true)))
        assertEquals(same("Ctrl-R"), why(KeyPress(PressedKey.R, ctrl = true, shift = true)))
        assertEquals(same("1"), why(KeyPress(PressedKey.N1, ctrl = true)))
        assertEquals("built in", same("Control C"), why(KeyPress(PressedKey.C, ctrl = true)))
        assertEquals(same("Slash"), why(KeyPress(PressedKey.SLASH)))
        assertNull("a symbol", why(KeyPress(PressedKey.DOLLAR)))
        val with = original.add(ctrlR, "find")
        assertEquals(same("find"), why(ctrlR, keys = with))
        assertEquals("Another key has this name.", why(KeyPress(PressedKey.F5), " Find ", with))
        for (blank in listOf("", " \u200b\u202e", "\u3164", "\u2800\u2800", "\u115f\uffa0", "\u0301", " \u00a0"))
            assertEquals("Give it a name.", why(ctrlR, blank))
        assertNull("itself", with.problem(ctrlR, "find", with.own.single()))
        var full = original
        for (key in PressedKey.entries.filter { it.group == PressedKey.Group.FUNCTION }) full = full.add(KeyPress(key), key.title)
        assertEquals(MAX_OWN_KEYS, full.own.size)
        assertEquals("Up to 12 own keys.", why(ctrlR, keys = full))
        assertEquals(full, full.add(ctrlR, "find"))
    }

    /** Claude's edit permission takes Shift-Tab as "yes, all of them". */
    @Test fun whatAKeyDoesToAQuestionIsSaid() {
        val edits = "If Claude asks to edit a file, this accepts all edits in the session."
        for (key in PressedKey.entries) for (held in 0..7) KeyPress(key, held and 1 != 0, held and 2 != 0, held and 4 != 0).let {
            assertEquals("$it", it.encoded() == "\u001b[Z", it.warning == edits)
        }
        val shiftTab = KeyPress(PressedKey.TAB, shift = true)
        assertEquals(edits, shiftTab.warning)
        assertNull(original.problem(shiftTab, "x"))
        assertEquals("the same bytes", "This sends the same as Shift-Tab.", original.problem(KeyPress(PressedKey.TAB, ctrl = true, shift = true), "x")?.message)
        assertTrue("only if it is added", original.shown.none { it is OwnKey })
        val cancels = "If an agent is asking something, this can cancel the question."
        for (press in listOf(KeyPress(PressedKey.B, alt = true), KeyPress(PressedKey.N1, alt = true), KeyPress(PressedKey.SPACE, alt = true))) assertEquals(cancels, press.warning)
        for (press in listOf(ctrlR, KeyPress(PressedKey.ENTER, alt = true), KeyPress(PressedKey.LEFT, alt = true))) assertNull(press.warning)
    }

    @Test fun aNameIsShortAndVisible() {
        assertEquals("abcdef", keyName("  abc\ndefgh "))
        assertEquals("ab", keyName("a\u202eb\u0007"))
        assertEquals("whole characters", "🙂🙂🙂🙂🙂🙂", keyName("🙂".repeat(8)))
        for (key in PressedKey.entries) for (held in 0..7) KeyPress(key, held and 1 != 0, held and 2 != 0, held and 4 != 0).let {
            assertEquals("$it", it.shortName, keyName(it.shortName))
            assertTrue(it.shortName.isNotEmpty())
        }
        fun short(key: PressedKey, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false) = KeyPress(key, ctrl, alt, shift).shortName
        assertEquals("^R", ctrlR.shortName)
        assertEquals("alt-b", short(PressedKey.B, alt = true))
        assertEquals("^alt-b", short(PressedKey.B, ctrl = true, alt = true))
        assertEquals("⇧alt-b", short(PressedKey.B, alt = true, shift = true))
        assertEquals("a-pgdn", short(PressedKey.PAGE_DOWN, alt = true))
        assertEquals("^⇧a-pd", short(PressedKey.PAGE_DOWN, true, true, true))
        assertEquals("^⇧aF10", short(PressedKey.F10, true, true, true))
        // Or a key couldn't be added with the name that comes with it.
        val names = PressedKey.entries.flatMap { key -> (0..7).map { KeyPress(key, it and 1 != 0, it and 2 != 0, it and 4 != 0) } }
            .filter { original.problem(it, "x") == null }.groupBy { it.shortName.lowercase() }
        assertEquals(emptyMap<String, List<KeyPress>>(), names.filter { it.value.size > 1 })
    }

    @Test fun aKeyIsSpokenAsAllThatItPresses() {
        val press = KeyPress(PressedKey.B, ctrl = true, alt = true)
        assertEquals("Ctrl-Alt-B", OwnKey("own-1", press.shortName, press).spoken)
        assertEquals("back, Ctrl-Alt-B", OwnKey("own-1", "back", press).spoken)
    }

    @Test fun modifiersThatAreOnComeOnTop() {
        assertEquals("\u001b\u0012", ctrlR.encoded(alt = true))
        assertEquals("\u001b[1;6D", KeyPress(PressedKey.LEFT, ctrl = true).encoded(shift = true))
    }

    @Test fun theOriginalRowKeepsOwnKeysHidden() {
        val keys = original.add(ctrlR, "find").move("own-1", 0).hide("esc")
        val back = keys.original()
        assertEquals(BuiltInKey.entries, back.shown)
        assertEquals(listOf("find"), back.hidden.map { it.label })
        assertEquals(back, TerminalKeys.read(back.save()))
    }

    @Test fun keysMoveHideAndGoOnlyOnce() {
        assertEquals("tab", original.move("esc", 1).shown.first().id)
        assertEquals("esc", original.move("esc", 99).shown.last().id)
        assertEquals("esc", original.hide("esc").show("esc").shown.last().id)
        assertEquals(original, original.move("none", 1).hide("none").show("none"))
        val own = original.add(ctrlR, "find").own.single()
        val edited = original.add(ctrlR, "find").edit(own, KeyPress(PressedKey.F5), "go")
        assertEquals(OwnKey("own-1", "go", KeyPress(PressedKey.F5)), edited.own.single())
        assertEquals(original, edited.delete(edited.own.single()))
    }
}
