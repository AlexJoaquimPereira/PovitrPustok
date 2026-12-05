package com.biblia.povitrpustok.feature.reader

import com.biblia.povitrpustok.domain.model.BibleBook
import com.biblia.povitrpustok.domain.model.Chapter
import com.biblia.povitrpustok.domain.model.Heading
import com.biblia.povitrpustok.domain.model.Verse

/**
 * Immutable reader state (implementation plan §17, §48).
 *
 * Holds only what the reader needs to render: the selected book, the
 * current chapter plus its headings/verses, and the book's chapter list
 * (used by the chapter selector and previous/next boundaries). Book
 * introductions are shown by the separate book-introduction screen, not
 * the Reader (READER-03).
 *
 * Chapter identity is preserved exactly as the repository returns it:
 *  - [Chapter.id] internal identity
 *  - [Chapter.number] source/display number (not unique — e.g. Job)
 *  - [Chapter.position] source order used for navigation
 */
data class ReaderUiState(
    val book: BibleBook? = null,
    /**
     * Resolved display name for the loaded book (F-12): corpus title first,
     * catalog fallback. Used by the reader top bar so it is never blank.
     */
    val bookDisplayName: String = "",
    val chapter: Chapter? = null,
    val chapters: List<Chapter> = emptyList(),
    val headings: List<Heading> = emptyList(),
    val verses: List<Verse> = emptyList(),
    val isLoading: Boolean = false,
    /** Localized by the screen; the ViewModel never carries English (F-24). */
    val loadError: ReaderLoadError? = null,
    /**
     * Transient one-shot verse target (Phase 8): the id of the verse to
     * scroll to/highlight after the chapter loads. Consumed once by
     * [ReaderViewModel.onTargetApplied] so recomposition never re-scrolls.
     */
    val targetVerseId: Long? = null,
    /**
     * Temporary highlighted verse (Phase 8): set when the target is
     * applied, cleared after a short duration or on navigation. Purely
     * presentational — Bible content is never modified.
     */
    val highlightedVerseId: Long? = null,
    /** True when a target was requested but does not exist in this chapter. */
    val targetMissing: Boolean = false,
    /**
     * Ids of verses in the current chapter that are bookmarked (Phase 9).
     * Chapter-scoped, observed from the application database; the set is
     * a Set (not per-verse queries — no N+1).
     */
    val bookmarkedVerseIds: Set<Long> = emptySet(),
    /** The verse the bookmark action operates on (Phase 9): the applied
     * navigation target. Distinct from the transient [highlightedVerseId].
     */
    val selectedVerseId: Long? = null,
    /**
     * Optional requested passage (corrective phase Issue 5): when set, the
     * Reader displays only that passage instead of the whole chapter.
     */
    val passage: ReaderPassage? = null,
    /** Non-empty only for non-continuous/cross-chapter references. */
    val passageChapters: List<ReaderChapterPassage> = emptyList(),
    /**
     * The edition whose text was actually loaded (S1-09): the resolved
     * edition id, not the possibly-blank route argument. The related-verses
     * panel queries references in this edition.
     */
    val editionId: String = "",
    /**
     * Cross-references outgoing from the selected verse (S1-09), ranked by
     * votes. Null while nothing was loaded yet (or a new load started);
     * empty means the verse has no references — or the build carries no
     * xref asset, which reads the same to the reader.
     */
    val relatedVerses: List<RelatedVerseUi>? = null,
    /**
     * The heading whose section's parallel passages are shown (S1-10), with
     * the resolved rows in [parallelVerses] (same null/empty semantics as
     * [relatedVerses]). One parallel sheet at a time.
     */
    val parallelHeadingId: Long? = null,
    val parallelVerses: List<RelatedVerseUi>? = null
) {

    /** Previous is available only inside the book (position-based). */
    val canGoPrevious: Boolean
        get() = chapter != null &&
            chapters.isNotEmpty() &&
            chapter!!.position > chapters.first().position

    /** Next is available only inside the book (position-based). */
    val canGoNext: Boolean
        get() = chapter != null &&
            chapters.isNotEmpty() &&
            chapter!!.position < chapters.last().position
}
