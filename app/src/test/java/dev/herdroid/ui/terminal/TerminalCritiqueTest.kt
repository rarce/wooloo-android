package dev.herdroid.ui.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.herdroid.data.TerminalInputMode
import dev.herdroid.terminal.ModifierState
import dev.herdroid.ui.components.ComposerSheet
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The terminal critique's fixes: H1 key bar, H2 quiet grants, H3 prompt excerpt, H4 alerts, H6 y/n. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-night", application = android.app.Application::class)
class TerminalCritiqueTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val touches = TouchesArriveAtOnce()

    // The demo's permission prompt, between its rules.
    private val bashPrompt = listOf(
        "~/srv/api  ✻ Claude",
        "",
        "> Refactor auth middleware to use the session store",
        "─".repeat(48),
        " Bash command",
        "   npm run migrate -- --env staging",
        " Do you want to proceed?",
        " ❯ 1. Yes",
        "   2. Yes, and don't ask again",
        "   3. No, and tell Claude what to do",
        "─".repeat(48),
    )

    // H2

    @Test fun standingGrantsAreRecognizedConservatively() {
        listOf(
            "Yes, and don't ask again",
            "Yes, and don’t ask again for npm commands in /srv/api",
            "Yes, and do not ask again this session",
            "Yes, allow all edits during this session (shift+tab)",
            "Always allow",
            "Yes, always",
            "Always",
            "Allow always for this project",
        ).forEach { assertTrue(it, isStandingGrant(it)) }
        listOf(
            "Yes",
            "Yes, proceed",
            "No, and tell Claude what to do differently (esc)",
            "No, don't ask again",
            "Always on top",
            "Ask again later",
            "Type something.",
            "",
        ).forEach { assertFalse(it, isStandingGrant(it)) }
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    @Test fun aStandingGrantIsQuieterButStillOneTap() {
        val prompt = parsePrompt(bashPrompt.asSequence())
        val sent = mutableListOf<String>()
        var quiet = Color.Unspecified
        compose.setContent {
            WoolooMobileTheme(darkTheme = true) {
                quiet = MaterialTheme.colorScheme.onSurfaceVariant
                QuickAnswers(prompt.options) { sent += it; true }
            }
        }
        val grant = layoutOf("Yes, and don't ask again").layoutInput.style
        val first = layoutOf("Yes").layoutInput.style
        assertEquals(FontWeight.Normal, grant.fontWeight)
        assertEquals(quiet, grant.color)
        assertTrue((first.fontWeight ?: FontWeight.Normal) > FontWeight.Normal)
        assertTrue(first.color != quiet)
        // "No, …" keeps the ordinary style.
        assertEquals(FontWeight.Medium, layoutOf("No, and tell Claude what to do").layoutInput.style.fontWeight)
        compose.readQuestion()
        compose.onNodeWithText("Yes, and don't ask again", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertEquals(listOf("2"), sent) }
    }

    // H3

    @Test fun readsWhatThePromptAsksAboveItsFirstItem() {
        val prompt = parsePrompt(bashPrompt.asSequence())
        assertEquals(listOf("Bash command", "  npm run migrate -- --env staging", "Do you want to proceed?"), prompt.excerpt)
        val boxed = parsePrompt(sequenceOf(
            "╭──────────────────────────────╮",
            "│ Allow this command?          │",
            "│   1) Yes                     │",
            "│ › 2) No                      │",
            "╰──────────────────────────────╯",
        ))
        assertEquals(listOf("Allow this command?"), boxed.excerpt)
        // Blank rows inside a box are left out too, and don't shift the indentation.
        val spaced = parsePrompt(sequenceOf(
            "╭──────────────────────────────╮",
            "│ Allow this command?          │",
            "│                              │",
            "│   npm test                   │",
            "│                              │",
            "│ › 1) Yes                     │",
            "│   2) No                      │",
            "╰──────────────────────────────╯",
        ))
        assertEquals(listOf("Allow this command?", "  npm test"), spaced.excerpt)
    }

    @Test fun aLongQuestionKeepsItsEndsAndMarksTheGap() {
        val prompt = parsePrompt((listOf("─".repeat(40), " Edit file") + (1..6).map { "   line $it" } +
            listOf(" Do you want to make this edit?", " ❯ 1. Yes", "   2. No")).asSequence())
        assertEquals(listOf("Edit file", "  line 1", "  line 2", "…", "  line 5", "  line 6", "Do you want to make this edit?"),
            prompt.excerpt)
        // Six lines or fewer are kept whole, without a gap.
        val short = parsePrompt((listOf("─".repeat(40), " Edit file") + (1..4).map { "   line $it" } +
            listOf(" Proceed?", " ❯ 1. Yes", "   2. No")).asSequence())
        assertEquals(6, short.excerpt.size)
        assertFalse(EXCERPT_GAP in short.excerpt)
    }

    @Test fun withoutTheTopEdgeNothingIsGuessed() {
        // No rule above: the question can't be told from output.
        assertEquals(emptyList<String>(), parsePrompt(sequenceOf(
            "Do you want to make this edit to Foo.kt?", "❯ 1. Yes", "  2. No",
        )).excerpt)
        // The prompt scrolled off the top.
        assertEquals(emptyList<String>(), parsePrompt(sequenceOf("❯ 1. Yes", "  2. No")).excerpt)
        // A rule too far above is another part of the screen.
        assertEquals(emptyList<String>(), parsePrompt((listOf("─".repeat(20)) + List(12) { "output $it" } +
            listOf("❯ 1. Yes", "  2. No")).asSequence()).excerpt)
    }

    @Test fun theComposerShowsTheQuestionAboveItsAnswersAndNoYesNo() {
        val prompt = parsePrompt(bashPrompt.asSequence())
        compose.setContent {
            WoolooMobileTheme {
                ComposerSheet("Message auth-refactor", null, true, onDismiss = {}, onQuickReply = {},
                    onSend = { _, _, _ -> Result.success(Unit) },
                    answers = composerAnswers(prompt, claude = true), terminalExcerpt = prompt.excerpt)
            }
        }
        val command = compose.onNodeWithText("npm run migrate -- --env staging").assertIsDisplayed().getBoundsInRoot()
        val question = compose.onNodeWithText("Do you want to proceed?").assertIsDisplayed().getBoundsInRoot()
        compose.onNodeWithText("Bash command").assertIsDisplayed()
        val answer = compose.onNodeWithText("1 Yes").getBoundsInRoot()
        assertTrue(command.bottom <= question.top && question.bottom <= answer.top)
        // H6: a numbered menu has no use for y and n.
        compose.onNodeWithText("y").assertDoesNotExist()
        compose.onNodeWithText("n").assertDoesNotExist()
        compose.onNodeWithText("Esc").assertExists()
        // H2 in the sheet: the grant's chip is quieter.
        assertEquals(FontWeight.Normal, layoutOf("2 Yes, and don't ask again").layoutInput.style.fontWeight)
        assertTrue(layoutOf("1 Yes").layoutInput.style.fontWeight != FontWeight.Normal)
    }

    @Test fun withoutAReadableQuestionTheSheetShowsOnlyTheAnswers() {
        val prompt = parsePrompt(sequenceOf("Proceed?", "❯ 1. Yes", "  2. No"))
        compose.setContent {
            WoolooMobileTheme {
                ComposerSheet("Message", null, true, onDismiss = {}, onQuickReply = {},
                    onSend = { _, _, _ -> Result.success(Unit) },
                    answers = composerAnswers(prompt, claude = true), terminalExcerpt = prompt.excerpt)
            }
        }
        compose.onNodeWithText("1 Yes").assertExists()
        compose.onNodeWithText("Proceed?").assertDoesNotExist()
    }

    // H4

    @Test fun anAgentAlertUsesTheTerminalsChrome() {
        val host = SnackbarHostState()
        var result: SnackbarResult? = null
        var accent = Color.Unspecified
        compose.setContent {
            WoolooMobileTheme(darkTheme = true) {
                accent = MaterialTheme.colorScheme.secondary
                SnackbarHost(host) { TerminalSnackbar(it) }
                LaunchedEffect(Unit) {
                    result = host.showSnackbar(AlertVisuals(AlertBanner("review needs you", "w", "p2", false, blocked = true)))
                }
            }
        }
        compose.onNodeWithText("review needs you").assertIsDisplayed()
        compose.onNodeWithContentDescription("Dismiss").assertIsDisplayed()
        assertEquals(accent, layoutOf("Open").layoutInput.style.color)
        compose.onNodeWithText("Open").performClick()
        compose.waitUntil(5_000) { result != null }
        assertEquals(SnackbarResult.ActionPerformed, result)
    }

    // H1

    private val alwaysInView = listOf("Escape", "Tab", "Left arrow", "Down arrow", "Up arrow", "Right arrow", "Enter",
        "Toggle keyboard", "Compose prompt")

    private fun keysInViewWithoutScrolling(fontScale: Float = 1f) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                WoolooMobileTheme(darkTheme = true) {
                    Box(Modifier.fillMaxWidth().testTag("screen")) {
                        ExtraKeysBar(ModifierState(), false,
                            onSpecial = { true }, onText = {}, onPaste = {}, onToggleKeyboard = {}, onComposer = {},
                            composerHighlighted = false, inputMode = TerminalInputMode.PROSE, onInputModeChange = {})
                    }
                }
            }
        }
        val screen = compose.onNodeWithTag("screen").fetchSemanticsNode().boundsInRoot
        val minWidth = with(compose.density) { 40.dp.toPx() }
        val minHeight = with(compose.density) { 48.dp.toPx() }
        var previous: Rect? = null
        alwaysInView.forEach { name ->
            val key = compose.onNodeWithContentDescription(name).fetchSemanticsNode()
            val bounds = key.boundsInRoot
            // Whole: its full touch box inside the screen, not cut by the scrolling row.
            assertEquals("$name is cut", key.size.width.toFloat(), bounds.width, 0.5f)
            assertTrue("$name is off screen: $bounds", bounds.left >= screen.left && bounds.right <= screen.right + 0.5f)
            assertTrue("$name is ${bounds.width}px wide", bounds.width >= minWidth - 0.5f)
            assertTrue("$name is ${bounds.height}px tall", bounds.height >= minHeight - 0.5f)
            previous?.let { assertTrue("$name overlaps the key before it", bounds.left >= it.right - 0.5f) }
            previous = bounds
        }
    }

    @Config(qualifiers = "w360dp-h780dp-night-xxhdpi")
    @Test fun at360dpEscTabArrowsAndEnterAreInViewWithoutScrolling() = keysInViewWithoutScrolling()

    @Config(qualifiers = "w360dp-h780dp-night-xxhdpi")
    @Test fun at360dpAndDoubleTextTheyStillFit() = keysInViewWithoutScrolling(2f)

    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    @Test fun at411dpEscTabArrowsAndEnterAreInViewWithoutScrolling() = keysInViewWithoutScrolling()

    @Test fun keysShareTheWidthOnlyBelowNineFullKeys() {
        val density = Density(3f)
        assertEquals(48.dp, guaranteedKeyWidth(480 * 3, density))
        assertEquals(48.dp, guaranteedKeyWidth(432 * 3, density))
        assertEquals(with(density) { 137.toDp() }, guaranteedKeyWidth(411 * 3, density))
        assertEquals(40.dp, guaranteedKeyWidth(360 * 3, density))
        assertEquals(40.dp, guaranteedKeyWidth(320 * 3, density))
    }
}
