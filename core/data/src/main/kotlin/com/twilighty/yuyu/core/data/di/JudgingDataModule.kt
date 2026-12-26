package com.twilighty.yuyu.core.data.di

import com.twilighty.yuyu.core.data.repository.JudgingRepository
import com.twilighty.yuyu.core.data.repository.JudgingRepositoryImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** The judge workspace's repository (kept apart from [DataBindsModule] so feature work merges cleanly). */
@Module
@InstallIn(SingletonComponent::class)
abstract class JudgingDataModule {
    @Binds abstract fun bindsJudgingRepository(impl: JudgingRepositoryImpl): JudgingRepository
}
