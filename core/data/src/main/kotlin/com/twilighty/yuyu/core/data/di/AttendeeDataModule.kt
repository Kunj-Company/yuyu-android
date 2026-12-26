package com.twilighty.yuyu.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.twilighty.yuyu.core.data.repository.AgendaCache
import com.twilighty.yuyu.core.data.repository.AgendaCacheCleaner
import com.twilighty.yuyu.core.data.repository.AgendaPrefs
import com.twilighty.yuyu.core.data.repository.AgendaRepository
import com.twilighty.yuyu.core.data.repository.AgendaRepositoryImpl
import com.twilighty.yuyu.core.data.repository.DataStoreAgendaCache
import com.twilighty.yuyu.core.data.repository.FollowingRepository
import com.twilighty.yuyu.core.data.repository.FollowingRepositoryImpl
import com.twilighty.yuyu.core.data.repository.MyTeamRepository
import com.twilighty.yuyu.core.data.repository.MyTeamRepositoryImpl
import com.twilighty.yuyu.core.data.session.LocalDataCleaner
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton

/** Attendee data: my team, personal agenda and following organisations. */
@Module
@InstallIn(SingletonComponent::class)
abstract class AttendeeDataModule {
    @Binds abstract fun bindsMyTeamRepository(impl: MyTeamRepositoryImpl): MyTeamRepository
    @Binds abstract fun bindsAgendaRepository(impl: AgendaRepositoryImpl): AgendaRepository
    @Binds abstract fun bindsAgendaCache(impl: DataStoreAgendaCache): AgendaCache
    @Binds abstract fun bindsFollowingRepository(impl: FollowingRepositoryImpl): FollowingRepository

    @Binds @IntoSet abstract fun bindsMyTeamCleaner(impl: MyTeamRepositoryImpl.Cleaner): LocalDataCleaner
    @Binds @IntoSet abstract fun bindsAgendaCacheCleaner(impl: AgendaCacheCleaner): LocalDataCleaner
    @Binds @IntoSet abstract fun bindsFollowingCleaner(impl: FollowingRepositoryImpl.Cleaner): LocalDataCleaner

    companion object {
        @Provides
        @Singleton
        @AgendaPrefs
        fun providesAgendaPrefs(@ApplicationContext context: Context): DataStore<Preferences> =
            // A corrupt file is replaced with an empty one (no offline agendas) instead of crashing.
            PreferenceDataStoreFactory.create(corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }) {
                context.preferencesDataStoreFile("yuyu_agenda")
            }
    }
}
