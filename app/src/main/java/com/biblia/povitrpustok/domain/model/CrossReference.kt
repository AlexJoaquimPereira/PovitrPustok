package com.biblia.povitrpustok.domain.model

/**
 * Where one cross-reference row comes from (S1-07).
 *
 * [OPENBIBLE] rows are the CC BY 4.0 OpenBible.info dataset (primarily the
 * public-domain Treasury of Scripture Knowledge, refined by community
 * votes). [CURATED] rows are project-authored deuterocanon annotations,
 * released CC0; the OpenBible dataset covers only the 66-book Protestant
 * canon, so the seven deuterocanonical books are referenced exclusively by
 * curated rows.
 */
enum class CrossReferenceSource {
    OPENBIBLE,
    CURATED
}

/**
 * One resolved cross-reference (S1-08).
 *
 * [votes] is the upstream net crowd score (curated rows carry a fixed
 * relevance weight); results are ranked by it descending. [osisTarget] is
 * the reference in the dataset's own OSIS notation (e.g. `Ps.104.30`,
 * `Col.1.16-Col.1.17`) for diagnostics and display. [segments] are the
 * per-edition resolved targets as stable [VerseAnchor]s, split at chapter
 * boundaries in source order; empty lists never appear in results — a
 * reference whose target cannot be resolved in the current edition is
 * explicitly skipped by the resolver (S1-08 acceptance).
 */
data class CrossReference(
    val votes: Int,
    val source: CrossReferenceSource,
    val osisTarget: String,
    val segments: List<VerseAnchor>,
    /**
     * The edition's source chapter NUMBER for each [segments] entry, in the
     * same order — position would be meaningless to a reader. Filled by the
     * resolver from the chapter tables it already consulted; used for
     * edition-aware display labels ("Isaiah 45:18").
     */
    val chapterNumbers: List<Int> = emptyList()
)
