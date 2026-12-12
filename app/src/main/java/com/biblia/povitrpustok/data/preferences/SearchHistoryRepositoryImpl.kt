package com.biblia.povitrpustok.data.preferences

import android.content.Context
import android.content.SharedPreferences
import com.biblia.povitrpustok.domain.repository.SearchHistoryRepository
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [SearchHistoryRepository] over app-private [SharedPreferences] (S1-14).
 *
 * The list is stored as a small JSON array under one key. A malformed value
 * is treated as an empty history: search must never fail to open because a
 * convenience cache was damaged. Writes use `apply` — the in-memory value is
 * updated synchronously and the disk write is left to the framework.
 */
@Singleton
class SearchHistoryRepositoryImpl @Inject constructor(
    @ApplicationContext context: Context
) : SearchHistoryRepository {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    private val _queries = MutableStateFlow(read())
    override val queries: StateFlow<List<String>> = _queries.asStateFlow()

    override fun record(rawQuery: String) {
        val query = normalize(rawQuery)
        if (query.isEmpty()) return

        val current = _queries.value
        val key = query.lowercase(Locale.ROOT)
        val next = (listOf(query) + current.filterNot { it.lowercase(Locale.ROOT) == key })
            .take(MAX_ENTRIES)
        if (next == current) return

        _queries.value = next
        prefs.edit().putString(KEY_QUERIES, gson.toJson(next)).apply()
    }

    override fun clear() {
        if (_queries.value.isEmpty()) return
        _queries.value = emptyList()
        prefs.edit().remove(KEY_QUERIES).apply()
    }

    private fun read(): List<String> {
        val json = prefs.getString(KEY_QUERIES, null) ?: return emptyList()
        val stored = runCatching {
            gson.fromJson(json, Array<String>::class.java)?.toList()
        }.getOrNull() ?: return emptyList()

        return stored
            .map(::normalize)
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(MAX_ENTRIES)
    }

    private fun normalize(value: String): String =
        WHITESPACE.replace(value.trim(), " ").trim()

    companion object {
        const val FILE_NAME = "povitr_pustok_search"
        const val KEY_QUERIES = "queries"
        const val MAX_ENTRIES = 10

        private val WHITESPACE = Regex("\\s+")
    }
}
