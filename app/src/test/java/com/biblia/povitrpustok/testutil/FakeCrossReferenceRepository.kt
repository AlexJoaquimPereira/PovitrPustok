package com.biblia.povitrpustok.testutil

import com.biblia.povitrpustok.domain.model.CrossReference
import com.biblia.povitrpustok.domain.model.VerseAnchor
import com.biblia.povitrpustok.domain.repository.CrossReferenceRepository

/**
 * Configurable [CrossReferenceRepository] fake for ViewModel tests: returns
 * the given references and records every call (anchor, edition, count).
 */
class FakeCrossReferenceRepository(
    var refs: List<CrossReference> = emptyList()
) : CrossReferenceRepository {

    var calls: Int = 0
        private set
    var lastAnchor: VerseAnchor? = null
        private set
    var lastEditionId: String? = null
        private set

    override suspend fun refsFrom(anchor: VerseAnchor, editionId: String): List<CrossReference> {
        calls++
        lastAnchor = anchor
        lastEditionId = editionId
        return refs
    }
}
