package dev.herdroid.ui.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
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
}

/** Every pane's draft, in memory only: a draft can hold secrets. Used from the main thread. */
class ComposerDrafts {
    private val drafts = HashMap<DraftKey, ComposerDraft>()

    fun of(key: DraftKey): ComposerDraft = drafts.getOrPut(key) { ComposerDraft() }

    /** The files the drafts still need. */
    val images: Set<File> get() = drafts.values.flatMapTo(HashSet()) { it.images }

    companion object {
        /** The app's drafts, shared by the space and terminal screens. */
        val shared = ComposerDrafts()
    }
}
