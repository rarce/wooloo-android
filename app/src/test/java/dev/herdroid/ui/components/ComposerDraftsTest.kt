package dev.herdroid.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import dev.herdroid.herdr.CreateUnconfirmedException
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.SnapshotHealth
import dev.herdroid.data.HostProfile
import dev.herdroid.data.remoteContextKey
import dev.herdroid.herdr.PaneInfo
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch

/** What is written in a composer outlives its sheet, for its own pane only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class ComposerDraftsTest {
    @get:Rule val compose = createComposeRule()

    private val drafts = ComposerDrafts()
    private val context = HostProfile(hostname = "a.example").remoteContextKey()
    private val first = DraftKey("host", context, "p1")
    private var terminalId by mutableStateOf<String?>(null)
    private var shownFor by mutableStateOf<DraftKey?>(first)
    private var result: Result<Unit> = Result.success(Unit)

    private fun show() = compose.setContent {
        WoolooMobileTheme {
            shownFor?.let { key ->
                ComposerSheet("Message", null, true, onDismiss = { shownFor = null }, onQuickReply = {},
                    onSend = { _, _, _ -> result }, drafts = drafts, draftKey = key, terminalId = terminalId)
            }
        }
    }

    private fun open(key: DraftKey?) {
        compose.runOnIdle { shownFor = key }
        compose.waitForIdle()
    }

    private fun write(text: String) = compose.onNode(hasSetTextAction()).performTextInput(text)
    private fun written(key: DraftKey) = compose.runOnIdle { drafts.of(key).text.text.toString() }

    @Test fun dismissingTheSheetKeepsTheTextAndImagesForNextTime() {
        val image = File(RuntimeEnvironment.getApplication().cacheDir, "draft.png").apply { writeBytes(ByteArray(8)) }
        drafts.of(first).images += image
        show()
        write("a long message")
        // The sheet's own dismissal, as a swipe or a tap outside ends.
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).onFirst()
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitUntil(5_000) { shownFor == null }
        compose.onNodeWithText("a long message").assertDoesNotExist()
        open(first)
        compose.onNodeWithText("a long message").assertExists()
        compose.onNodeWithContentDescription("Remove image").assertExists()
        assertTrue(image.exists())
    }

    @Test fun eachPaneHasItsOwnDraft() {
        show()
        write("for the first")
        listOf(first.copy(paneId = "p2"), first.copy(hostId = "other"),
            first.copy(context = context.copy(hostname = "b.example")), first.copy(context = context.copy(session = "work"))).forEach { other ->
            open(null)
            open(other)
            compose.onNodeWithText("for the first").assertDoesNotExist()
            assertEquals("", written(other))
        }
        open(null)
        open(first)
        compose.onNodeWithText("for the first").assertExists()
    }

    @Test fun onlyASuccessfulSendClearsTheDraft() {
        val image = File(RuntimeEnvironment.getApplication().cacheDir, "sent.png").apply { writeBytes(ByteArray(8)) }
        drafts.of(first).images += image
        result = Result.failure(IOException("offline"))
        show()
        write("keep me")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.onNodeWithText("offline").assertExists()
        open(null)
        open(first)
        compose.onNodeWithText("keep me").assertExists()
        assertTrue(image.exists())

        result = Result.success(Unit)
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitUntil(5_000) { shownFor == null }
        assertEquals("", written(first))
        compose.runOnIdle { assertTrue(drafts.images.isEmpty()) }
        assertFalse(image.exists())
    }

    @Test fun aSendGoesOnWithoutItsSheetAndClearsTheDraft() {
        val delivered = CompletableDeferred<Unit>()
        var sends = 0
        compose.setContent {
            WoolooMobileTheme {
                shownFor?.let { key ->
                    ComposerSheet("Message", null, true, onDismiss = { shownFor = null }, onQuickReply = {},
                        onSend = { _, _, _ -> sends++; delivered.await(); result }, drafts = drafts, draftKey = key)
                }
            }
        }
        write("only once")
        compose.onNodeWithContentDescription("Send").performClick()
        // Dismissed while sending, and the pane is opened again meanwhile.
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).onFirst()
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitUntil(5_000) { shownFor == null }
        open(first)
        compose.runOnIdle { assertTrue(drafts.of(first).sending) }
        compose.onNodeWithContentDescription("Send").assertDoesNotExist()
        compose.runOnIdle { delivered.complete(Unit) }
        compose.waitUntil(5_000) { !drafts.of(first).sending }
        assertEquals("", written(first))
        compose.runOnIdle {
            assertEquals(1, sends)
            assertEquals("the new sheet stays open", first, shownFor)
        }
    }

    /** Sends "try again" with an image, dismisses the sheet, runs [meanwhile] and fails the send. */
    private fun failAfterClosing(image: File, meanwhile: () -> Unit = {}): List<Pair<String, Boolean>> {
        val delivered = CompletableDeferred<Unit>()
        val failures = mutableListOf<Pair<String, Boolean>>()
        val draft = draft(first, "term-1", image)
        compose.setContent {
            WoolooMobileTheme {
                shownFor?.let { key ->
                    ComposerSheet("Message", null, true, onDismiss = { shownFor = null }, onQuickReply = {},
                        onSend = { _, _, _ -> delivered.await(); Result.failure(IOException("offline")) },
                        onFailedAfterClose = { error, closed -> failures += error.message!! to closed }, drafts = drafts, draftKey = key)
                }
            }
        }
        write("try again")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).onFirst()
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitUntil(5_000) { shownFor == null }
        compose.waitForIdle()
        compose.runOnIdle { meanwhile(); delivered.complete(Unit) }
        compose.waitUntil(5_000) { !draft.sending }
        compose.waitForIdle()
        return failures
    }

    @Test fun aSendFailingAfterItsSheetClosedKeepsTheDraftAndSaysSo() {
        val image = imageFile("failed.png")
        assertEquals(listOf("offline" to false), failAfterClosing(image))
        assertTrue(image.exists())
        open(first)
        compose.onNodeWithText("try again").assertExists()
        compose.onNodeWithContentDescription("Remove image").assertExists()
        compose.onNodeWithContentDescription("Send").assertIsEnabled()
    }

    @Test fun aSendFailingBecauseItsPaneClosedDoesNotPromiseADraft() {
        val image = imageFile("gone.png")
        assertEquals(listOf("offline" to true),
            failAfterClosing(image) { drafts.retainPanes("host", context, emptyMap()) })
        assertFalse(image.exists())
    }

    @Test fun whatMayHaveBeenCreatedIsNotCalledFailed() {
        assertEquals("Creation unconfirmed. Check whether it's there before trying again.",
            failedActionNotice("Split", CreateUnconfirmedException()))
        assertEquals("Split failed: Core request timed out", failedActionNotice("Split", java.io.IOException("Core request timed out")))
    }

    @Test fun theNoticeNamesTheRecipientAndWhatToDo() {
        assertEquals("Message to reviewer failed: offline. Open its composer to try again.", failedMessageNotice("reviewer", "offline.", false))
        assertEquals("Message to reviewer failed: offline. Its pane closed, so the draft is gone.",
            failedMessageNotice("reviewer", "offline", true))
    }

    @Test fun anUnconfirmedMessageIsNotCalledFailed() {
        assertEquals("Delivery to reviewer unconfirmed. Check its terminal before sending again. Draft kept.",
            unconfirmedMessageNotice("reviewer", false))
        assertEquals("Delivery to reviewer unconfirmed. Its pane closed, so the draft is gone.", unconfirmedMessageNotice("reviewer", true))
        for (name in listOf("a reviewer with a long name", "auth-refactor-service-worker", "🙂".repeat(40))) for (closed in listOf(true, false)) {
            val notice = unconfirmedMessageNotice(name, closed)
            assertTrue(notice, notice.length <= 100 && name.take(6) in notice)
            assertTrue(notice, closed || "Check its terminal before sending again. Draft kept." in notice)
        }
    }

    @Test fun anUnconfirmedReplySaysWhichOne() {
        assertEquals("Delivery of 1 Yes to reviewer unconfirmed. Check its terminal before sending again.", unconfirmedReplyNotice("1 Yes", "reviewer"))
        assertEquals("Delivery of 2 No, and… to a reviewer with… unconfirmed. Check its terminal before sending again.",
            unconfirmedReplyNotice("2 No, and tell Claude what to do", "a reviewer with a long name"))
        for (name in listOf("r", "auth-refactor-service-worker", "🙂".repeat(40))) for (label in listOf("Esc", "2 " + "x".repeat(200), "3 " + "🙂".repeat(90))) {
            val notice = unconfirmedReplyNotice(label, name)
            assertTrue(notice, notice.length <= 100 && notice.startsWith("Delivery of ${label.take(3)}") &&
                notice.endsWith(" unconfirmed. Check its terminal before sending again."))
            assertEquals(notice, notice.encodeToByteArray().decodeToString())
        }
    }

    @Test fun aLongNoticeKeepsItsReason() {
        val unconfirmed = "Delivery unconfirmed. Check the terminal output before sending again."
        assertEquals("Message to reviewer failed: Delivery unconfirmed. Check the terminal output before… Draft kept.",
            failedMessageNotice("reviewer", unconfirmed, false))
        assertEquals("Message to a reviewer with… failed: Delivery unconfirmed. Check the terminal output… Draft kept.",
            failedMessageNotice("a reviewer with a long name", unconfirmed, false))
        assertEquals("Message to reviewer failed: Couldn't store image.png on the machine: no… Pane closed, draft gone.",
            failedMessageNotice("reviewer", "Couldn't store image.png on the machine:\n  no space left on the device, which is full.", true))
        for (reason in listOf("word ".repeat(200), "x".repeat(900), "🙂".repeat(300))) for (name in listOf("r", "🙂".repeat(40))) for (closed in listOf(true, false)) {
            val notice = failedMessageNotice(name, reason, closed)
            assertTrue(notice, notice.length in 80..100 && reason.take(30) in notice)
            assertEquals(notice, notice.encodeToByteArray().decodeToString())
        }
    }

    private fun assertClosedPane(image: File) {
        compose.onNodeWithText("This pane closed", substring = true).assertExists()
        compose.onNodeWithText("still here").assertExists()
        compose.onNodeWithContentDescription("Send").assertIsNotEnabled()
        compose.onNodeWithText("Esc").assertIsNotEnabled()
        assertTrue(image.exists())
        // No other pane gets it, even under the same id.
        compose.runOnIdle { assertEquals("", drafts.of(first).text.text.toString()) }
        open(null)
        assertFalse(image.exists())
    }

    @Test fun aPaneClosingUnderItsSheetKeepsTheTextUntilItIsDismissed() {
        val image = imageFile("closing.png")
        terminalId = "term-1"
        draft(first, "term-1", image)
        show()
        write("still here")
        compose.runOnIdle { drafts.retainPanes("host", context, emptyMap()) }
        assertClosedPane(image)
    }

    @Test fun aNewTerminalUnderAnOpenSheetClosesItsDraftToo() {
        val image = imageFile("replaced.png")
        terminalId = "term-1"
        draft(first, "term-1", image)
        show()
        write("still here")
        compose.runOnIdle { terminalId = "" }
        compose.onNodeWithText("This pane closed", substring = true).assertDoesNotExist()
        compose.runOnIdle { terminalId = "term-2" }
        assertClosedPane(image)
    }

    @Test fun aSendInProgressKeepsItsFilesWhenThePaneCloses() {
        val image = imageFile("sending.png")
        val draft = draft(first, "term-1", image)
        draft.sendStarted()
        drafts.retainPanes("host", context, mapOf("p1" to "term-1"))
        drafts.retainPanes("host", context, emptyMap())
        assertTrue(image.exists())
        draft.sendEnded()
        assertFalse(image.exists())
    }

    @Test fun aMessageOnlyGoesToTheTerminalItWasWrittenFor() {
        assertTrue(stillOpen("p1", "term-1", mapOf("p1" to "term-1")))
        assertFalse(stillOpen("p1", "term-1", mapOf("p1" to "term-2")))
        assertFalse(stillOpen("p1", "term-1", mapOf("p2" to "term-1")))
        // Unknown on either side isn't a change.
        assertTrue(stillOpen("p1", "", mapOf("p1" to "term-2")))
        assertTrue(stillOpen("p1", "term-1", mapOf("p1" to "")))
        assertTrue(stillOpen("p1", "term-1", null))
        assertTrue(stillOpen("p1", null, emptyMap()))
    }

    @Test fun emptyingTheFieldEmptiesTheDraft() {
        show()
        write("never mind")
        compose.onNode(hasSetTextAction()).performTextClearance()
        open(null)
        assertEquals("", written(first))
    }

    private fun imageFile(name: String) =
        File(RuntimeEnvironment.getApplication().cacheDir, name).apply { writeBytes(ByteArray(8)) }

    private fun draft(key: DraftKey, terminalId: String, image: File): ComposerDraft =
        drafts.of(key, terminalId).also { it.add(image) }

    @Test fun aClosedPanesDraftIsDiscardedWithItsImages() {
        val second = first.copy(paneId = "p2")
        val otherSession = first.copy(context = context.copy(session = "work"))
        val otherHost = first.copy(hostId = "other")
        val keys = listOf(first, second, otherSession, otherHost)
        val images = keys.mapIndexed { i, key -> imageFile("pane-$i.png").also { draft(key, "term-$i", it) } }
        drafts.retainPanes("host", context, mapOf("p1" to "term-0", "p2" to "term-1"))
        assertEquals(images.toSet(), drafts.images)
        drafts.retainPanes("host", context, mapOf("p2" to "term-1"))
        assertEquals(images.drop(1).toSet(), drafts.images)
        assertEquals(listOf(false, true, true, true), images.map { it.exists() })
    }

    @Test fun aReusedPaneIdStartsEmpty() {
        val image = imageFile("reused.png")
        val old = draft(first, "term-1", image)
        // Offline, or without an id in the snapshot, the terminal isn't known: still the same draft.
        assertTrue(drafts.of(first) === old)
        drafts.retainPanes("host", context, mapOf("p1" to ""))
        assertTrue(drafts.of(first, "term-1") === old)
        val new = drafts.of(first, "term-2")
        assertTrue(new !== old)
        assertTrue(new.images.isEmpty())
        assertFalse(image.exists())
        drafts.retainPanes("host", context, mapOf("p1" to "term-3"))
        assertTrue(drafts.of(first) !== new)
    }

    @Test fun aPaneNoSnapshotHasShownYetKeepsItsDraft() {
        val draft = drafts.of(first)
        drafts.retainPanes("host", context, emptyMap())
        assertTrue(drafts.of(first) === draft)
        drafts.retainPanes("host", context, mapOf("p1" to "term-1"))
        assertTrue("its terminal became known", drafts.of(first, "term-1") === draft)
        drafts.retainPanes("host", context, emptyMap())
        assertTrue(drafts.of(first) !== draft)
    }

    @Test fun onlyACurrentSnapshotSaysWhichPanesAreOpen() {
        val snapshot = SessionSnapshot(panes = listOf(PaneInfo("p1", "term-1", "w1", "t1")))
        val fresh = SnapshotHealth(stale = false)
        assertEquals(mapOf("p1" to "term-1"), openPanes(ConnectionStatus.Connected, fresh, snapshot))
        assertNull(openPanes(ConnectionStatus.Reconnecting(1, "lost", 0), fresh, snapshot))
        assertNull(openPanes(ConnectionStatus.Connected, SnapshotHealth(stale = true), snapshot))
        assertNull(openPanes(ConnectionStatus.Connected, fresh, null))
        assertNull(openPanes(ConnectionStatus.Connected, fresh, snapshot.copy(layoutUnreadable = true)))
    }

    @Test fun aRemovedMachinesDraftsAreDiscarded() {
        val removed = imageFile("removed.png")
        val kept = imageFile("kept.png")
        draft(first, "term-1", removed)
        draft(first.copy(hostId = "other"), "term-1", kept)
        drafts.discardHost("host")
        assertEquals(setOf(kept), drafts.images)
        assertFalse(removed.exists())
    }

    @Test fun anImageReadyAfterItsPaneClosedIsDeleted() {
        val draft = drafts.of(first, "term-1")
        drafts.discardHost("host")
        val late = imageFile("late.png")
        draft.add(late)
        assertFalse(late.exists())
        assertTrue(draft.images.isEmpty())
    }

    @Test fun anImageStillBeingPreparedWhenTheSheetClosesJoinsTheDraft() {
        val uri = Uri.parse("content://photos/1")
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val ready = CountDownLatch(1)
        shadowOf(RuntimeEnvironment.getApplication().contentResolver).registerInputStreamSupplier(uri) {
            ready.await()
            png.inputStream()
        }
        // The photo picker answers at once with that image.
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, listOf(uri))
            }
        }
        val owner = object : ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        compose.setContent {
            WoolooMobileTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    shownFor?.let { key ->
                        ComposerSheet("Message", null, true, onDismiss = { shownFor = null }, onQuickReply = {},
                            onSend = { _, _, _ -> result }, drafts = drafts, draftKey = key)
                    }
                }
            }
        }
        val draft = drafts.of(first)
        try {
            compose.onNodeWithContentDescription("Attach image").performClick()
            compose.runOnIdle { assertEquals(1, draft.preparing) }
            open(null)
            compose.runOnIdle { assertTrue(draft.images.isEmpty()) }
        } finally { ready.countDown() }
        compose.waitUntil(5_000) { draft.images.size == 1 }
        compose.runOnIdle { assertEquals(0, draft.preparing) }
        open(first)
        compose.onNodeWithContentDescription("Remove image").assertExists()
    }

    @Test fun pruningKeepsTheImagesOfLiveDrafts() {
        val context = RuntimeEnvironment.getApplication()
        val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
        val (kept, stale) = listOf("kept.png", "stale.png").map { name ->
            File(dir, name).apply { writeBytes(ByteArray(8)); setLastModified(System.currentTimeMillis() - 48 * 60 * 60 * 1000L) }
        }
        drafts.of(first).images += kept
        ImageAttachments.pruneStale(context, drafts.images)
        assertTrue(kept.exists())
        assertFalse(stale.exists())
    }
}
