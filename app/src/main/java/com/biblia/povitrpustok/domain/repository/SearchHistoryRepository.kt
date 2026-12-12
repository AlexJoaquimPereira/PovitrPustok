package com.biblia.povitrpustok.domain.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Recent search queries (S1-14): a small, local-only list, most recent first.
 *
 * The contract is deliberately narrow — no accounts, no sync, no Room. The
 * implementation persists the list in app-private preferences so it survives
 * process death and a device restart. Recording a query trims and collapses
 * whitespace, moves an existing query (ignoring case) to the front, and keeps
 * at most ten entries; blank input is ignored. History is a convenience, so a
 * damaged stored value must read as an empty history, never a crash.
 */
interface SearchHistoryRepository {

    /** Most recent first; at most ten entries. */
    val queries: StateFlow<List<String>>

    /** Records [rawQuery] as the most recent search, if it is not blank. */
    fun record(rawQuery: String)

    /** Removes every stored query. */
    fun clear()

    companion object {
        /**
         * A history that never records anything: the ViewModel default for
         * tests and previews that do not care about recent searches.
         */
        val NONE: SearchHistoryRepository = object : SearchHistoryRepository {
            private val empty = MutableStateFlow<List<String>>(emptyList())
            override val queries: StateFlow<List<String>> = empty.asStateFlow()
            override fun record(rawQuery: String) = Unit
            override fun clear() = Unit
        }
    }
}
