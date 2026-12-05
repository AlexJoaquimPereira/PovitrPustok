package com.biblia.povitrpustok.feature.reader

import com.biblia.povitrpustok.domain.model.CrossReference
import com.biblia.povitrpustok.domain.model.ReaderDestination
import com.biblia.povitrpustok.domain.model.ReaderPassageSpec

/**
 * One row of the related-verses panel (S1-09): a resolved cross-reference
 * with its edition-aware display label ("Isaiah 45:18-20") and whether it
 * crosses the testament boundary (the panel's emphasis filter).
 */
data class RelatedVerseUi(
    val display: String,
    val crossTestament: Boolean,
    val reference: CrossReference
)

/**
 * The reader route for one panel row (S1-09): a single-segment target opens
 * the whole chapter and highlights its verse (the bookmark precedent —
 * [ReaderDestination.targetVerseNumber]); a multi-segment target within ONE
 * book opens passage mode (`passages`, the Daily-Reading/reference
 * precedent). The 18 upstream cross-book ranges have segments in two
 * different books and the reader route is single-book, so they jump to
 * their first segment instead — the row's own display label keeps listing
 * both ends.
 */
fun RelatedVerseUi.toReaderDestination(): ReaderDestination {
    val segments = reference.segments
    val singleBook = segments.all { it.bookId == segments.first().bookId }
    return if (segments.size == 1 || !singleBook) {
        val segment = segments.first()
        ReaderDestination(
            bookId = segment.bookId,
            chapterPosition = segment.chapterPosition,
            targetVerseNumber = segment.verseStart
        )
    } else {
        val first = segments.first()
        ReaderDestination(
            bookId = first.bookId,
            chapterPosition = first.chapterPosition,
            passages = segments.map { segment ->
                ReaderPassageSpec(
                    chapterPosition = segment.chapterPosition,
                    verseStart = segment.verseStart,
                    verseEnd = segment.verseEnd
                )
            }
        )
    }
}
