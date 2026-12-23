package com.twilighty.yuyu.feature.attendee.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.twilighty.yuyu.core.data.session.LocalDataCleaner
import com.twilighty.yuyu.feature.attendee.common.AndroidCertificateStore
import com.twilighty.yuyu.feature.attendee.common.CertificateStore
import com.twilighty.yuyu.feature.attendee.reminders.AndroidNotificationPermission
import com.twilighty.yuyu.feature.attendee.reminders.DataStoreReminderPreferences
import com.twilighty.yuyu.feature.attendee.reminders.NotificationPermission
import com.twilighty.yuyu.feature.attendee.reminders.ReminderPreferences
import com.twilighty.yuyu.feature.attendee.reminders.ReminderCleaner
import com.twilighty.yuyu.feature.attendee.reminders.ReminderWork
import com.twilighty.yuyu.feature.attendee.reminders.WorkManagerReminderWork
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Qualifier
import javax.inject.Singleton

/** The attendee module's own (non-secret) preferences. */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class AttendeePrefs

@Module
@InstallIn(SingletonComponent::class)
object AttendeeProvidesModule {
    @Provides
    @Singleton
    @AttendeePrefs
    fun providesAttendeePrefs(@ApplicationContext context: Context): DataStore<Preferences> =
        // A corrupt file is replaced with an empty one instead of crashing every read.
        PreferenceDataStoreFactory.create(corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }) {
            context.preferencesDataStoreFile("yuyu_attendee")
        }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AttendeeBindsModule {
    @Binds abstract fun bindsReminderWork(impl: WorkManagerReminderWork): ReminderWork
    @Binds abstract fun bindsReminderPreferences(impl: DataStoreReminderPreferences): ReminderPreferences
    @Binds abstract fun bindsNotificationPermission(impl: AndroidNotificationPermission): NotificationPermission
    @Binds abstract fun bindsCertificateStore(impl: AndroidCertificateStore): CertificateStore
    @Binds @IntoSet abstract fun bindsReminderCleaner(impl: ReminderCleaner): LocalDataCleaner
}
