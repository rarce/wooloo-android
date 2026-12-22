package dev.herdroid.ui.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.connection.HerdrConnection
import dev.herdroid.connection.SnapshotHealth
import dev.herdroid.herdr.SessionSnapshot
import kotlinx.coroutines.flow.combine
import java.io.File

/** The pane a draft is for. Pane ids are only unique within one herdr session of a machine. */
data class DraftKey(val hostId: String, val session: String, val paneId: String)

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

    /** The terminal it was written for, once known: herdr could give a closed pane's id to a new one. */
    internal var terminalId = ""
    /** Whether a snapshot has shown its pane: one just created by a split isn't in it yet. */
    internal var paneSeen = false
    private var discarded = false

    /** Adds a prepared image, which may come after the sheet closed or even after the pane did. */
    fun add(image: File) {
        if (discarded) image.delete() else images += image
    }

    internal fun discard() {
        discarded = true
        images.forEach { it.delete() }
        images.clear()
    }
}

/** Every pane's draft, in memory only: a draft can hold secrets. Used from the main thread. */
class ComposerDrafts {
    private val drafts = HashMap<DraftKey, ComposerDraft>()

    /** The draft of the pane [key], unless it was for another terminal than [terminalId] (empty: not known now). */
    fun of(key: DraftKey, terminalId: String = ""): ComposerDraft {
        drafts[key]?.let { if (isAnother(it.terminalId, terminalId)) discard(key) }
        return drafts.getOrPut(key) { ComposerDraft() }.also { if (terminalId.isNotEmpty()) it.terminalId = terminalId }
    }

    /** Discards the drafts of a session's closed panes, given its open [panes] and their terminal ids. */
    fun retainPanes(hostId: String, session: String, panes: Map<String, String>) {
        drafts.entries.filter { it.key.hostId == hostId && it.key.session == session }.forEach { (key, draft) ->
            val terminalId = panes[key.paneId]
            when {
                terminalId == null -> if (draft.paneSeen) discard(key)
                isAnother(draft.terminalId, terminalId) -> discard(key)
                else -> {
                    draft.paneSeen = true
                    if (terminalId.isNotEmpty()) draft.terminalId = terminalId
                }
            }
        }
    }

    /** Discards everything written for a machine that was removed. */
    fun discardHost(hostId: String) = drafts.keys.filter { it.hostId == hostId }.forEach(::discard)

    private fun isAnother(known: String, current: String) =
        known.isNotEmpty() && current.isNotEmpty() && known != current

    private fun discard(key: DraftKey) {
        drafts.remove(key)?.discard()
    }

    /** The files the drafts still need. */
    val images: Set<File> get() = drafts.values.flatMapTo(HashSet()) { it.images }

    companion object {
        /** The app's drafts, shared by the space and terminal screens. */
        val shared = ComposerDrafts()
    }
}

/** Discards the drafts of panes that [connection]'s session no longer has, while a session screen shows it. */
@Composable
internal fun DiscardClosedPaneDrafts(connection: HerdrConnection, drafts: ComposerDrafts) {
    LaunchedEffect(connection, drafts) {
        combine(connection.snapshot, connection.snapshotHealth, connection.status) { _, _, _ -> }.collect {
            // Read again, health before snapshot: a fresh snapshot is stored before it is marked so,
            // while the combined values could pair that mark with the snapshot from before a reconnect.
            openPanes(connection.status.value, connection.snapshotHealth.value, connection.snapshot.value)
                ?.let { drafts.retainPanes(connection.profile.id, connection.profile.session, it) }
        }
    }
}

/** The open panes and their terminal ids, or null when what is known may be old or incomplete. */
internal fun openPanes(status: ConnectionStatus, health: SnapshotHealth, snapshot: SessionSnapshot?): Map<String, String>? {
    if (status != ConnectionStatus.Connected || health.stale || snapshot == null || snapshot.layoutUnreadable) return null
    return snapshot.agents.associate { it.paneId to it.terminalId } + snapshot.panes.associate { it.paneId to it.terminalId }
}
