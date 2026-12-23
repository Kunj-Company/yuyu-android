package com.twilighty.yuyu

import android.app.Application
import android.os.StrictMode
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.twilighty.yuyu.core.data.sync.OfflineCheckInGuard
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import javax.inject.Provider

@HiltAndroidApp
class YuyuApplication : Application(), Configuration.Provider, SingletonImageLoader.Factory {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    /** The Coil loader built on the authed OkHttp client (see NetworkModule). */
    @Inject
    lateinit var imageLoader: Provider<ImageLoader>

    /** Keeps offline guest lists and queued check-ins with the account they belong to. */
    @Inject
    lateinit var offlineCheckInGuard: OfflineCheckInGuard

    override fun onCreate() {
        super.onCreate()
        offlineCheckInGuard.start()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun newImageLoader(context: PlatformContext): ImageLoader = imageLoader.get()

    override fun onCreate() {
        if (BuildConfig.DEBUG) {
            // Debug builds log (never crash on) disk or network work on the main thread and
            // leaked closeables, so they show up in logcat under "StrictMode" while testing.
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder().detectLeakedClosableObjects().detectLeakedSqlLiteObjects().penaltyLog().build(),
            )
        }
        super.onCreate()
    }
}
