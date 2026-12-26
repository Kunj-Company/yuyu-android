package com.twilighty.yuyu.di

import com.twilighty.yuyu.core.data.push.PushTokenSource
import com.twilighty.yuyu.push.FirebasePushTokenSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Push notifications: the phone's token comes from Firebase Cloud Messaging (when the build has its settings). */
@Module
@InstallIn(SingletonComponent::class)
abstract class PushModule {
    @Binds
    abstract fun bindsPushTokenSource(impl: FirebasePushTokenSource): PushTokenSource
}
