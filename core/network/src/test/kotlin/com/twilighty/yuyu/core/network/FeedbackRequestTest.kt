package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.api.YuyuWebApi
import com.twilighty.yuyu.core.network.auth.ServerUrlProvider
import com.twilighty.yuyu.core.network.auth.SessionTokenStore
import com.twilighty.yuyu.core.network.interceptor.AuthInterceptor
import com.twilighty.yuyu.core.network.interceptor.BaseUrlInterceptor
import com.twilighty.yuyu.core.network.model.FeedbackSubmitRequest
import com.twilighty.yuyu.core.network.model.SessionDto
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * The feedback form follows the event's audience and the certificate goes to
 * the bearer user's own registration, so both feedback calls must carry the
 * bearer token, as JSON and without an `Origin` header (the server answers a
 * foreign Origin 403 and anything but JSON 415).
 */
class FeedbackRequestTest {
    private val server = MockWebServer()
    private lateinit var web: YuyuWebApi
    private lateinit var mobile: YuyuMobileApi

    @Before
    fun setUp() {
        server.start()
        val base = server.url("/")
        val provider = object : ServerUrlProvider {
            override fun currentServer() = base
        }
        val store = object : SessionTokenStore {
            override fun accessToken() = "yma_signed_in"
            override fun refreshToken() = "ymr_x"
            override suspend fun onRefreshed(previousRefreshToken: String, session: SessionDto) = false
            override suspend fun onSessionInvalid(rejectedRefreshToken: String?) = Unit
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(BaseUrlInterceptor(provider))
            .addInterceptor(AuthInterceptor(store, provider))
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        val retrofit = Retrofit.Builder()
            .baseUrl(BaseUrlInterceptor.PLACEHOLDER_BASE_URL)
            .client(client)
            .addConverterFactory(NetworkJson.asConverterFactory("application/json".toMediaType()))
            .build()
        web = retrofit.create(YuyuWebApi::class.java)
        mobile = retrofit.create(YuyuMobileApi::class.java)
    }

    @After
    fun tearDown() = server.close()

    private fun ok(body: String) = MockResponse.Builder().code(200).body(body).addHeader("Content-Type", "application/json").build()

    @Test
    fun submitCarriesBearerJsonAndNoOrigin() = runBlocking {
        server.enqueue(ok("""{"ok":true,"data":{"certificateToken":null}}"""))
        web.submitFeedback(FeedbackSubmitRequest("civic-tech", "spring-hack-night", ticketToken = "tkPERSONAL01"))
        val request = server.takeRequest()
        assertEquals("/api/feedback", request.url.encodedPath)
        assertEquals("Bearer yma_signed_in", request.headers["Authorization"])
        assertTrue(request.headers["Content-Type"]!!.startsWith("application/json"))
        assertNull(request.headers["Origin"])
        val body = NetworkJson.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("tkPERSONAL01", body["ticketToken"]!!.jsonPrimitive.content)
    }

    @Test
    fun feedbackFormCarriesBearer() = runBlocking {
        server.enqueue(ok("""{"ok":true,"data":{"title":"How was it?","open":true,"certificatesEnabled":false,"fields":[]}}"""))
        mobile.feedbackForm("civic-tech", "spring-hack-night")
        val request = server.takeRequest()
        assertEquals("/api/mobile/v1/public/events/civic-tech/spring-hack-night/feedback", request.url.encodedPath)
        assertEquals("Bearer yma_signed_in", request.headers["Authorization"])
    }
}
