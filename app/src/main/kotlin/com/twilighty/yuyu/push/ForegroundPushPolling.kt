package com.twilighty.yuyu.push

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.twilighty.yuyu.core.common.dispatchers.ApplicationScope
import com.twilighty.yuyu.core.data.push.PushPollLoop
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs [PushPollLoop] while the app is in the foreground: it starts (with an
 * immediate fetch) whenever the app resumes and stops when it goes to the
 * background, where the periodic work takes over. A process WorkManager
 * started in the background never resumes, so it never polls.
 */
@Singleton
class ForegroundPushPolling @Inject constructor(
    private val loop: PushPollLoop,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    @Volatile
    private var started = false

    /** Call once at app start, on the main thread. */
    fun start() {
        if (started) return
        started = true
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        scope.launch(Dispatchers.Main.immediate) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                withContext(Dispatchers.Default) { loop.run() }
            }
        }
    }
}
