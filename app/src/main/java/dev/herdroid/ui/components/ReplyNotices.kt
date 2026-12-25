package dev.herdroid.ui.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import dev.herdroid.herdr.CreateUnconfirmedException
import dev.herdroid.herdr.MessageUnconfirmedException

/** Nothing was sent: the answer was for a prompt that is no longer the one on screen. */
internal open class PromptChangedException : IllegalStateException("The prompt changed, so nothing was sent.")

/** The same, as an earlier tap answered it, or may have: what became of that one is what to say, not this. */
internal class AnsweredAlreadyException : PromptChangedException()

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

/** What to say when [action] didn't go through. One that may have isn't called failed. */
internal fun failedActionNotice(action: String, error: Throwable): String =
    if (error is CreateUnconfirmedException) error.message.orEmpty() else "$action failed: ${error.message}"

/**
 * A message that failed once its composer was closed, so the sheet couldn't say it. No longer than fits over a small
 * phone's keyboard at the largest text: there the name and what to do give way to the [reason] first.
 */
internal fun failedMessageNotice(recipient: String, reason: String, paneClosed: Boolean): String {
    val why = reason.trim().replace(Regex("\\s+"), " ").removeSuffix(".")
    val whole = "Message to $recipient failed: $why. " +
        if (paneClosed) "Its pane closed, so the draft is gone." else "Open its composer to try again."
    if (whole.length <= NOTICE_LIMIT) return whole
    val start = "Message to ${recipient.shortened(NOTICE_NAME_LIMIT)} failed: "
    val end = if (paneClosed) "Pane closed, draft gone." else "Draft kept."
    val fitting = why.shortened(NOTICE_LIMIT - start.length - end.length - 2)
    return start + fitting + (if (fitting.endsWith("…")) " " else ". ") + end
}

/** The same for a message that may have arrived: it isn't called failed, and the draft isn't offered to be sent again. */
internal fun unconfirmedMessageNotice(recipient: String, paneClosed: Boolean): String {
    fun notice(name: String) = "Delivery to $name unconfirmed. " +
        if (paneClosed) "Its pane closed, so the draft is gone." else "Check its terminal before sending again. Draft kept."
    return notice(recipient).takeIf { it.length <= NOTICE_LIMIT } ?: notice(recipient.shortened(NOTICE_NAME_LIMIT))
}

/** The same for a quick reply: [label] tells which one, as taps after it can have been dropped. */
internal fun unconfirmedReplyNotice(label: String, recipient: String): String {
    fun notice(label: String, name: String) = "Delivery of $label to $name unconfirmed. Check its terminal before sending again."
    val whole = notice(label, recipient)
    if (whole.length <= NOTICE_LIMIT) return whole
    val name = recipient.shortened(NOTICE_NAME_LIMIT)
    return notice(label.shortened(NOTICE_LIMIT - notice("", name).length), name)
}

/** Why a message didn't go through, for its composer. */
internal fun Throwable.sendFailure(): String = message ?: "Couldn't send the message"

/** Cut between words, unless that leaves too little. */
private fun String.shortened(limit: Int): String {
    if (length <= limit) return this
    val cut = take(limit - 1).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }
    val words = if (this[cut.length] == ' ') cut else cut.substringBeforeLast(' ')
    return (if (words.length > limit / 2) words else cut).trimEnd(' ', '.', ',', ':', ';') + "…"
}

/** Six lines at 200% text on a phone of 320 × 640 dp, which are what fits over its keyboard. */
private const val NOTICE_LIMIT = 100
private const val NOTICE_NAME_LIMIT = 16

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

/** [failedMessageNotice] or [unconfirmedMessageNotice], for long enough to read it. */
internal suspend fun SnackbarHostState.showMessageFailed(recipient: String, error: Throwable, paneClosed: Boolean) {
    dropSentNotice()
    val notice = if (error is MessageUnconfirmedException) unconfirmedMessageNotice(recipient, paneClosed)
    else failedMessageNotice(recipient, error.sendFailure(), paneClosed)
    showSnackbar(notice, duration = SnackbarDuration.Long)
}
