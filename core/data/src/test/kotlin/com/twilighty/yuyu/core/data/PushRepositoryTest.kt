package com.twilighty.yuyu.core.data

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.PushRepositoryImpl
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.auth.ServerUrlProvider
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.capability.ServerCapabilities
import com.twilighty.yuyu.core.network.model.AckPushMessagesRequest
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.PushAvailabilityDto
import com.twilighty.yuyu.core.network.model.PushCategoryDto
import com.twilighty.yuyu.core.network.model.PushDeviceDto
import com.twilighty.yuyu.core.network.model.PushDeviceResultDto
import com.twilighty.yuyu.core.network.model.PushDevicesDto
import com.twilighty.yuyu.core.network.model.PushMessageDto
import com.twilighty.yuyu.core.network.model.PushMessagesDto
import com.twilighty.yuyu.core.network.model.RegisterPushDeviceRequest
import com.twilighty.yuyu.core.network.model.UpdatePushCategoriesRequest
import java.lang.reflect.Proxy
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class PushRepositoryTest {
    private val calls = mutableListOf<String>()
    private var optionsStatus = 204
    private var deleteStatus = 200
    private var lastRegister: RegisterPushDeviceRequest? = null
    private var lastPatch: Pair<String, UpdatePushCategoriesRequest>? = null
    private var lastAck: Pair<String, AckPushMessagesRequest>? = null
    private var probedPath: String? = null
    private var messagesStatus = 200

    private val device = PushDeviceDto(id = "d1", platform = "android", label = "Pixel 8 (Android app)", createdAt = "2026-12-20T08:15:00.000Z", thisApp = true)
    private val categories = listOf(PushCategoryDto("essential", "Your registrations", "Approved or off the waitlist."))

    private fun httpError(status: Int, code: String) = HttpException(
        Response.error<Any>(
            """{"ok":false,"error":{"code":"$code","message":"Failed."}}""".toResponseBody(),
            okhttp3.Response.Builder()
                .request(Request.Builder().url("https://yuyu.example/").build())
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("x")
                .build(),
        ),
    )

    private val api: YuyuMobileApi = Proxy.newProxyInstance(
        YuyuMobileApi::class.java.classLoader,
        arrayOf(YuyuMobileApi::class.java),
    ) { _, method, args ->
        calls += method.name
        when (method.name) {
            "routeOptions" -> {
                probedPath = args!![0] as String
                val raw = okhttp3.Response.Builder()
                    .request(Request.Builder().url("https://yuyu.example/").build())
                    .protocol(Protocol.HTTP_1_1)
                    .code(optionsStatus)
                    .message("x")
                    .header("Allow", "GET, HEAD, OPTIONS")
                    .build()
                if (optionsStatus in 200..299) Response.success(Unit, raw) else Response.error<Unit>("".toResponseBody(), raw)
            }
            "pushDevices" -> ApiEnvelope(ok = true, data = PushDevicesDto(PushAvailabilityDto(android = true), categories, listOf(device)))
            "registerPushDevice" -> {
                lastRegister = args!![0] as RegisterPushDeviceRequest
                ApiEnvelope(ok = true, data = PushDeviceResultDto(device))
            }
            "updatePushDevice" -> {
                val body = args!![1] as UpdatePushCategoriesRequest
                lastPatch = (args[0] as String) to body
                ApiEnvelope(ok = true, data = PushDeviceResultDto(device.copy(mutedCategories = body.mutedCategories)))
            }
            "pushMessages" -> if (messagesStatus == 200) {
                ApiEnvelope(ok = true, data = PushMessagesDto(listOf(PushMessageDto(id = "m1", title = "Approved"))))
            } else {
                throw httpError(messagesStatus, "RATE_LIMITED")
            }
            "ackPushMessages" -> {
                lastAck = (args!![0] as String) to (args[1] as AckPushMessagesRequest)
                ApiEnvelope<Any>(ok = true, data = null)
            }
            "deletePushDevice" -> if (deleteStatus == 200) ApiEnvelope<Any>(ok = true, data = null) else throw httpError(deleteStatus, if (deleteStatus == 404) "NOT_FOUND" else "INTERNAL_ERROR")
            else -> error("Unexpected call: ${method.name}")
        }
    } as YuyuMobileApi

    private val provider = object : ServerUrlProvider {
        override fun currentServer() = "https://yuyu.example/".toHttpUrl()
    }

    private val repository = PushRepositoryImpl(api, ServerCapabilities(api, provider))

    @Test
    fun theFeatureIsCheckedWithTheCapabilityProbeOnTheMessagesRoute() = runTest {
        assertEquals(FeatureSupport.SUPPORTED, repository.featureSupport())
        assertEquals("me/push-devices/_/messages", probedPath)
        optionsStatus = 404
        // SUPPORTED is cached for the process; a fresh repository on an older server says UNSUPPORTED.
        assertEquals(FeatureSupport.UNSUPPORTED, PushRepositoryImpl(api, ServerCapabilities(api, provider)).featureSupport())
    }

    @Test
    fun loadingDevicesKeepsTheServersCategoryWording() = runTest {
        assertTrue(repository.categories.value.isEmpty())
        val result = repository.devices()
        assertTrue(result is AppResult.Success)
        assertEquals(categories, repository.categories.value)
    }

    @Test
    fun registersAsAnAndroidPhoneWithoutAToken() = runTest {
        val result = repository.register()
        assertEquals(device, (result as AppResult.Success).data)
        assertEquals("android", lastRegister!!.platform)
    }

    @Test
    fun fetchesAndAcknowledgesMessages() = runTest {
        val messages = (repository.messages("d1") as AppResult.Success).data
        assertEquals(listOf("m1"), messages.map { it.id })
        assertEquals(AppResult.Success(Unit), repository.ack("d1", listOf("m1", "m2", "m1")))
        assertEquals("d1" to AckPushMessagesRequest(listOf("m1", "m2")), lastAck)
    }

    @Test
    fun aRateLimitedFetchSaysSo() = runTest {
        messagesStatus = 429
        val result = repository.messages("d1")
        assertTrue((result as AppResult.Failure).error is AppError.RateLimited)
    }

    @Test
    fun mutedCategoriesAreSentWithoutDuplicates() = runTest {
        val result = repository.setMutedCategories("d1", listOf("organiser", "organiser", "event_messages"))
        assertEquals(listOf("organiser", "event_messages"), (result as AppResult.Success).data.mutedCategories)
        assertEquals("d1", lastPatch!!.first)
    }

    @Test
    fun removingADeviceThatIsAlreadyGoneCountsAsRemoved() = runTest {
        assertEquals(AppResult.Success(Unit), repository.removeDevice("d2"))
        deleteStatus = 404
        assertEquals(AppResult.Success(Unit), repository.removeDevice("d2"))
    }

    @Test
    fun otherRemovalFailuresAreReported() = runTest {
        deleteStatus = 500
        val result = repository.removeDevice("d2")
        assertTrue((result as AppResult.Failure).error is AppError.Server)
    }
}
