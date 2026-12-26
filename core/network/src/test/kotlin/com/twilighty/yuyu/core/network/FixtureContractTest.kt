package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.network.error.ApiErrorParser
import com.twilighty.yuyu.core.network.model.AddWalkInRequest
import com.twilighty.yuyu.core.network.model.AgendaDto
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.BroadcastMetaDto
import com.twilighty.yuyu.core.network.model.CheckInListsDto
import com.twilighty.yuyu.core.network.model.CheckInPreviewDto
import com.twilighty.yuyu.core.network.model.CheckInResultDto
import com.twilighty.yuyu.core.network.model.CheckInStatsDto
import com.twilighty.yuyu.core.network.model.EventGroupEntry
import com.twilighty.yuyu.core.network.model.FollowResultDto
import com.twilighty.yuyu.core.network.model.FollowStatus
import com.twilighty.yuyu.core.network.model.FollowingDto
import com.twilighty.yuyu.core.network.model.GuestPageDto
import com.twilighty.yuyu.core.network.model.JudgeNextDto
import com.twilighty.yuyu.core.network.model.JudgeScoreDto
import com.twilighty.yuyu.core.network.model.JudgeScoresSavedDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionDetailDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionPageDto
import com.twilighty.yuyu.core.network.model.JudgingCriteriaDto
import com.twilighty.yuyu.core.network.model.JudgingStatus
import com.twilighty.yuyu.core.network.model.ListCheckInResultDto
import com.twilighty.yuyu.core.network.model.ListLookupDto
import com.twilighty.yuyu.core.network.model.ListRosterDto
import com.twilighty.yuyu.core.network.model.LookupRowsDto
import com.twilighty.yuyu.core.network.model.MeDto
import com.twilighty.yuyu.core.network.model.MyReviewStatus
import com.twilighty.yuyu.core.network.model.MyTeamResultDto
import com.twilighty.yuyu.core.network.model.OrgEventDetailResponseDto
import com.twilighty.yuyu.core.network.model.OrgEventsDto
import com.twilighty.yuyu.core.network.model.OrgScheduleDto
import com.twilighty.yuyu.core.network.model.OrganiserTeamDto
import com.twilighty.yuyu.core.network.model.PublicEventResponseDto
import com.twilighty.yuyu.core.network.model.PushCategory
import com.twilighty.yuyu.core.network.model.PushDeviceResultDto
import com.twilighty.yuyu.core.network.model.PushDevicesDto
import com.twilighty.yuyu.core.network.model.PushPlatform
import com.twilighty.yuyu.core.network.model.RegisterPushDeviceRequest
import com.twilighty.yuyu.core.network.model.RegistrationStateDto
import com.twilighty.yuyu.core.network.model.RegistrationsDto
import com.twilighty.yuyu.core.network.model.RsvpStatus
import com.twilighty.yuyu.core.network.model.SessionDto
import com.twilighty.yuyu.core.network.model.TeamPageDto
import com.twilighty.yuyu.core.network.model.TeamRole
import com.twilighty.yuyu.core.network.model.WalkInAddedDto
import com.twilighty.yuyu.core.network.model.WalkInFormDto
import java.io.File
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deserialises every server fixture (docs/mobile-api-fixtures, copied into
 * test resources; contract 1.10.0, server commit 82fb52d5) with the app's DTOs. Fixtures the app fully
 * models use a **strict** decoder: an unknown or renamed field fails the
 * build, so model drift is caught here. Fixtures for fields the app doesn't
 * model yet ([lenient]) must still decode with the app's own tolerant
 * [NetworkJson], so they can never crash it. When the backend adds a fixture,
 * add it to one of the two maps.
 */
class FixtureContractTest {
    private val strict = Json {
        ignoreUnknownKeys = false
        explicitNulls = false
        isLenient = false
    }

