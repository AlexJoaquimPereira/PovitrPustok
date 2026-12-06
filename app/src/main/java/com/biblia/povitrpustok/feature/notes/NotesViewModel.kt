package com.biblia.povitrpustok.feature.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblia.povitrpustok.domain.model.NoteWithTags
import com.biblia.povitrpustok.domain.repository.AnnotationRepository
import com.biblia.povitrpustok.domain.repository.BookNameRepository
import com.biblia.povitrpustok.domain.repository.ReadingPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest

/**
 * Notes-screen state holder (S1-12): observes every active note with its
 * tags plus the tag list, applies the tag filter and the search query, and
 * resolves display names per the reading edition (F-12/F-13, same flow as
 * the Bookmarks screen).
 */
@HiltViewModel
class NotesViewModel @Inject constructor(
    private val annotations: AnnotationRepository,
    private val bookNames: BookNameRepository,
    private val readingPreferences: ReadingPreferencesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(NotesUiState())
    val uiState: StateFlow<NotesUiState> = _uiState.asStateFlow()

    private val selectedTagId = MutableStateFlow<String?>(null)
    private val query = MutableStateFlow("")

    init {
        viewModelScope.launch {
            readingPreferences.preferences
                .map { it.readingEditionId }
                .distinctUntilChanged()
                .collectLatest { editionId ->
                    _uiState.update { it.copy(editionId = editionId) }
                    combine(
                        annotations.observeNotesWithTags(),
                        annotations.observeTags(),
                        selectedTagId,
                        query
                    ) { notes, tags, tagId, queryText ->
                        NotesUiState(
                            notes = notes,
                            tags = tags,
                            selectedTagId = tagId,
                            query = queryText,
                            editionId = editionId
                        )
                    }.collectLatest { partial ->
                        // Emit immediately with catalog fallback names, then
                        // refine with corpus names (F-12, S5).
                        _uiState.value = partial.copy(isLoading = false)
                        val names = bookNames.displayNames(
                            partial.notes.map { it.note.bookId }.distinct(),
                            editionId
                        )
                        _uiState.update { state ->
                            if (state.notes == partial.notes) {
                                state.copy(bookNames = names)
                            } else {
                                state
                            }
                        }
                    }
                }
        }
    }

    /** Selects the filter tag, or null for every note. */
    fun selectTag(tagId: String?) {
        selectedTagId.value = tagId
    }

    /** Updates the search query. */
    fun setQuery(text: String) {
        query.value = text
    }

    /** Tombstones the note (S1-11 soft delete); the screen offers Undo. */
    fun deleteNote(note: NoteWithTags) {
        viewModelScope.launch {
            annotations.deleteNote(note.anchor)
        }
    }

    /**
     * F-09 Undo: re-saves the deleted note's exact body on its anchor. The
     * fresh timestamps are the merge semantics (newer-wins), the content is
     * what the user lost.
     */
    fun restoreNote(note: NoteWithTags) {
        viewModelScope.launch {
            annotations.saveNote(note.anchor, note.note.chapterNumber, note.body)
        }
    }
}
