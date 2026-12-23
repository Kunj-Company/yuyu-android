package com.twilighty.yuyu.core.network.interceptor

import com.twilighty.yuyu.core.common.diagnostics.UnexpectedFailures
import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Outermost interceptor for unchecked exceptions thrown further down the chain
 * (an interceptor, the authenticator, a URL rewrite): they are bugs, so they are
 * always logged ([UnexpectedFailures]).
 *
 * OkHttp reports an asynchronous call's [IOException] to its callback but rethrows
 * anything else on its own dispatcher thread, where nothing can catch it and the
 * app process dies. Retrofit's suspend calls and the SSE client are asynchronous.
 * Release builds therefore get an [UnexpectedCallException] (an IOException that
 * `apiCall` reports as an app error, never as "offline", so the door does not fall
 * back to offline admission and the sync worker does not retry a bug forever).
 * Debug builds ([strict]) let the exception through and crash, so bugs surface.
 */
class UncheckedExceptionInterceptor(
    private val strict: () -> Boolean = { UnexpectedFailures.strict },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response = try {
        chain.proceed(chain.request())
    } catch (e: IOException) {
        throw e
    } catch (e: RuntimeException) {
        // Errors (OutOfMemoryError, a class R8 stripped) are not caught: they are not recoverable.
        UnexpectedFailures.log("Unexpected failure in the HTTP stack", e)
        // The token refresh runs synchronously inside the authenticator, whose own catch keeps the
        // session on an unexpected failure; an IOException there could count as a spent refresh.
        if (strict() || isTokenRefresh(chain)) throw e
        throw UnexpectedCallException(e)
    }

    private fun isTokenRefresh(chain: Interceptor.Chain): Boolean =
        chain.request().method == "POST" && chain.request().url.encodedPath.endsWith("/auth/refresh")
}

/** A bug inside the HTTP stack, carried as an IOException so OkHttp delivers it instead of crashing. */
class UnexpectedCallException(cause: Throwable) : IOException("Unexpected failure while calling the server", cause)
