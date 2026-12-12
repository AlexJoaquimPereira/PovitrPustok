package com.biblia.povitrpustok.testutil

import com.biblia.povitrpustok.domain.repository.SearchHistoryRepository
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory [SearchHistoryRepository] for ViewModel tests. It mirrors the
 * real ordering and de-duplication rules without touching preferences.
 */
class FakeSearchHistoryRepository(
    initial: List<String> = emptyList()
) : SearchHistoryRepository {

    private val state = MutableStateFlow(initial)
    override val queries: StateFlow<List<String>> = state.asStateFlow()

    /** Every non-blank raw query passed to [record], including repeats. */
    val recorded = mutableListOf<String>()

    override fun record(rawQuery: String) {
        val query = rawQuery.trim().replace(Regex("\\s+"), " ")
        if (query.isEmpty()) return
        recorded += rawQuery
        val key = query.lowercase(Locale.ROOT)
        state.value = (listOf(query) + state.value.filterNot {
            it.lowercase(Locale.ROOT) == key
        }).take(10)
    }

    override fun clear() {
        state.value = emptyList()
    }
}
