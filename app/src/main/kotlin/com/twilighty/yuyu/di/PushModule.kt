package com.twilighty.yuyu.di

import com.twilighty.yuyu.core.data.push.PulledNotificationPresenter
import com.twilighty.yuyu.push.PushNotifier
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Notifications pulled from the server are posted by [PushNotifier]. */
@Module
@InstallIn(SingletonComponent::class)
abstract class PushModule {
    @Binds
    abstract fun bindsPulledNotificationPresenter(impl: PushNotifier): PulledNotificationPresenter
}