    private val serializers: Map<String, KSerializer<*>> = mapOf(
        "broadcasts-meta.json" to ApiEnvelope.serializer(BroadcastMetaDto.serializer()),
        "error.json" to ApiEnvelope.serializer(JsonElement.serializer()),
        "error-team-member.json" to ApiEnvelope.serializer(JsonElement.serializer()),
        "guests.json" to ApiEnvelope.serializer(GuestPageDto.serializer()),
        "me.json" to ApiEnvelope.serializer(MeDto.serializer()),
        "org-events.json" to ApiEnvelope.serializer(OrgEventsDto.serializer()),
        "org-event-detail.json" to ApiEnvelope.serializer(OrgEventDetailResponseDto.serializer()),
        "registration-state.json" to ApiEnvelope.serializer(RegistrationStateDto.serializer()),
        "public-event.json" to ApiEnvelope.serializer(PublicEventResponseDto.serializer()),
        "public-event-grouped.json" to ApiEnvelope.serializer(PublicEventResponseDto.serializer()),
        "schedule.json" to ApiEnvelope.serializer(OrgScheduleDto.serializer()),
        "registrations.json" to ApiEnvelope.serializer(RegistrationsDto.serializer()),
        "session.json" to ApiEnvelope.serializer(SessionDto.serializer()),
        "check-in-preview.json" to ApiEnvelope.serializer(CheckInPreviewDto.serializer()),
        "check-in-daily.json" to ApiEnvelope.serializer(CheckInResultDto.serializer()),
        "check-in-main-entry-note.json" to ApiEnvelope.serializer(CheckInResultDto.serializer()),
        "check-in-stats-daily.json" to ApiEnvelope.serializer(CheckInStatsDto.serializer()),
        "lookup-daily.json" to ApiEnvelope.serializer(LookupRowsDto.serializer()),
        // Teams and judging (before 1.6.0).
        "my-team.json" to ApiEnvelope.serializer(MyTeamResultDto.serializer()),
        "team.json" to ApiEnvelope.serializer(OrganiserTeamDto.serializer()),
        "teams.json" to ApiEnvelope.serializer(TeamPageDto.serializer()),
        "judging-criteria.json" to ApiEnvelope.serializer(JudgingCriteriaDto.serializer()),
        "judge-next.json" to ApiEnvelope.serializer(JudgeNextDto.serializer()),
        "judge-scores-saved.json" to ApiEnvelope.serializer(JudgeScoresSavedDto.serializer()),
        "judge-submission.json" to ApiEnvelope.serializer(JudgeSubmissionDetailDto.serializer()),
        "judge-submissions.json" to ApiEnvelope.serializer(JudgeSubmissionPageDto.serializer()),
        // 1.7.0 add walk-in.
        "walk-in-form.json" to ApiEnvelope.serializer(WalkInFormDto.serializer()),
        "walk-in-added.json" to ApiEnvelope.serializer(WalkInAddedDto.serializer()),
        // 1.8.0 personal agenda.
        "agenda.json" to ApiEnvelope.serializer(AgendaDto.serializer()),
        // 1.9.0 check-in lists and rooms.
        "check-in-lists.json" to ApiEnvelope.serializer(CheckInListsDto.serializer()),
        "list-check-in-room.json" to ApiEnvelope.serializer(ListCheckInResultDto.serializer()),
        "list-guests.json" to ApiEnvelope.serializer(ListRosterDto.serializer()),
        "list-lookup.json" to ApiEnvelope.serializer(ListLookupDto.serializer()),
        "error-no-session.json" to ApiEnvelope.serializer(JsonElement.serializer()),
        // Following and 1.10.0 push devices.
        "following.json" to ApiEnvelope.serializer(FollowingDto.serializer()),
        "follow-result.json" to ApiEnvelope.serializer(FollowResultDto.serializer()),
        "push-devices.json" to ApiEnvelope.serializer(PushDevicesDto.serializer()),
        "push-device.json" to ApiEnvelope.serializer(PushDeviceResultDto.serializer()),
    )

    /**
     * Fixtures with fields the app doesn't model yet (none at the moment).
     * Move each to [serializers] once its DTO carries every field.
     */
    private val lenient: Map<String, KSerializer<*>> = emptyMap()


    private fun fixtureDir(): File {
        val url = requireNotNull(javaClass.classLoader?.getResource("fixtures/session.json")) { "fixtures missing" }
        return File(url.toURI()).parentFile
    }

    private fun read(name: String) = File(fixtureDir(), name).readText()

    @Test
    fun everyFixtureHasADtoMapping() {
        val files = fixtureDir().listFiles { f -> f.extension == "json" }!!.map { it.name }.toSet()
        assertEquals("Fixtures without a DTO mapping", emptySet<String>(), files - serializers.keys - lenient.keys)
        assertEquals("Mapped fixtures that no longer exist", emptySet<String>(), serializers.keys + lenient.keys - files)
    }

