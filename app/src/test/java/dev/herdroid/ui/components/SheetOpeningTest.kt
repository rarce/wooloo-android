package dev.herdroid.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.theme.WoolooMobileTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The composer opens while its question is still being read, and grows with it at any moment. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp", application = android.app.Application::class)
class SheetOpeningTest {
    @get:Rule val compose = createComposeRule()
    private var open by mutableStateOf(false)
    private var reading by mutableStateOf(true)
    private var dismissed = 0

    private fun setContent() = compose.setContent {
        WoolooMobileTheme {
            if (open) ComposerSheet("Message reviewer", AgentStatus.BLOCKED, true, onDismiss = { dismissed++; open = false }, onQuickReply = {},
                onSend = { _, _, _ -> Result.success(Unit) }, readingPrompt = reading,
                question = if (reading) null else "Bash command\n  npm test\nDo you want to proceed?",
                answers = if (reading) emptyList() else listOf("1 Yes", "2 Yes, and don't ask again", "3 No, and tell Claude what to do").map { QuickReply(it, it.take(1)) })
        }
    }

    private fun set(change: () -> Unit) { compose.runOnUiThread(change); compose.waitForIdle() }
    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
    private fun sendBottom() = compose.onNodeWithContentDescription("Send").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }

    @Test fun itEndsUpWholeWheneverItsQuestionComes() {
        setContent()
        compose.mainClock.autoAdvance = false
        val ends = (0..45).map { frame ->
            set { reading = true; open = true }
            frames(frame)
            set { reading = false }
            frames(90)
            val end = sendBottom()
            set { open = false }
            frames(5)
            end
        }
        assertTrue("$ends", ends.first() <= 640f)
        assertEquals("the same, whenever it came", emptyMap<Int, Float>(), ends.withIndex().filter { it.value != ends.first() }.associate { it.index to it.value })
    }

    /** Neither while it is on its way out, nor with a finger holding it. */
    @Test fun itDoesNotOpenAgainByItself() {
        setContent()
        compose.mainClock.autoAdvance = false
        set { reading = false; open = true }
        frames(60)
        val rest = sendBottom()
        val title = compose.onNodeWithText("Message reviewer")
        title.performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, 60f)) }
        frames(30)
        val held = sendBottom()
        assertTrue("$held held below $rest", held > rest + 20)
        title.performTouchInput { up() }
        frames(60)
        assertEquals(rest, sendBottom())
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        frames(60)
        assertEquals(1, dismissed)
        assertEquals(false, open)
    }
}
