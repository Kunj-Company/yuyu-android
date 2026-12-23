package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.auth.ServerUrlProvider
import com.twilighty.yuyu.core.network.interceptor.DeviceTokenOriginInterceptor
import com.twilighty.yuyu.core.network.model.LoginRequest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/** Contract 1.6.0: the known-device token travels in a header, never in the body. */
class DeviceTokenHeaderTest {
    private val server = MockWebServer()
    private lateinit var api: YuyuMobileApi

    private val session = """{"ok":true,"data":{"accessToken":"yma_a","accessTokenExpiresAt":"2030-01-01T00:15:00Z",
        "refreshToken":"ymr_a","refreshTokenExpiresAt":"2030-03-01T00:00:00Z",
        "user":{"id":"u1","name":"Ada","email":"a@b.c","imageUrl":null,"emailVerified":true,"mfaEnabled":false},
        "deviceToken":"ykd_next"}}"""

    private val elsewhere = MockWebServer()

    @Before
    fun setUp() {
        server.start()
        elsewhere.start()
        val json: Json = NetworkJson
        val base = server.url("/")
        val provider = object : ServerUrlProvider {
            override fun currentServer() = base
        }
        api = Retrofit.Builder()
            .baseUrl(base)
            .client(OkHttpClient.Builder().addNetworkInterceptor(DeviceTokenOriginInterceptor(provider)).build())
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(YuyuMobileApi::class.java)
    }

    @After
    fun tearDown() {
        server.close()
        elsewhere.close()
    }

    private fun ok() = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(session).build()

    @Test
    fun sendsTheStoredTokenAsAHeaderAndReadsTheNewOne() = runTest {
        server.enqueue(ok())
        val result = api.login(LoginRequest("a@b.c", "pw"), "ykd_stored")
        val request = server.takeRequest()
        assertEquals("ykd_stored", request.headers[YuyuMobileApi.DEVICE_TOKEN_HEADER])
        assertEquals("ykd_next", result.data?.deviceToken)
    }

    @Test
    fun omitsTheHeaderWithoutAToken() = runTest {
        server.enqueue(ok())
        api.login(LoginRequest("a@b.c", "pw"))
        assertNull(server.takeRequest().headers[YuyuMobileApi.DEVICE_TOKEN_HEADER])
    }

    @Test
    fun aRedirectToAnotherHostDropsTheToken() = runTest {
        server.enqueue(MockResponse.Builder().code(307).addHeader("Location", elsewhere.url("/api/mobile/v1/auth/login").toString()).build())
        elsewhere.enqueue(ok())
        api.login(LoginRequest("a@b.c", "pw"), "ykd_stored")
        assertEquals("ykd_stored", server.takeRequest().headers[YuyuMobileApi.DEVICE_TOKEN_HEADER])
        assertNull(elsewhere.takeRequest().headers[YuyuMobileApi.DEVICE_TOKEN_HEADER])
    }
}