    @Test
    fun everyFixtureDecodesWithTheAppsJson() {
        (serializers + lenient).forEach { (name, serializer) ->
            val decoded = runCatching { NetworkJson.decodeFromString(serializer, read(name)) as ApiEnvelope<*> }
            assertTrue("$name failed: ${decoded.exceptionOrNull()?.message}", decoded.isSuccess)
            if (!name.startsWith("error")) assertNotNull("$name data", decoded.getOrThrow().data)
        }
    }

    @Test
    fun groupedPublicEventCarriesTheGroupLink() {
        val data = strict.decodeFromString(ApiEnvelope.serializer(PublicEventResponseDto.serializer()), read("public-event-grouped.json")).data!!
        val group = requireNotNull(data.event.eventGroup)
        assertEquals("Community Open Day", group.title)
        assertEquals("https://yuyu.example/civic-tech/g/community-open-day", group.url)
        assertEquals(EventGroupEntry.BOTH, group.entry)
        // Earlier apps keep showing it as closed.
        assertFalse(data.event.registrationOpen)
        assertNull(strict.decodeFromString(ApiEnvelope.serializer(PublicEventResponseDto.serializer()), read("public-event.json")).data!!.event.eventGroup)
    }

    @Test
    fun registrationsCarryTeamsAndMeCarriesJudging() {
        val regs = strict.decodeFromString(ApiEnvelope.serializer(RegistrationsDto.serializer()), read("registrations.json")).data!!
        val team = requireNotNull(regs.upcoming.first().team)
        assertEquals("Byte Club", team.name)
        assertEquals(3, team.members.size)
        assertEquals("TEAM", regs.upcoming.first().event.registrationMode)
        val me = strict.decodeFromString(ApiEnvelope.serializer(MeDto.serializer()), read("me.json")).data!!
        assertEquals("OPEN", me.judging.single().judgingStatus)
    }

    @Test
    fun teamMemberErrorKeepsTheServerMessage() {
        val error = ApiErrorParser.parse(409, read("error-team-member.json"))
        assertTrue(error is AppError.Conflict)
        assertTrue(error.message.startsWith("This registration belongs to a team."))
    }

    @Test
    fun everyFixtureDecodesStrictly() {
        serializers.forEach { (name, serializer) ->
            val decoded = runCatching { strict.decodeFromString(serializer, read(name)) }
            assertTrue("$name failed: ${decoded.exceptionOrNull()?.message}", decoded.isSuccess)
            val envelope = decoded.getOrThrow() as ApiEnvelope<*>
            if (name.startsWith("error")) assertFalse(envelope.ok) else assertNotNull("$name data", envelope.data)
        }
    }

    @Test
    fun publicEventCarriesNewContractFields() {
        val data = strict.decodeFromString(ApiEnvelope.serializer(PublicEventResponseDto.serializer()), read("public-event.json")).data!!
        assertFalse(data.event.registrationFull)
        assertNull(data.event.onlineUrl)
        val dietary = data.registration.fields.first { it.key == "dietary" }
        assertEquals("attending_dinner", dietary.showIf?.fieldKey)
        assertEquals(listOf("Yes"), dietary.showIf?.values)
        assertEquals(3, dietary.settings.maxSelections)
        assertEquals(10, data.schedule.first().sessions[1].delayMinutes)
    }

    @Test
    fun sessionTokensAreOpaqueAndNeverPrinted() {
        val session = strict.decodeFromString(ApiEnvelope.serializer(SessionDto.serializer()), read("session.json")).data!!
        assertTrue(session.accessToken.startsWith("yma_"))
        assertTrue(session.refreshToken.startsWith("ymr_"))
        assertFalse(session.toString().contains("yma_"))
        assertFalse(session.toString().contains("ymr_"))
        // Contract 1.6.0 known-device token: opaque, and a secret too.
        assertTrue(session.deviceToken!!.startsWith("ykd_"))
        assertFalse(session.toString().contains("ykd_"))
    }

    @Test
    fun errorFixtureParsesToTypedError() {
        val error = ApiErrorParser.parse(400, read("error.json"))
        assertTrue(error is AppError.InvalidRequest)
        error as AppError.InvalidRequest
        assertEquals("Invalid input.", error.message)
        assertEquals(listOf("Name is required"), error.fieldErrors["name"])
    }

