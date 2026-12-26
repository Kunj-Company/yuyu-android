package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.auth.ServerUrlProvider
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.capability.MobileFeature
import com.twilighty.yuyu.core.network.capability.ServerCapabilities
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * A route a server doesn't have answers the same 404 NOT_FOUND body as an
 * unknown id, so [ServerCapabilities] asks with OPTIONS, which Next.js answers
 * itself (204 + Allow) on every route file and the catch-all answers 404.
 */
class ServerCapabilitiesTest {
    private val server = MockWebServer()
    private lateinit var api: YuyuMobileApi
    private var current: HttpUrl? = null
    private var now = 0L

    private val provider = object : ServerUrlProvider {
        override fun currentServer() = current
    }

    @Before
    fun setUp() {
        server.start()
        current = server.url("/")
        api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .client(OkHttpClient())
            .addConverterFactory(NetworkJson.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(YuyuMobileApi::class.java)
    }

    @After
    fun tearDown() = server.close()

    private fun capabilities() = ServerCapabilities(api, provider, { now }, TTL_MILLIS)

    private fun nextAllowed(allow: String) = MockResponse.Builder().code(204).addHeader("Allow", allow).build()

    /** The catch-all's answer: identical to a real NOT_FOUND. */
    private fun catchAll() = MockResponse.Builder().code(404)
        .addHeader("Content-Type", "application/json")
        .body("""{"ok":false,"error":{"code":"NOT_FOUND","message":"Not found."}}""")
        .build()

    @Test
    fun probesWithOptionsOnTheFeatureRouteWithPlaceholderIds() = runTest {
        server.enqueue(nextAllowed("OPTIONS, POST"))
        assertEquals(FeatureSupport.SUPPORTED, capabilities().check(MobileFeature.CHECK_IN_LISTS))
        val request = server.takeRequest()
        assertEquals("OPTIONS", request.method)
        assertEquals("/api/mobile/v1/orgs/_/events/_/check-in/lists/_", request.url.encodedPath)
    }

    @Test
    fun theCatchAllMeansUnsupported() = runTest {
        server.enqueue(catchAll())
        assertEquals(FeatureSupport.UNSUPPORTED, capabilities().check(MobileFeature.PUSH_DEVICES))
    }

    @Test
    fun anAllowHeaderWithoutTheMethodMeansUnsupported() = runTest {
        server.enqueue(nextAllowed("GET, HEAD, OPTIONS"))
        assertEquals(FeatureSupport.UNSUPPORTED, capabilities().check(MobileFeature.WALK_INS))
    }

    @Test
    fun failuresAreUnknownAndNeverCached() = runTest {
        val capabilities = capabilities()
        server.enqueue(MockResponse.Builder().code(503).build())
        assertEquals(FeatureSupport.UNKNOWN, capabilities.check(MobileFeature.AGENDA))
        server.enqueue(nextAllowed("DELETE, OPTIONS, PUT"))
        assertEquals(FeatureSupport.SUPPORTED, capabilities.check(MobileFeature.AGENDA))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun noServerIsUnknownWithoutARequest() = runTest {
        current = null
        assertEquals(FeatureSupport.UNKNOWN, capabilities().check(MobileFeature.FOLLOWING))
        assertFalse(capabilities().supports(MobileFeature.FOLLOWING))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun supportedIsCachedAndUnsupportedExpires() = runTest {
        val capabilities = capabilities()
        server.enqueue(nextAllowed("DELETE, OPTIONS, PUT"))
        assertTrue(capabilities.supports(MobileFeature.FOLLOWING))
        assertTrue(capabilities.supports(MobileFeature.FOLLOWING))
        assertEquals(1, server.requestCount)

        server.enqueue(catchAll())
        assertFalse(capabilities.supports(MobileFeature.CHECK_IN_ROOMS))
        now += TTL_MILLIS - 1
        assertFalse(capabilities.supports(MobileFeature.CHECK_IN_ROOMS))
        assertEquals(2, server.requestCount)
        // The server was upgraded meanwhile.
        now += 1
        server.enqueue(nextAllowed("OPTIONS, POST"))
        assertTrue(capabilities.supports(MobileFeature.CHECK_IN_ROOMS))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun classifiesStatuses() {
        assertEquals(FeatureSupport.SUPPORTED, ServerCapabilities.classify(204, null, "POST"))
        assertEquals(FeatureSupport.SUPPORTED, ServerCapabilities.classify(200, "options,post", "POST"))
        assertEquals(FeatureSupport.UNSUPPORTED, ServerCapabilities.classify(405, null, "POST"))
        assertEquals(FeatureSupport.UNKNOWN, ServerCapabilities.classify(429, null, "POST"))
        assertEquals(FeatureSupport.UNKNOWN, ServerCapabilities.classify(401, null, "POST"))
    }

    private companion object {
        const val TTL_MILLIS = 60_000L
    }
}
