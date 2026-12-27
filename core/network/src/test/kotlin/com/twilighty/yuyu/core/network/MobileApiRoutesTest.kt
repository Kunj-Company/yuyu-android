package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.model.AckPushMessagesRequest
import com.twilighty.yuyu.core.network.model.AddWalkInRequest
import com.twilighty.yuyu.core.network.model.CheckInRequest
import com.twilighty.yuyu.core.network.model.JudgeScoreDto
import com.twilighty.yuyu.core.network.model.RegisterPushDeviceRequest
import com.twilighty.yuyu.core.network.model.RsvpIdRequest
import com.twilighty.yuyu.core.network.model.SaveJudgeScoresRequest
import com.twilighty.yuyu.core.network.model.SubmitJudgeReviewRequest
import com.twilighty.yuyu.core.network.model.UpdatePushCategoriesRequest
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/** Every route added for contract 1.10.0 hits the documented method, path, query and body. */
class MobileApiRoutesTest {
    private val server = MockWebServer()
    private lateinit var api: YuyuMobileApi

    @Before
    fun setUp() {
        server.start()
        api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .client(OkHttpClient())
            .addConverterFactory(NetworkJson.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(YuyuMobileApi::class.java)
    }

    @After
    fun tearDown() = server.close()

    private suspend fun expect(method: String, target: String, body: String? = null, call: suspend () -> Unit) {
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body("""{"ok":true,"data":null}""").build())
        call()
        val request = server.takeRequest()
        assertEquals(target, method, request.method)
        val url = request.url
        assertEquals(target, "/api/mobile/v1/$target", url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: ""))
        if (body != null) assertEquals(target, body, request.body?.utf8())
    }

    private val e = "orgs/o/events/e"

    @Test
    fun meRoutes() = runTest {
        expect("GET", "me/registrations/r1/team") { api.myRegistrationTeam("r1") }
        expect("GET", "me/registrations/r1/agenda") { api.agenda("r1") }
        expect("PUT", "me/registrations/r1/agenda/s1", "{}") { api.starAgendaSession("r1", "s1") }
        expect("DELETE", "me/registrations/r1/agenda/s1") { api.unstarAgendaSession("r1", "s1") }
        expect("GET", "me/following") { api.following() }
        expect("PUT", "me/following/makers", "{}") { api.follow("makers") }
        expect("DELETE", "me/following/makers") { api.unfollow("makers") }
        expect("GET", "me/push-devices") { api.pushDevices() }
        // Pull devices (provisional 1.11.0) register without a token.
        expect("POST", "me/push-devices", """{"platform":"android","deviceName":"Pixel 8"}""") {
            api.registerPushDevice(RegisterPushDeviceRequest(deviceName = "Pixel 8"))
        }
        expect("POST", "me/push-devices", """{"platform":"android"}""") { api.registerPushDevice(RegisterPushDeviceRequest()) }
        expect("PATCH", "me/push-devices/d1", """{"mutedCategories":["organiser"]}""") {
            api.updatePushDevice("d1", UpdatePushCategoriesRequest(listOf("organiser")))
        }
        expect("DELETE", "me/push-devices/d1") { api.deletePushDevice("d1") }
        expect("GET", "me/push-devices/d1/messages") { api.pushMessages("d1") }
        expect("POST", "me/push-devices/d1/messages/ack", """{"ids":["m1","m2"]}""") {
            api.ackPushMessages("d1", AckPushMessagesRequest(listOf("m1", "m2")))
        }
    }

    @Test
    fun organiserRoutes() = runTest {
        expect("POST", "$e/guests/r1/reaccept", "{}") { api.reacceptGuest("o", "e", "r1") }
        expect("GET", "$e/teams?status=LOOKING&q=byte&limit=20") { api.teams("o", "e", status = "LOOKING", query = "byte", limit = 20) }
        expect("POST", "$e/teams/t1/approve", "{}") { api.approveTeam("o", "e", "t1") }
        expect("POST", "$e/teams/t1/reject", "{}") { api.rejectTeam("o", "e", "t1") }
        expect("POST", "$e/teams/t1/promote", "{}") { api.promoteTeam("o", "e", "t1") }
        expect("GET", "$e/check-in/walk-ins") { api.walkInForm("o", "e") }
        expect("POST", "$e/check-in/walk-ins", """{"name":"Sam","email":"s@x.y","overrideCapacity":true}""") {
            api.addWalkIn("o", "e", AddWalkInRequest(name = "Sam", email = "s@x.y", overrideCapacity = true))
        }
        expect("GET", "$e/check-in/lists") { api.checkInLists("o", "e") }
        expect("POST", "$e/check-in/lists/l1", """{"rawInput":"QR","force":false}""") {
            api.checkInToList("o", "e", "l1", CheckInRequest(rawInput = "QR"))
        }
        expect("POST", "$e/check-in/lists/l1/undo", """{"rsvpId":"r1"}""") { api.undoListCheckIn("o", "e", "l1", RsvpIdRequest("r1")) }
        expect("GET", "$e/check-in/lists/l1/lookup?q=ro") { api.listLookup("o", "e", "l1", "ro") }
        expect("GET", "$e/check-in/lists/l1/guests?filter=notCollected&cursor=c") {
            api.listGuests("o", "e", "l1", filter = "notCollected", cursor = "c")
        }
        expect("POST", "$e/check-in/rooms/t1", """{"rsvpId":"r1","force":true}""") {
            api.checkInToRoom("o", "e", "t1", CheckInRequest(rsvpId = "r1", force = true))
        }
    }

    @Test
    fun judgingRoutes() = runTest {
        expect("GET", "$e/judging/submissions?filter=todo") { api.judgeSubmissions("o", "e", filter = "todo") }
        expect("GET", "$e/judging/next") { api.judgeNext("o", "e") }
        expect("GET", "$e/judging/criteria") { api.judgingCriteria("o", "e") }
        expect("GET", "$e/judging/submissions/p1") { api.judgeSubmission("o", "e", "p1") }
        expect("PUT", "$e/judging/submissions/p1/scores", """{"scores":[{"criterionId":"c1","score":3}]}""") {
            api.saveJudgeScores("o", "e", "p1", SaveJudgeScoresRequest(listOf(JudgeScoreDto("c1", 3))))
        }
        expect("POST", "$e/judging/submissions/p1/review", """{"comment":"Nice"}""") {
            api.submitJudgeReview("o", "e", "p1", SubmitJudgeReviewRequest(comment = "Nice"))
        }
    }
}
