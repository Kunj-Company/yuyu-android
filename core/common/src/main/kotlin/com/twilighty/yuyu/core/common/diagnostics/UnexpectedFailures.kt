package com.twilighty.yuyu.core.common.diagnostics

import android.util.Log
import com.twilighty.yuyu.core.common.BuildConfig

/**
 * The one place for failures that mean a bug in the app (not the network, not
 * the server): they are always written to logcat (tag `YuyuUnexpected`), and in
 * debug builds they crash so they are seen in tests and development runs. Release
 * builds keep going after logging. The app has no crash reporter; logcat is the
 * diagnostic path.
 *
 * Only exception class names and stack frames are logged, never messages:
 * a message from inside the HTTP stack can contain a URL with a ticket token.
 */
object UnexpectedFailures {
    /** Crash on unexpected failures (debug builds). Tests that exercise the release path set it to false. */
    @Volatile
    var strict: Boolean = BuildConfig.DEBUG

    /** Logs [throwable] as an app bug. Returns normally; callers decide whether to [rethrowIfStrict]. */
    fun log(where: String, throwable: Throwable) {
        runCatching { Log.e(TAG, "$where: ${describe(throwable)}") }
    }

    /** Logs, then rethrows in strict (debug) mode. */
    fun report(where: String, throwable: Throwable) {
        log(where, throwable)
        if (strict) throw throwable
    }

    /** Class names and frames of [throwable] and its causes, without messages. */
    fun describe(throwable: Throwable): String = buildString {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSES) {
            if (depth > 0) append("\nCaused by: ")
            append(current.javaClass.name)
            current.stackTrace.take(MAX_FRAMES).forEach { append("\n\tat ").append(it) }
            current = current.cause?.takeIf { it !== current }
            depth++
        }
    }

    private const val TAG = "YuyuUnexpected"
    private const val MAX_FRAMES = 12
    private const val MAX_CAUSES = 4
}
