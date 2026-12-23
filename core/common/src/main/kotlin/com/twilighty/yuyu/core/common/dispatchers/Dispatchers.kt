package com.twilighty.yuyu.core.common.dispatchers

import com.twilighty.yuyu.core.common.diagnostics.UnexpectedFailures
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

enum class YuyuDispatcher { Default, IO }

@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class Dispatcher(val dispatcher: YuyuDispatcher)

/** Process-wide scope for work that must outlive a screen (e.g. sign-out cleanup). */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object DispatchersModule {
    @Provides
    @Dispatcher(YuyuDispatcher.IO)
    fun providesIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @Dispatcher(YuyuDispatcher.Default)
    fun providesDefaultDispatcher(): CoroutineDispatcher = Dispatchers.Default

    @Provides
    @Singleton
    @ApplicationScope
    fun providesApplicationScope(
        @Dispatcher(YuyuDispatcher.Default) dispatcher: CoroutineDispatcher,
    ): CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher + LoggingExceptionHandler)
}

/**
 * Fire-and-forget work in the application scope (refreshing the ticket cache
 * after a check-in, the sign-out cleanup) must never take the whole app down in
 * release builds: an unexpected failure (a full disk under Room, a Keystore
 * hiccup) is logged and that one job ends. Debug builds crash instead, through
 * the thread's default handler, so such bugs are not hidden during development.
 */
val LoggingExceptionHandler = CoroutineExceptionHandler { _, throwable ->
    UnexpectedFailures.log("Background work failed", throwable)
    if (UnexpectedFailures.strict) {
        val thread = Thread.currentThread()
        thread.uncaughtExceptionHandler?.uncaughtException(thread, throwable) ?: throw throwable
    }
}
