package com.biblia.povitrpustok.domain.repository

import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.CrossReference
import com.biblia.povitrpustok.domain.model.VerseAnchor

/**
 * Cross-references for verse addresses (S1-08).
 *
 * The bundled `xrefs.sqlite` asset holds the OpenBible.info dataset (CC BY
 * 4.0; see About > Cross-references) plus project-curated deuterocanon
 * annotations. References are stored in the dataset's OSIS/KJV
 * versification; this repository resolves them against the corpus schema —
 * chapters by `position` (source numbers repeat in Job), verses by
 * `verse_start <= v <= COALESCE(verse_end, verse_start)`, ranges split at
 * chapter boundaries — and returns stable [VerseAnchor] targets for the
 * requested edition.
 *
 * Resolution is best-effort across numbering differences by design: a
 * reference whose target chapter number or verse does not exist in the
 * requested edition (e.g. the DRA Vulgate Psalm numbering, the WEBC Greek
 * Esther/Daniel chapters) is explicitly skipped rather than resolved to a
 * wrong address. Every reference in the asset therefore either resolves or
 * is skipped; callers never see unresolved targets.
 */
interface CrossReferenceRepository {

    /**
     * Cross-references outgoing from the verse range covered by [anchor],
     * in the edition [editionId], ranked by votes descending.
     *
     * Returns an empty list when the verse has no references, when the
     * edition is unknown, or when this build carries no xref asset (the
     * feature is generated tooling output and may legitimately be absent
     * from a development build). Corrupt data propagates as typed
     * [com.biblia.povitrpustok.core.result] exceptions.
     */
    suspend fun refsFrom(
        anchor: VerseAnchor,
        editionId: String = BibleEditions.KONKANI_ID
    ): List<CrossReference>

    /**
     * Cross-references outgoing from the verse range
     * [verseStart]..[verseEnd] of one chapter (S1-10): the section-level
     * query behind parallel passages. Targets are deduplicated by address
     * keeping the highest votes, ranked votes-descending, capped at
     * [limit]. Same resolution and skip rules as [refsFrom].
     */
    suspend fun refsFromRange(
        bookId: String,
        chapterPosition: Int,
        verseStart: Int,
        verseEnd: Int,
        editionId: String = BibleEditions.KONKANI_ID,
        limit: Int = 50
    ): List<CrossReference>

    companion object {
        /**
         * A repository that always resolves to no references. ViewModels
         * take it as a constructor default so callers without the feature
         * (or test fakes) need no extra wiring; production binds the real
         * implementation in the DI module.
         */
        val NONE: CrossReferenceRepository = object : CrossReferenceRepository {
            override suspend fun refsFrom(
                anchor: VerseAnchor,
                editionId: String
            ): List<CrossReference> = emptyList()

            override suspend fun refsFromRange(
                bookId: String,
                chapterPosition: Int,
                verseStart: Int,
                verseEnd: Int,
                editionId: String,
                limit: Int
            ): List<CrossReference> = emptyList()
        }
    }
}
