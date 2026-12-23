package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.error.ApiErrorParser
import com.twilighty.yuyu.core.network.error.rawCall
import com.twilighty.yuyu.core.network.interceptor.RetryAfter
import com.twilighty.yuyu.core.network.interceptor.RetryInterceptor
import com.twilighty.yuyu.core.network.interceptor.UncheckedExceptionInterceptor
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ResilienceInterceptorsTest {
    private val server = MockWebServer()
    private val sleeps = mutableListOf<Long>()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private fun client(retry: RetryInterceptor = RetryInterceptor(sleeper = { sleeps += it })) = OkHttpClient.Builder()
        .addInterceptor(UncheckedExceptionInterceptor())
        .addInterceptor(retry)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private fun status(code: Int, retryAfter: String? = null) = MockResponse.Builder().code(code).body("{}")
        .apply { if (retryAfter != null) addHeader("Retry-After", retryAfter) }
        .build()

    private fun get(client: OkHttpClient = client(), accept: String? = null): Response = client.newCall(
        Request.Builder().url(server.url("/api/mobile/v1/me")).apply { if (accept != null) header("Accept", accept) }.build(),
    ).execute()

    @Test
    fun retriesAGetThroughBrief503sWithBackoff() {
        server.enqueue(status(503))
        server.enqueue(status(502))
        server.enqueue(status(200))
        get().use { assertEquals(200, it.code) }
        assertEquals(3, server.requestCount)
        assertEquals(listOf(500L, 1_000L), sleeps)
    }

    @Test
    fun givesUpAfterTheRetryBudget() {
        repeat(3) { server.enqueue(status(503)) }
        get().use { assertEquals(503, it.code) }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun honoursShortRetryAfterOn429ButNotLongOnes() {
        server.enqueue(status(429, retryAfter = "2"))
        server.enqueue(status(200))
        get().use { assertEquals(200, it.code) }
        assertEquals(listOf(2_000L), sleeps)

        server.enqueue(status(429, retryAfter = "120"))
        get().use { assertEquals(429, it.code) }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun aBare429IsNotRetried() {
        server.enqueue(status(429))
        get().use { assertEquals(429, it.code) }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun neverRetriesWritesOtherClientErrorsOrEventStreams() {
        server.enqueue(status(503))
        val post = Request.Builder().url(server.url("/api/mobile/v1/check-in"))
            .post("{}".toRequestBody("application/json".toMediaType())).build()
        client().newCall(post).execute().use { assertEquals(503, it.code) }

        server.enqueue(status(404))
        get().use { assertEquals(404, it.code) }

        server.enqueue(status(503))
        get(accept = "text/event-stream").use { assertEquals(503, it.code) }

        assertEquals(3, server.requestCount)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun anUncheckedExceptionInTheChainBecomesAnIoFailureNotACrash() {
        val crashing = OkHttpClient.Builder()
            .addInterceptor(UncheckedExceptionInterceptor())
            .addInterceptor { throw IllegalStateException("boom") }
            .build()
        // Asynchronous calls (Retrofit suspend, SSE): OkHttp would rethrow a RuntimeException on its
        // dispatcher thread and kill the process; with the guard the callback gets an IOException.
        val failure = AtomicReference<IOException?>()
        val uncaught = AtomicReference<Throwable?>()
        val done = CountDownLatch(1)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.set(e) }
        try {
            crashing.newCall(Request.Builder().url(server.url("/")).build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    failure.set(e)
                    done.countDown()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                    done.countDown()
                }
            })
            assertTrue(done.await(5, TimeUnit.SECONDS))
            crashing.dispatcher.executorService.shutdown()
            crashing.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
        assertTrue(failure.get()?.cause is IllegalStateException)
        assertNull(uncaught.get())
    }

    @Test
    fun unexpectedRuntimeFailuresInACallAreReportedNotThrown() = runTest {
        val result = rawCall<String> { throw IllegalStateException("Response body was null") }
        assertTrue((result as AppResult.Failure).error is AppError.Unknown)
    }

    @Test
    fun retryAfterAcceptsSecondsAndHttpDates() {
        val now = 1_700_000_000_000L // 2023-11-14T22:13:20Z
        assertEquals(30_000L, RetryAfter.parseMillis("30", now))
        assertEquals(10_000L, RetryAfter.parseMillis("Tue, 14 Nov 2023 22:13:30 GMT", now))
        assertNull(RetryAfter.parseMillis("Tue, 14 Nov 2023 22:00:00 GMT", now))
        assertEquals(0L, RetryAfter.parseMillis("0", now))
        assertNull(RetryAfter.parseMillis("soon", now))
        assertNull(RetryAfter.parseMillis("-5", now))
        assertNull(RetryAfter.parseMillis(null, now))
        assertEquals(11L, RetryAfter.parseSeconds("Tue, 14 Nov 2023 22:13:30 GMT", now - 500))
        assertEquals(AppError.RateLimited("Slow down.", 60), ApiErrorParser.parse(429, """{"ok":false,"error":{"code":"RATE_LIMITED","message":"Slow down."}}""", "60"))
    }
}
