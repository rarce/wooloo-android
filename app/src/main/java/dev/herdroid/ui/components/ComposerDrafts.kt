package dev.herdroid.ui.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.connection.SnapshotHealth
import dev.herdroid.data.RemoteContextKey
import dev.herdroid.data.remoteContextKey
import dev.herdroid.herdr.SessionSnapshot
import kotlinx.coroutines.flow.combine
import java.io.File

/**
 * The pane a draft is for. Pane ids are only unique within one herdr session, so [context] is the
 * machine and session its snapshot came from, not what the profile says now.
 */
internal data class DraftKey(val hostId: String, val context: RemoteContextKey?, val paneId: String)

/** [context] is this connection's [HerdrConnection.remoteContext]; before the first one, the profile's is next. */
internal fun HerdrConnection.draftKey(context: RemoteContextKey?, paneId: String) =
    DraftKey(profile.id, context ?: profile.remoteContextKey(), paneId)

/** What a composer holds until it is sent: it outlives the sheet, which can be closed by accident. */
@Stable
class ComposerDraft {
    val text = TextFieldState()
    val images = mutableStateListOf<File>()
    /** Images still being copied; they join [images] even if the sheet closes meanwhile. */
    var preparing by mutableIntStateOf(0)
    val uploads = AttachmentUploads()
    /** Being sent, which goes on if the sheet closes: opened again, it must not send twice. */
    var sending by mutableStateOf(false)
        private set
    /** Its pane is gone. A sheet or a send still using it keeps what it holds until it ends. */
    var paneClosed by mutableStateOf(false)
        private set

    /** The terminal it was written for, once known: herdr could give a closed pane's id to a new one. */
    internal var terminalId = ""
    /** Whether a snapshot has shown its pane: one just created by a split isn't in it yet. */
    internal var paneSeen = false
    private var sheets = 0
    private var discarded = false

    /** Adds a prepared image, which may come after the sheet closed or even after the pane did. */
    fun add(image: File) {
        if (discarded) image.delete() else images += image
    }

    internal fun sheetOpened() { sheets++ }
    internal fun sheetClosed() { sheets--; discardIfUnused() }
    internal fun sendStarted() { sending = true }
    internal fun sendEnded() { sending = false; discardIfUnused() }
    internal fun paneClosed() { paneClosed = true; discardIfUnused() }

    private fun discardIfUnused() {
        if (!paneClosed || sheets > 0 || sending) return
        discarded = true
        images.forEach { it.delete() }
        images.clear()
    }
}

/** Every pane's draft, in memory only: a draft can hold secrets. Used from the main thread. */
internal class ComposerDrafts {
    private val drafts = HashMap<DraftKey, ComposerDraft>()

    /**
     * The draft of the pane [key], unless it was for another terminal than [terminalId]: null when
     * that isn't known now, empty when herdr doesn't say.
     */
    fun of(key: DraftKey, terminalId: String? = null): ComposerDraft {
        drafts[key]?.let { note(key, it, terminalId) }
        return drafts.getOrPut(key) { ComposerDraft() }.also { note(key, it, terminalId) }
    }

    /** The pane of [draft] is open, on [terminalId] (as in [of]). Another terminal retires the draft. */
    fun note(key: DraftKey, draft: ComposerDraft, terminalId: String?) {
        if (terminalId == null || drafts[key] !== draft) return
        if (isAnother(draft.terminalId, terminalId)) return retire(key)
        draft.paneSeen = true
        if (terminalId.isNotEmpty()) draft.terminalId = terminalId
    }

    /** Retires the drafts of a session's closed panes, given its open [panes] and their terminal ids. */
    fun retainPanes(hostId: String, context: RemoteContextKey, panes: Map<String, String>) {
        drafts.entries.filter { it.key.hostId == hostId && it.key.context == context }.forEach { (key, draft) ->
            val terminalId = panes[key.paneId]
            if (terminalId != null) note(key, draft, terminalId) else if (draft.paneSeen) retire(key)
        }
    }

    /** Retires everything written for a machine that was removed. */
    fun discardHost(hostId: String) = drafts.keys.filter { it.hostId == hostId }.forEach { retire(it) }

    /** No pane gets this draft again. */
    private fun retire(key: DraftKey) {
        drafts.remove(key)?.paneClosed()
    }

    /** The files the drafts still need. */
    val images: Set<File> get() = drafts.values.flatMapTo(HashSet()) { it.images }

    companion object {
        /** The app's drafts, shared by the space and terminal screens. */
        val shared = ComposerDrafts()
    }
}

/** Whether a pane's terminal changed: a blank id says nothing. */
private fun isAnother(known: String, current: String) =
    known.isNotEmpty() && current.isNotEmpty() && known != current

/** Discards the drafts of panes that [connection]'s session no longer has, while a session screen shows it. */
@Composable
internal fun DiscardClosedPaneDrafts(connection: HerdrConnection, drafts: ComposerDrafts) {
    LaunchedEffect(connection, drafts) {
        combine(connection.snapshot, connection.snapshotHealth, connection.status, connection.remoteContext) { _, _, _, _ -> }
            .collect { connection.openPanes()?.let { drafts.retainPanes(connection.profile.id, it.context, it.terminals) } }
    }
}

/** The panes a session has open now, with their terminal ids. */
internal class OpenPanes(val context: RemoteContextKey, val terminals: Map<String, String>)

/** Null when what is known may be old or incomplete. */
internal fun HerdrConnection.openPanes(): OpenPanes? {
    // Read one by one, in this order: a fresh snapshot is stored before it is marked so, and a new
    // context comes after both were reset. An unchanged context means all of it is that context's.
    val context = remoteContext.value ?: return null
    val terminals = openPanes(status.value, snapshotHealth.value, snapshot.value) ?: return null
    return if (remoteContext.value == context) OpenPanes(context, terminals) else null
}

internal fun openPanes(status: ConnectionStatus, health: SnapshotHealth, snapshot: SessionSnapshot?): Map<String, String>? {
    if (status != ConnectionStatus.Connected || health.stale || snapshot == null || snapshot.layoutUnreadable) return null
    return snapshot.agents.associate { it.paneId to it.terminalId } + snapshot.panes.associate { it.paneId to it.terminalId }
}

/** [openPanes] for a composable, or null when they aren't [context]'s. */
@Composable
internal fun rememberOpenPanes(connection: HerdrConnection, context: RemoteContextKey?): Map<String, String>? {
    val status by connection.status.collectAsState()
    val health by connection.snapshotHealth.collectAsState()
    val snapshot by connection.snapshot.collectAsState()
    return remember(connection, context, status, health, snapshot) {
        connection.openPanes()?.takeIf { it.context == context }?.terminals
    }
}

/**
 * Fails if the pane [key] isn't on [terminalId] any more, which was read when its message was sent:
 * uploading its images can take long enough for the pane to close or the machine to change.
 */
internal fun HerdrConnection.checkStillOpen(key: DraftKey, terminalId: String?) {
    val sameSession = draftKey(remoteContext.value, key.paneId) == key
    check(sameSession && stillOpen(key.paneId, terminalId, openPanes()?.terminals)) {
        "This pane changed before your message went out, so it wasn't sent."
    }
}

/** Whether [paneId] is still on [terminalId], as far as the open [panes] tell. */
internal fun stillOpen(paneId: String, terminalId: String?, panes: Map<String, String>?): Boolean {
    if (terminalId == null || panes == null) return true
    val current = panes[paneId] ?: return false
    return !isAnother(terminalId, current)
}
