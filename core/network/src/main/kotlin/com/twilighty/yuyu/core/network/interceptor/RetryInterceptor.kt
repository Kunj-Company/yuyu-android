package com.twilighty.yuyu.core.network.interceptor

import java.io.IOException
import java.io.InterruptedIOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Retries idempotent reads (`GET`/`HEAD`) a few times when the server is
 * briefly unavailable: 502/503/504, or 429 with a short `Retry-After`. It waits
 * for `Retry-After` when given (seconds or an HTTP date), otherwise backs off
 * exponentially. It never retries writes (a check-in or registration must not
 * be sent twice), other 4xx answers, event streams, or a call that was cancelled,
 * and it gives up when the server asks to wait longer than [maxWaitMillis]: that
 * answer reaches the caller, which shows "Try again shortly".
 */
class RetryInterceptor(
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
    private val baseDelayMillis: Long = DEFAULT_BASE_DELAY_MILLIS,
    private val maxWaitMillis: Long = DEFAULT_MAX_WAIT_MILLIS,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val clock: () -> Long = System::currentTimeMillis,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!isRetryable(request)) return chain.proceed(request)
        var attempt = 0
        while (true) {
            val response = chain.proceed(request)
            if (attempt >= maxRetries || response.code !in RETRY_STATUSES) return response
            val retryAfter = RetryAfter.parseMillis(response.header("Retry-After"), clock())
            val wait = when {
                retryAfter != null -> retryAfter
                // A 429 without Retry-After is a deliberate refusal, not a blip.
                response.code == 429 -> return response
                else -> baseDelayMillis shl attempt
            }
            if (wait > maxWaitMillis || chain.call().isCanceled()) return response
            response.close()
            try {
                sleeper(wait)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Retry wait interrupted")
            }
            if (chain.call().isCanceled()) throw IOException("Canceled")
            attempt++
        }
    }

    private fun isRetryable(request: Request): Boolean =
        (request.method == "GET" || request.method == "HEAD") &&
            request.header("Accept")?.contains("text/event-stream") != true

    companion object {
        const val DEFAULT_MAX_RETRIES = 2
        const val DEFAULT_BASE_DELAY_MILLIS = 500L
        const val DEFAULT_MAX_WAIT_MILLIS = 5_000L
        val RETRY_STATUSES = setOf(429, 502, 503, 504)
    }
}

/** `Retry-After` header values: delta-seconds (`120`) or an HTTP date. */
object RetryAfter {
    /** Milliseconds to wait from [nowMillis], or null when absent, unreadable or a date in the past. */
    fun parseMillis(value: String?, nowMillis: Long = System.currentTimeMillis()): Long? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        text.toLongOrNull()?.let { return if (it < 0) null else it.coerceAtMost(MAX_SECONDS) * 1000 }
        val date = runCatching { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME) }.getOrNull() ?: return null
        // A date already passed says nothing about how long to wait.
        return (date.toInstant().toEpochMilli() - nowMillis).takeIf { it > 0 }
    }

    /** Whole seconds to wait (rounded up), or null when absent or unreadable. */
    fun parseSeconds(value: String?, nowMillis: Long = System.currentTimeMillis()): Long? =
        parseMillis(value, nowMillis)?.let { (it + 999) / 1000 }

    /** A day: anything longer is treated as "a day" rather than overflowing. */
    private const val MAX_SECONDS = 86_400L
}
