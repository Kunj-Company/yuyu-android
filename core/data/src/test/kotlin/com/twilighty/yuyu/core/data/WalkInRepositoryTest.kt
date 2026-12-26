package com.twilighty.yuyu.core.data

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.WalkInRepositoryImpl
import com.twilighty.yuyu.core.network.NetworkJson
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.auth.ServerUrlProvider
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.capability.ServerCapabilities
import com.twilighty.yuyu.core.network.model.AddWalkInRequest
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.WalkInAddedDto
import com.twilighty.yuyu.core.network.model.WalkInFormDto
import java.lang.reflect.Proxy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/** Add walk-in (contract 1.7.0): `GET`/`POST …/check-in/walk-ins`, decoded from the contract fixtures. */
class WalkInRepositoryTest {
    private val formJson = """
        {"ok":true,"data":{"available":true,"questions":[{"id":"cm1fieldtshirt000000","key":"tshirt_size","label":"T-shirt size",
        "type":"RADIO","required":true,"helpText":null,"placeholder":null,"options":["S","M","L","XL"],"settings":{},"showIf":null}],
        "placesTaken":118,"capacity":120,"full":false,"canOverride":false}}
    """.trimIndent()

    private val addedJson = """
        {"ok":true,"data":{"result":{"rsvpId":"cm1walkin00000000000","displayName":"Sam Rivera","email":"sam@example.com",
        "status":"CONFIRMED","alreadyCheckedIn":false,"checkedInAt":"2027-03-01T10:12:00.000Z","checkInDetails":[],
        "registrationDetails":[{"label":"T-shirt size","value":"M"}]},"placesTaken":119,"capacity":120,"emailed":true}}
    """.trimIndent()

    private val requests = mutableListOf<AddWalkInRequest>()
    private var addError: Pair<Int, String>? = null

    private val api: YuyuMobileApi = Proxy.newProxyInstance(YuyuMobileApi::class.java.classLoader, arrayOf(YuyuMobileApi::class.java)) { _, method, args ->
        when (method.name) {
            "walkInForm" -> NetworkJson.decodeFromString(ApiEnvelope.serializer(WalkInFormDto.serializer()), formJson)
            "addWalkIn" -> {
                requests += args!![2] as AddWalkInRequest
                addError?.let { (status, body) -> throw httpError(status, body) }
                NetworkJson.decodeFromString(ApiEnvelope.serializer(WalkInAddedDto.serializer()), addedJson)
            }
            else -> error("Unexpected call: ${method.name}")
        }
    } as YuyuMobileApi

    private val noServer = object : ServerUrlProvider {
        override fun currentServer(): HttpUrl? = null
    }

    private val repository = WalkInRepositoryImpl(api, ServerCapabilities(api, noServer))

    private fun httpError(status: Int, body: String) = HttpException(
        Response.error<Any>(
            body.toResponseBody(),
            okhttp3.Response.Builder()
                .code(status).message("Error").protocol(Protocol.HTTP_1_1)
                .request(Request.Builder().url("https://yuyu.example/").build())
                .build(),
        ),
    )

    @Test
    fun formDecodesTheQuestionsAndPlaces() = runTest {
        val form = (repository.form("civic-tech", "ev1") as AppResult.Success).data
        assertTrue(form.available)
        assertEquals("tshirt_size", form.questions.single().key)
        assertEquals(118, form.placesTaken)
        assertEquals(120, form.capacity)
    }

    @Test
    fun addTrimsAndDropsEmptyOptionalParts() = runTest {
        val added = repository.add("civic-tech", "ev1", AddWalkInRequest(name = "  Sam Rivera ", email = "  ", answers = emptyMap()))
        val sent = requests.single()
        assertEquals("Sam Rivera", sent.name)
        assertNull(sent.email)
        assertNull(sent.answers)
        assertEquals(false, sent.overrideCapacity)
        val data = (added as AppResult.Success).data
        assertEquals("Sam Rivera", data.result.displayName)
        assertEquals(119, data.placesTaken)
        assertTrue(data.emailed)
    }

    @Test
    fun addKeepsAnswersAndTheOverride() = runTest {
        repository.add("civic-tech", "ev1", AddWalkInRequest("Sam", "sam@example.com", mapOf("tshirt_size" to JsonPrimitive("M")), overrideCapacity = true))
        val sent = requests.single()
        assertEquals("sam@example.com", sent.email)
        assertEquals(JsonPrimitive("M"), sent.answers?.get("tshirt_size"))
        assertTrue(sent.overrideCapacity)
    }

    @Test
    fun fullEventIsAConflictWithTheCapacityCode() = runTest {
        addError = 409 to """{"ok":false,"error":{"code":"CAPACITY_FULL","message":"Full: 120 of 120 places taken."}}"""
        val error = (repository.add("civic-tech", "ev1", AddWalkInRequest("Sam")) as AppResult.Failure).error
        assertEquals(AppError.Conflict("Full: 120 of 120 places taken.", ApiErrorCode.CAPACITY_FULL), error)
    }

    @Test
    fun alreadyRegisteredIsAPlainConflictWithTheServerMessage() = runTest {
        val message = "This email is already registered for this event. Search for them to check them in."
        addError = 409 to """{"ok":false,"error":{"code":"CONFLICT","message":"$message"}}"""
        val error = (repository.add("civic-tech", "ev1", AddWalkInRequest("Sam", "sam@example.com")) as AppResult.Failure).error
        assertEquals(AppError.Conflict(message), error)
    }

    @Test
    fun supportIsUnknownWithoutAServer() = runTest {
        assertEquals(FeatureSupport.UNKNOWN, repository.support())
    }
}
