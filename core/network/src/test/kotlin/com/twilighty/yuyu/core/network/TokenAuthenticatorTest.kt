package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.network.auth.ServerUrlProvider
import com.twilighty.yuyu.core.network.auth.SessionTokenStore
import com.twilighty.yuyu.core.network.auth.TokenAuthenticator
import com.twilighty.yuyu.core.network.auth.TokenRefresher
import com.twilighty.yuyu.core.network.interceptor.AuthInterceptor
import com.twilighty.yuyu.core.network.interceptor.BaseUrlInterceptor
import com.twilighty.yuyu.core.network.model.SessionDto
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TokenAuthenticatorTest {
    private val server = MockWebServer()
    private lateinit var store: FakeTokenStore
    private lateinit var client: OkHttpClient

    private class FakeTokenStore(@Volatile var access: String?, @Volatile var refresh: String?) : SessionTokenStore {
        var invalidated = 0
        var lost: String? = null
        var rejectedWith: String? = null
        var refreshedWith: SessionDto? = null

        /** Simulates the user signing out while the refresh was in flight. */
        var acceptRefresh = true
        override fun accessToken() = access
        override fun refreshToken() = refresh
        override suspend fun onRefreshed(previousRefreshToken: String, session: SessionDto): Boolean {
            if (!acceptRefresh || previousRefreshToken != refresh) return false
            refreshedWith = session
            access = session.accessToken
            refresh = session.refreshToken
            return true
        }
        override suspend fun onSessionInvalid(rejectedRefreshToken: String?) {
            invalidated++
            rejectedWith = rejectedRefreshToken
            access = null
            refresh = null
        }
        override suspend fun onRefreshLost(spentRefreshToken: String) {
            lost = spentRefreshToken
            access = null
            refresh = null
        }
    }

    @Before
    fun setUp() {
        server.start()
        val base: HttpUrl = server.url("/")
        val provider = object : ServerUrlProvider {
            override fun currentServer() = base
        }
        store = FakeTokenStore("yma_old", "ymr_old")
        val baseUrl = BaseUrlInterceptor(provider)
        val bare = OkHttpClient.Builder().addInterceptor(baseUrl).readTimeout(5, TimeUnit.SECONDS).build()
        client = bare.newBuilder()
            .addInterceptor(AuthInterceptor(store, provider))
            .authenticator(TokenAuthenticator(store, TokenRefresher(bare)))
            .build()
    }

    @After
    fun tearDown() = server.close()

    private fun json(code: Int, body: String) = MockResponse.Builder().code(code).body(body)
        .addHeader("Content-Type", "application/json").build()

    private val unauthenticated = """{"ok":false,"error":{"code":"UNAUTHENTICATED","message":"Sign in again."}}"""
    private val session = """{"ok":true,"data":{"accessToken":"yma_new","accessTokenExpiresAt":"2030-01-01T00:15:00Z",
        "refreshToken":"ymr_new","refreshTokenExpiresAt":"2030-03-01T00:00:00Z",
        "user":{"id":"u1","name":"Ada","email":"a@b.c","imageUrl":null,"emailVerified":true,"mfaEnabled":false}}}"""

    private fun get(path: String) = client.newCall(
        Request.Builder().url(BaseUrlInterceptor.PLACEHOLDER_BASE_URL + path).build(),
    ).execute()

    @Test
    fun refreshesOnceAndRetriesWithTheNewToken() {
        server.enqueue(json(401, unauthenticated))
        server.enqueue(json(200, session))
        server.enqueue(json(200, """{"ok":true,"data":null}"""))

        get("api/mobile/v1/me").use { assertEquals(200, it.code) }

        val first = server.takeRequest()
        assertEquals("Bearer yma_old", first.headers["Authorization"])
        val refresh = server.takeRequest()
        assertEquals("/api/mobile/v1/auth/refresh", refresh.url.encodedPath)
        assertNull(refresh.headers["Authorization"])
        val retry = server.takeRequest()
        assertEquals("Bearer yma_new", retry.headers["Authorization"])
        assertEquals("ymr_new", store.refreshedWith?.refreshToken)
        assertEquals(0, store.invalidated)
    }

    @Test
    fun rejectedRefreshSignsOutAndSurfacesThe401() {
        server.enqueue(json(401, unauthenticated))
        server.enqueue(json(401, unauthenticated))

        get("api/mobile/v1/me").use { assertEquals(401, it.code) }

        assertEquals(1, store.invalidated)
        assertEquals("ymr_old", store.rejectedWith)
        assertNull(store.accessToken())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun publicRouteRetriesAnonymouslyAfterRejectedRefresh() {
        server.enqueue(json(401, unauthenticated))
        server.enqueue(json(401, unauthenticated))
        server.enqueue(json(200, """{"ok":true,"data":{"events":[],"nextCursor":null}}"""))

        get("api/mobile/v1/public/discover").use { assertEquals(200, it.code) }

        server.takeRequest()
        server.takeRequest()
        val anonymous = server.takeRequest()
        assertNull(anonymous.headers["Authorization"])
        assertEquals(1, store.invalidated)
    }

    @Test
    fun networkFailureDuringRefreshKeepsTheSession() {
        server.enqueue(json(401, unauthenticated))
        server.enqueue(json(503, ""))

        get("api/mobile/v1/me").use { assertEquals(401, it.code) }

        assertEquals(0, store.invalidated)
        assertEquals("yma_old", store.accessToken())
    }

    @Test
    fun signInRoutesNeverTriggerRefresh() {
        server.enqueue(json(401, """{"ok":false,"error":{"code":"MFA_REQUIRED","message":"Code?"}}"""))

        get("api/mobile/v1/auth/login").use { assertEquals(401, it.code) }

        assertNull(server.takeRequest().headers["Authorization"])
        assertEquals(1, server.requestCount)
    }

    @Test
    fun bearerIsNeverSentToOtherHosts() {
        server.enqueue(json(200, "{}"))
        // Same socket, different host name: a foreign origin such as an S3 image URL.
        val base = server.url("/")
        val foreignHost = if (base.host == "127.0.0.1") "localhost" else "127.0.0.1"
        val foreign = server.url("/image.png").newBuilder().host(foreignHost).build()
        client.newCall(Request.Builder().url(foreign).build()).execute().close()
        assertNull(server.takeRequest().headers["Authorization"])
    }

    @Test
    fun parallel401sShareOneRefreshAndNeverReuseTheSpentToken() {
        val refreshes = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath.endsWith("/auth/refresh") -> {
                    refreshes.incrementAndGet()
                    // Slow enough that every parallel 401 arrives while this refresh is in flight.
                    Thread.sleep(200)
                    json(200, session)
                }
                request.headers["Authorization"] == "Bearer yma_new" -> json(200, """{"ok":true,"data":null}""")
                else -> json(401, unauthenticated)
            }
        }
        val pool = Executors.newFixedThreadPool(6)
        val codes = (1..6).map { pool.submit<Int> { get("api/mobile/v1/me").use { it.code } } }.map { it.get(10, TimeUnit.SECONDS) }
        pool.shutdown()

        assertEquals(List(6) { 200 }, codes)
        assertEquals(1, refreshes.get())
        assertEquals(0, store.invalidated)
        assertEquals("ymr_new", store.refreshToken())
    }

    @Test
    fun aRefreshThatLandsAfterSignOutIsNotUsed() {
        store.acceptRefresh = false
        server.enqueue(json(401, unauthenticated))
        server.enqueue(json(200, session))

        get("api/mobile/v1/me").use { assertEquals(401, it.code) }

        // No retry with tokens the store refused to keep, and no second refresh.
        assertEquals(2, server.requestCount)
        assertEquals(0, store.invalidated)
    }

    @Test
    fun rateLimitedRefreshKeepsTheSessionAndDoesNotRetry() {
        server.enqueue(json(401, unauthenticated))
        server.enqueue(
            MockResponse.Builder().code(429).addHeader("Retry-After", "60").addHeader("Content-Type", "application/json")
                .body("""{"ok":false,"error":{"code":"RATE_LIMITED","message":"Too many requests."}}""").build(),
        )

        get("api/mobile/v1/me").use { assertEquals(401, it.code) }

        assertEquals(2, server.requestCount)
        assertEquals(0, store.invalidated)
        assertEquals("ymr_old", store.refreshToken())
    }

    private fun countingDispatcher(refreshes: AtomicInteger, refreshResponse: () -> MockResponse) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when {
            request.url.encodedPath.endsWith("/auth/refresh") -> {
                refreshes.incrementAndGet()
                refreshResponse()
            }
            request.headers["Authorization"] == "Bearer yma_new" -> json(200, """{"ok":true,"data":null}""")
            else -> json(401, unauthenticated)
        }
    }

    @Test
    fun anUnreadableRefreshAnswerSpendsTheTokenAndSignsOutWithoutResending() {
        val refreshes = AtomicInteger()
        server.dispatcher = countingDispatcher(refreshes) { json(200, """{"ok":true,"data":{"accessTok""") }

        get("api/mobile/v1/me").use { assertEquals(401, it.code) }
        get("api/mobile/v1/me").use { assertEquals(401, it.code) }

        assertEquals(1, refreshes.get())
        assertEquals("ymr_old", store.lost)
        assertEquals(0, store.invalidated)
        assertNull(store.refreshToken())
    }

    @Test
    fun aRefreshThatTimesOutAfterBeingSentIsTreatedAsSpent() {
        val refreshes = AtomicInteger()
        server.dispatcher = countingDispatcher(refreshes) {
            Thread.sleep(1_500)
            json(200, session)
        }
        val base: HttpUrl = server.url("/")
        val provider = object : ServerUrlProvider {
            override fun currentServer() = base
        }
        val bare = OkHttpClient.Builder().addInterceptor(BaseUrlInterceptor(provider)).readTimeout(300, TimeUnit.MILLISECONDS).build()
        val impatient = OkHttpClient.Builder()
            .addInterceptor(BaseUrlInterceptor(provider))
            .addInterceptor(AuthInterceptor(store, provider))
            .authenticator(TokenAuthenticator(store, TokenRefresher(bare)))
            .readTimeout(5, TimeUnit.SECONDS)
            .build()

        impatient.newCall(Request.Builder().url(BaseUrlInterceptor.PLACEHOLDER_BASE_URL + "api/mobile/v1/me").build()).execute()
            .use { assertEquals(401, it.code) }

        assertEquals(1, refreshes.get())
        assertEquals("ymr_old", store.lost)
    }

    @Test
    fun aRefreshThatNeverLeftTheDeviceKeepsTheSession() {
        // Nothing listens on the refresh client's address: the request is never sent.
        val closed = MockWebServer().apply { start() }
        val deadUrl = closed.url("/")
        closed.close()
        val provider = object : ServerUrlProvider {
            override fun currentServer() = deadUrl
        }
        val outcome = TokenRefresher(OkHttpClient.Builder().addInterceptor(BaseUrlInterceptor(provider)).build()).refresh("ymr_old")
        assertEquals(TokenRefresher.Outcome.Unavailable, outcome)
    }

    @Test
    fun parallel401sThroughTheAsyncDispatcherShareOneRefresh() {
        val refreshes = AtomicInteger()
        server.dispatcher = countingDispatcher(refreshes) {
            Thread.sleep(200)
            json(200, session)
        }
        val limited = client.newBuilder()
            .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 2 })
            .build()
        val done = CountDownLatch(6)
        val codes = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        repeat(6) {
            limited.newCall(Request.Builder().url(BaseUrlInterceptor.PLACEHOLDER_BASE_URL + "api/mobile/v1/me").build())
                .enqueue(
                    object : Callback {
                        override fun onFailure(call: Call, e: java.io.IOException) = done.countDown()
                        override fun onResponse(call: Call, response: Response) {
                            response.use { codes += it.code }
                            done.countDown()
                        }
                    },
                )
        }
        assertTrue(done.await(15, TimeUnit.SECONDS))
        assertEquals(List(6) { 200 }, codes.toList())
        assertEquals(1, refreshes.get())
    }
}
