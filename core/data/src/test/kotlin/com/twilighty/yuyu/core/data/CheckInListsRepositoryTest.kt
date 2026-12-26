package com.twilighty.yuyu.core.data

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.CheckInListsRepositoryImpl
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.auth.ServerUrlProvider
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.capability.ServerCapabilities
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.CheckInListsDto
import com.twilighty.yuyu.core.network.model.CheckInRequest
import com.twilighty.yuyu.core.network.model.ListCheckInResultDto
import com.twilighty.yuyu.core.network.model.ListCheckInSessionDto
import com.twilighty.yuyu.core.network.model.ListGuestDto
import com.twilighty.yuyu.core.network.model.ListLookupDto
import com.twilighty.yuyu.core.network.model.ListRosterDto
import com.twilighty.yuyu.core.network.model.RsvpIdRequest
import java.lang.reflect.Proxy
import kotlinx.coroutines.test.runTest
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class CheckInListsRepositoryTest {
    /** Every call the repository made, by method name with its arguments after org and event. */
    private val calls = mutableListOf<Pair<String, List<Any?>>>()
    private var optionsAllow: String? = "OPTIONS, POST"
    private var roomAnswer: () -> ApiEnvelope<ListCheckInResultDto> = { ApiEnvelope(ok = true, data = result(session = true)) }

    private fun result(session: Boolean = false) = ListCheckInResultDto(
        listId = "list1",
        listName = "Swag",
        rsvpId = "r1",
        displayName = "Ada Lovelace",
        status = "CONFIRMED",
        checkedInAt = "2031-03-06T10:00:00Z",
        message = "Checked in to Swag",
        session = if (session) ListCheckInSessionDto("s1", "Building with sensors") else null,
    )

    private val api = Proxy.newProxyInstance(YuyuMobileApi::class.java.classLoader, arrayOf(YuyuMobileApi::class.java)) { proxy, method, args ->
        val rest = args?.drop(2)?.dropLast(1).orEmpty()
        when (method.name) {
            "toString" -> "FakeYuyuMobileApi"
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.get(0)
            "routeOptions" -> {
                calls += method.name to listOf(args!![0])
                val allow = optionsAllow
                if (allow == null) Response.error<Unit>(404, "".toResponseBody()) else Response.success(Unit, headersOf("Allow", allow))
            }
            else -> {
                calls += method.name to rest
                when (method.name) {
                    "checkInLists" -> ApiEnvelope(ok = true, data = CheckInListsDto(generatedAt = "2031-03-06T09:52:00Z"))
                    "checkInToList" -> ApiEnvelope(ok = true, data = result())
                    "undoListCheckIn" -> ApiEnvelope<Any>(ok = true, data = null)
                    "listLookup" -> ApiEnvelope(ok = true, data = ListLookupDto(listOf(ListGuestDto("r1", "Ada Lovelace", status = "CONFIRMED"))))
                    "listGuests" -> ApiEnvelope(ok = true, data = ListRosterDto())
                    "checkInToRoom" -> roomAnswer()
                    else -> error("Unexpected call: ${method.name}")
                }
            }
        }
    } as YuyuMobileApi

    private val server = object : ServerUrlProvider {
        override fun currentServer() = "https://yuyu.example/".toHttpUrl()
    }

    private val repository = CheckInListsRepositoryImpl(api, ServerCapabilities(api, server))

    @Test
    fun supportComesFromTheRoutesThemselves() = runTest {
        assertEquals(FeatureSupport.SUPPORTED, repository.listsSupport())
        assertEquals(FeatureSupport.SUPPORTED, repository.roomsSupport())
        assertEquals(
            listOf("orgs/_/events/_/check-in/lists/_", "orgs/_/events/_/check-in/rooms/_"),
            calls.map { it.second.single() },
        )
    }

    @Test
    fun anOlderServerHasNoLists() = runTest {
        optionsAllow = null
        assertEquals(FeatureSupport.UNSUPPORTED, repository.listsSupport())
        assertEquals(FeatureSupport.UNSUPPORTED, repository.roomsSupport())
    }

    @Test
    fun scansSendTheTrimmedCodeAndTypedGuestsTheirId() = runTest {
        val scanned = repository.checkInToListByCode("org", "ev1", "list1", "  https://yuyu.example/ticket/tk123  ", force = true)
        assertEquals("Checked in to Swag", (scanned as AppResult.Success).data.message)
        repository.checkInToListByRsvp("org", "ev1", "list1", "r1")

        val (first, second) = calls
        assertEquals("checkInToList", first.first)
        assertEquals(listOf("list1", CheckInRequest(rawInput = "https://yuyu.example/ticket/tk123", force = true)), first.second)
        assertEquals(listOf("list1", CheckInRequest(rsvpId = "r1", force = false)), second.second)
    }

    @Test
    fun undoNamesTheListAndTheGuest() = runTest {
        assertTrue(repository.undo("org", "ev1", "list1", "r1") is AppResult.Success)
        assertEquals("undoListCheckIn" to listOf("list1", RsvpIdRequest("r1")), calls.single())
    }

    @Test
    fun lookupNeedsTwoCharactersAndSendsAtMostTwoHundred() = runTest {
        val short = repository.lookup("org", "ev1", "list1", " a ")
        assertTrue((short as AppResult.Failure).error is AppError.InvalidRequest)
        assertTrue("no request for a one-letter search", calls.isEmpty())

        val rows = repository.lookup("org", "ev1", "list1", "x".repeat(250))
        assertEquals("r1", (rows as AppResult.Success).data.single().rsvpId)
        assertEquals(listOf("list1", "x".repeat(200)), calls.single().second)
    }

    @Test
    fun rosterLeavesOutABlankSearch() = runTest {
        repository.guests("org", "ev1", "list1", "notCollected", "   ", null)
        repository.guests("org", "ev1", "list1", "all", " ada ", "cursor-2")
        assertEquals(listOf("list1", "notCollected", null, null), calls[0].second)
        assertEquals(listOf("list1", "all", "ada", "cursor-2"), calls[1].second)
    }

    @Test
    fun roomScansNameTheRoomAndReturnTheServersSession() = runTest {
        val result = repository.checkInToRoomByCode("org", "ev1", "track1", "tk123")
        assertEquals("Building with sensors", (result as AppResult.Success).data.session?.title)
        assertEquals(listOf("track1", CheckInRequest(rawInput = "tk123")), calls.single().second)
    }

    @Test
    fun nothingOpenInTheRoomIsNoSessionWithTheServersMessage() = runTest {
        val message = "Nothing is open in Main Hall right now. Next: Building with sensors at 10:05."
        roomAnswer = { throw conflict("""{"ok":false,"error":{"code":"NO_SESSION","message":"$message"}}""") }

        val error = (repository.checkInToRoomByRsvp("org", "ev1", "track1", "r1") as AppResult.Failure).error
        assertEquals(AppError.Conflict(message, ApiErrorCode.NO_SESSION), error)
    }

    @Test
    fun theWaitlistNeedsForce() = runTest {
        roomAnswer = { throw conflict("""{"ok":false,"error":{"code":"NEEDS_FORCE","message":"Guest is on the waitlist."}}""") }
        val error = (repository.checkInToRoomByCode("org", "ev1", "track1", "tk") as AppResult.Failure).error
        assertEquals(AppError.NeedsForce("Guest is on the waitlist."), error)
        assertNull((error as? AppError.Conflict)?.code)
    }

    private fun conflict(body: String) = HttpException(
        Response.error<Any>(
            body.toResponseBody(),
            okhttp3.Response.Builder()
                .code(409).message("Conflict").protocol(Protocol.HTTP_1_1)
                .request(Request.Builder().url("https://yuyu.example/").build())
                .build(),
        ),
    )
}
