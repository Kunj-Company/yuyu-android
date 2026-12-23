package com.twilighty.yuyu.core.network.interceptor

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Outermost interceptor: turns any unchecked exception thrown further down the
 * chain (an interceptor, the authenticator, a URL rewrite) into an [IOException].
 *
 * OkHttp reports an asynchronous call's [IOException] to its callback, but it
 * rethrows anything else on its own dispatcher thread after cancelling the call,
 * where nothing can catch it and the whole app process dies. Retrofit's suspend
 * calls and the SSE client are asynchronous, so a single bug or a misbehaving
 * Keystore/DataStore read inside the chain would otherwise crash the app instead
 * of surfacing as an ordinary network error.
 */
class UncheckedExceptionInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response = try {
        chain.proceed(chain.request())
    } catch (e: IOException) {
        throw e
    } catch (e: RuntimeException) {
        // Errors (OutOfMemoryError, a class R8 stripped) are not caught: they are not recoverable.
        throw UnexpectedCallException(e)
    }
}

/** An unexpected failure inside the HTTP stack, reported as a transport error. */
class UnexpectedCallException(cause: Throwable) : IOException("Unexpected failure while calling the server", cause)