    @Test
    fun registrationStateExposesManualClose() {
        val state = strict.decodeFromString(ApiEnvelope.serializer(RegistrationStateDto.serializer()), read("registration-state.json")).data!!
        assertTrue(state.registrationManuallyClosed)
        assertFalse(state.registrationOpen)
        val detail = strict.decodeFromString(ApiEnvelope.serializer(OrgEventDetailResponseDto.serializer()), read("org-event-detail.json")).data!!
        assertFalse(detail.event.registrationManuallyClosed)
        assertEquals(42, detail.counts?.confirmed)
    }

    @Test
    fun organiserCountsCarryCapacityUsed() {
        val detail = strict.decodeFromString(ApiEnvelope.serializer(OrgEventDetailResponseDto.serializer()), read("org-event-detail.json")).data!!
        assertEquals(42, detail.counts?.capacityUsed)
        assertEquals(42, detail.counts?.placesTaken)
        val events = strict.decodeFromString(ApiEnvelope.serializer(OrgEventsDto.serializer()), read("org-events.json")).data!!
        assertEquals(42, events.events.first().counts?.capacityUsed)
    }

    @Test
    fun checkInPreviewGateNeedsForce() {
        val preview = NetworkJson.decodeFromString(ApiEnvelope.serializer(CheckInPreviewDto.serializer()), read("check-in-preview.json")).data!!
        assertFalse(preview.gate.ok)
        assertTrue(preview.gate.needsForce)
    }

    @Test
    fun perDayAndMainEntryFieldsDecode() {
        val daily = strict.decodeFromString(ApiEnvelope.serializer(CheckInResultDto.serializer()), read("check-in-daily.json")).data!!
        assertEquals("2031-03-07", daily.checkInDay?.date)
        assertEquals("Day 2 · Fri 7 Mar", daily.checkInDay?.label)
        assertEquals("2031-03-06T04:05:00.000Z", daily.firstCheckedInAt)
        val note = strict.decodeFromString(ApiEnvelope.serializer(CheckInResultDto.serializer()), read("check-in-main-entry-note.json")).data!!
        assertTrue(note.notAtMainEntryToday)
        assertFalse(daily.notAtMainEntryToday)
        val stats = strict.decodeFromString(ApiEnvelope.serializer(CheckInStatsDto.serializer()), read("check-in-stats-daily.json")).data!!
        assertEquals(98, stats.checkedInAnyDay)
        assertEquals(listOf(87, 41), stats.days.map { it.checkedIn })
        val preview = strict.decodeFromString(ApiEnvelope.serializer(CheckInPreviewDto.serializer()), read("check-in-preview.json")).data!!
        assertEquals("Byte Club", preview.teamName)
    }

    private fun <T> decode(name: String, serializer: KSerializer<T>): T =
        strict.decodeFromString(ApiEnvelope.serializer(serializer), read(name)).data!!

    @Test
    fun teamsDecodeWithUpperCaseCounts() {
        val page = decode("teams.json", TeamPageDto.serializer())
        assertEquals(7, page.counts.all)
        assertEquals(2, page.counts.pendingApproval)
        assertEquals(2, page.counts.looking)
        val incomplete = page.teams.single { it.incomplete }
        assertEquals(RsvpStatus.PENDING_APPROVAL, incomplete.status)
        assertEquals(2, incomplete.minSize)
        assertEquals("clrsvp000000000000000021", page.teams.first().members.first().rsvpId)
        assertEquals(TeamRole.MEMBER, decode("my-team.json", MyTeamResultDto.serializer()).team?.role)
        assertEquals("Night Owls", decode("team.json", OrganiserTeamDto.serializer()).name)
    }

    @Test
    fun judgingDecodes() {
        val list = decode("judge-submissions.json", JudgeSubmissionPageDto.serializer())
        assertEquals(JudgingStatus.OPEN, list.judgingStatus)
        assertEquals(9, list.counts.todo)
        assertNull(list.submissions[1].teamName)
        assertEquals(MyReviewStatus.NONE, list.submissions[1].myReview.status)
        val next = decode("judge-next.json", JudgeNextDto.serializer())
        assertEquals(9, next.remaining)
        assertEquals(listOf(JudgeScoreDto("clcrit0000000000000000001", 8)), next.next?.myScores)
        assertNull(next.next?.mySubmittedAt)
        assertEquals(10, decode("judging-criteria.json", JudgingCriteriaDto.serializer()).criteria.first().maxScore)
        assertEquals(MyReviewStatus.DRAFT, decode("judge-scores-saved.json", JudgeScoresSavedDto.serializer()).myReview.status)
        assertEquals("https://bus-buddy.example/", decode("judge-submission.json", JudgeSubmissionDetailDto.serializer()).submission.links.demo)
    }

