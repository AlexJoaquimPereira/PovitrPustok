package com.biblia.povitrpustok.data.di

import com.biblia.povitrpustok.data.preferences.SearchHistoryRepositoryImpl
import com.biblia.povitrpustok.data.preferences.SharedPreferencesReadingPreferencesRepository
import com.biblia.povitrpustok.domain.repository.ReadingPreferencesRepository
import com.biblia.povitrpustok.domain.repository.SearchHistoryRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** F-15: the persisted reading preferences, one instance per process. */
@Module
@InstallIn(SingletonComponent::class)
abstract class PreferencesModule {

    @Binds
    @Singleton
    abstract fun bindReadingPreferencesRepository(
        implementation: SharedPreferencesReadingPreferencesRepository
    ): ReadingPreferencesRepository

    /** S1-14: recent search queries, app-private preferences (no Room). */
    @Binds
    @Singleton
    abstract fun bindSearchHistoryRepository(
        implementation: SearchHistoryRepositoryImpl
    ): SearchHistoryRepository
}
