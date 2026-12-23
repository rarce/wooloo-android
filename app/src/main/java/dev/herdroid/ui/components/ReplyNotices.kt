package dev.herdroid.ui.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals

/** Nothing was sent: the answer was for a prompt that is no longer the one on screen. */
internal class PromptChangedException : IllegalStateException("The prompt changed, so nothing was sent.")

/** A key that could answer an agent's question wasn't sent, as the question wasn't shown. */
internal sealed class UnseenPromptException(message: String) : Exception(message) {
    /** The agent says it waits. */
    class Waiting : UnseenPromptException("Not sent: the agent is waiting on a question you can't see here.")
    /** It didn't yet, but the question is known, and shown now. */
    class Found : UnseenPromptException("Not sent: the agent is asking something. Answer it here or in its terminal.")
    /** It didn't, and it could be something else that reads like one. */
    class Possible : UnseenPromptException("Not sent: the pane may be showing a question. Open its terminal to check.")
}

/** A key wasn't sent: whether it would answer a question couldn't be told, or no longer matters. */
internal class UncheckedReplyException(why: String) : Exception("Not sent: $why")

/** A message that failed once its composer was closed, so the sheet couldn't say it. */
internal fun failedMessageNotice(recipient: String, reason: String, paneClosed: Boolean) =
    "Message to $recipient failed: ${reason.trim().removeSuffix(".")}. " +
        if (paneClosed) "Its pane closed, so the draft is gone." else "Open its composer to try again."

private class SentNotice(override val message: String) : SnackbarVisuals {
    override val actionLabel: String? = null
    override val withDismissAction = false
    override val duration = SnackbarDuration.Short
}

/** Only the latest reply matters: a notice about an earlier one gives way at once. Failures don't. */
private fun SnackbarHostState.dropSentNotice() {
    currentSnackbarData?.takeIf { it.visuals is SentNotice }?.dismiss()
}

/** Confirms a quick reply; the snackbar host announces it to screen readers. */
internal suspend fun SnackbarHostState.showReplySent(message: String) {
    dropSentNotice()
    showSnackbar(SentNotice(message))
}

internal suspend fun SnackbarHostState.showReplyFailed(message: String) {
    dropSentNotice()
    showSnackbar(message)
}

/** [failedMessageNotice], for long enough to read it. */
internal suspend fun SnackbarHostState.showMessageFailed(recipient: String, reason: String, paneClosed: Boolean) {
    dropSentNotice()
    showSnackbar(failedMessageNotice(recipient, reason, paneClosed), duration = SnackbarDuration.Long)
}
