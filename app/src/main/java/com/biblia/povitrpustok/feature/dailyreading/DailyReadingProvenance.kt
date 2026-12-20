package com.biblia.povitrpustok.feature.dailyreading

import com.biblia.povitrpustok.domain.model.LiturgicalDay

/** How a bundled calendar row describes its own source check. */
enum class DailyProvenanceStatus {
    /** The pack marks the row as checked against its cited public sources. */
    CHECKED,

    /** The pack explicitly marks the row as not checked. */
    NOT_CHECKED,

    /** A pack source id carried no verification flag (defensive). */
    UNSPECIFIED
}

/**
 * The source line shown on a bundled-pack day (C1-11).
 *
 * Only pack rows carry [LiturgicalDay.source]; API/Room fallback days have a
 * null source and show no pack claim. Unknown future source ids are shown
 * verbatim rather than hidden or renamed.
 */
data class DailyProvenance(
    val sourceLabel: String,
    val status: DailyProvenanceStatus
)

object DailyReadingProvenance {

    fun of(day: LiturgicalDay): DailyProvenance? {
        val sourceId = day.source?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return DailyProvenance(
            sourceLabel = sourceLabel(sourceId),
            status = when (day.verified) {
                true -> DailyProvenanceStatus.CHECKED
                false -> DailyProvenanceStatus.NOT_CHECKED
                null -> DailyProvenanceStatus.UNSPECIFIED
            }
        )
    }

    fun sourceLabel(sourceId: String): String = when (sourceId) {
        "ccbi-ordo-2027" -> "CCBI Ordo 2027"
        "goa-overlay" -> "Goa and Daman particular calendar"
        else -> sourceId
    }
}