    @Test
    fun walkInsDecode() {
        val form = decode("walk-in-form.json", WalkInFormDto.serializer())
        assertTrue(form.available)
        assertEquals("tshirt_size", form.questions.single().key)
        assertFalse(form.canOverride)
        val added = decode("walk-in-added.json", WalkInAddedDto.serializer())
        assertEquals(119, added.placesTaken)
        assertTrue(added.emailed)
        assertEquals(RsvpStatus.CONFIRMED, added.result.status)
    }

    @Test
    fun agendaDecodes() {
        val agenda = decode("agenda.json", AgendaDto.serializer())
        assertTrue(agenda.open)
        assertEquals(listOf("clsession00000000000000003"), agenda.sessions[1].clashesWith)
        assertEquals(15, agenda.sessions[1].delayMinutes)
    }

    @Test
    fun checkInListsAndRoomsDecode() {
        val lists = decode("check-in-lists.json", CheckInListsDto.serializer())
        assertNull(lists.lists.first().session)
        assertEquals("2031-03-06", lists.lists[1].eventDay)
        assertEquals("cltrack0000000000000000001", lists.lists[2].session?.trackId)
        val room = lists.rooms.single()
        assertEquals("cllist00000000000000000004", room.current?.listId)
        assertNull(room.next)
        val result = decode("list-check-in-room.json", ListCheckInResultDto.serializer())
        assertEquals("Building with sensors", result.session?.title)
        assertFalse(result.alreadyCheckedIn)
        val roster = decode("list-guests.json", ListRosterDto.serializer())
        assertEquals(78, roster.counts?.notCollected)
        assertFalse(roster.guests[1].eligible)
        assertNull(decode("list-lookup.json", ListLookupDto.serializer()).rows[1].email)
    }

    @Test
    fun noSessionErrorKeepsItsCodeAndMessage() {
        val error = ApiErrorParser.parse(409, read("error-no-session.json"))
        assertEquals(AppError.Conflict("Nothing is open in Main Hall right now. Next: Closing panel.", ApiErrorCode.NO_SESSION), error)
    }

    @Test
    fun followingAndPushDevicesDecode() {
        val following = decode("following.json", FollowingDto.serializer())
        assertNull(following.organisations[1].logoUrl)
        assertEquals(FollowStatus.CONFIRMATION_SENT, decode("follow-result.json", FollowResultDto.serializer()).status)
        val push = decode("push-devices.json", PushDevicesDto.serializer())
        assertTrue(push.available.android)
        assertEquals(
            listOf(PushCategory.ESSENTIAL, PushCategory.EVENT_MESSAGES, PushCategory.ORG_ANNOUNCEMENTS, PushCategory.ORGANISER),
            push.categories.map { it.key },
        )
        assertTrue(push.devices.first().thisApp)
        assertEquals(listOf(PushCategory.ORG_ANNOUNCEMENTS), push.devices[1].mutedCategories)
        val device = decode("push-device.json", PushDeviceResultDto.serializer()).device
        assertEquals(PushPlatform.IOS, device.platform)
        assertNull(device.lastSuccessAt)
    }

    @Test
    fun pushTokenIsNeverPrinted() {
        val request = RegisterPushDeviceRequest(token = "fcm-secret-token", deviceName = "Pixel 8")
        assertFalse(request.toString().contains("fcm-secret-token"))
        assertEquals(
            """{"token":"fcm-secret-token","platform":"android","deviceName":"Pixel 8"}""",
            NetworkJson.encodeToString(RegisterPushDeviceRequest.serializer(), request),
        )
    }

    @Test
    fun walkInRequestOmitsWhatIsNotSet() {
        assertEquals(
            """{"name":"Sam","overrideCapacity":false}""",
            NetworkJson.encodeToString(AddWalkInRequest.serializer(), AddWalkInRequest(name = "Sam")),
        )
    }
}
