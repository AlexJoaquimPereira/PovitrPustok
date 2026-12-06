package com.biblia.povitrpustok.feature.reader

import com.biblia.povitrpustok.domain.model.VerseAnchor

/**
 * One-shot reader events consumed by the screen (never stored in
 * [ReaderUiState], so recomposition cannot replay them).
 */
sealed interface ReaderEvent {

    /**
     * A long-press bookmark toggle completed. [added] says whether the verse
     * is now bookmarked; the screen confirms it with a snackbar whose action
     * toggles the same verse back (F-09).
     */
    data class BookmarkChanged(
        val anchor: VerseAnchor,
        val chapterNumber: Int,
        /** True when the toggle added the bookmark; false when it removed it. */
        val added: Boolean,
        /** Resolved name at toggle time, so a queued confirmation cannot be relabelled by later navigation. */
        val bookName: String
    ) : ReaderEvent

    /**
     * A note was saved (created or edited, S1-12). Pure confirmation — the
     * visible editor already showed the body, so no undo is offered.
     */
    data class NoteSaved(
        val chapterNumber: Int,
        val verseNumber: Int,
        val bookName: String
    ) : ReaderEvent

    /**
     * A note was deleted (S1-12). Destructive: the snackbar's action
     * re-saves [body] through [com.biblia.povitrpustok.feature.reader.
     * ReaderViewModel.undoNoteDelete], which is why the [anchor] and the
     * body travel in the event rather than being re-read from the (now
     * tombstoned) row.
     */
    data class NoteDeleted(
        val anchor: VerseAnchor,
        val chapterNumber: Int,
        val verseNumber: Int,
        val body: String,
        val bookName: String
    ) : ReaderEvent

    /**
     * A highlight was removed (S1-12). Destructive: [previousColor] lets
     * the snackbar's action re-set exactly the colour that was there, on
     * the same [anchor].
     */
    data class HighlightRemoved(
        val anchor: VerseAnchor,
        val chapterNumber: Int,
        val verseNumber: Int,
        val previousColor: Int,
        val bookName: String
    ) : ReaderEvent
}
