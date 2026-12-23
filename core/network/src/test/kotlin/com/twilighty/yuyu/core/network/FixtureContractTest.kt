package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.network.error.ApiErrorParser
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.BroadcastMetaDto
import com.twilighty.yuyu.core.network.model.CheckInPreviewDto
import com.twilighty.yuyu.core.network.model.CheckInResultDto
import com.twilighty.yuyu.core.network.model.CheckInStatsDto
import com.twilighty.yuyu.core.network.model.EventGroupEntry
import com.twilighty.yuyu.core.network.model.GuestPageDto
import com.twilighty.yuyu.core.network.model.LookupRowsDto
import com.twilighty.yuyu.core.network.model.MeDto
import com.twilighty.yuyu.core.network.model.OrgEventDetailResponseDto
import com.twilighty.yuyu.core.network.model.OrgEventsDto
import com.twilighty.yuyu.core.network.model.OrgScheduleDto
import com.twilighty.yuyu.core.network.model.RegistrationStateDto
import com.twilighty.yuyu.core.network.model.PublicEventResponseDto
import com.twilighty.yuyu.core.network.model.RegistrationsDto
import com.twilighty.yuyu.core.network.model.SessionDto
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
 * test resources; contract 1.6.0) with the app's DTOs. Fixtures the app fully
 * models use a **strict** decoder: an unknown or renamed field fails the
 * build, so model drift is caught here. Fixtures for fields the app doesn't
 * model yet ([lenient]) and for features it has no screens for ([unused]) must
 * still decode with the app's own tolerant [NetworkJson], so they can never
 * crash it. When the backend adds a fixture, add it to one of the three maps.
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
    )

    /**
     * Fixtures with fields the app doesn't model yet (none at the moment).
     * Move each to [serializers] once its DTO carries every field.
     */
    private val lenient: Map<String, KSerializer<*>> = emptyMap()

    /** Teams and judging: no screens in the app yet. */
    private val unused = setOf(
        "my-team.json", "team.json", "teams.json", "judging-criteria.json",
        "judge-next.json", "judge-scores-saved.json", "judge-submission.json", "judge-submissions.json",
    )

    private fun fixtureDir(): File {
        val url = requireNotNull(javaClass.classLoader?.getResource("fixtures/session.json")) { "fixtures missing" }
        return File(url.toURI()).parentFile
    }

    private fun read(name: String) = File(fixtureDir(), name).readText()

    @Test
    fun everyFixtureHasADtoMapping() {
        val files = fixtureDir().listFiles { f -> f.extension == "json" }!!.map { it.name }.toSet()
        assertEquals("Fixtures without a DTO mapping", emptySet<String>(), files - serializers.keys - lenient.keys - unused)
        assertEquals("Mapped fixtures that no longer exist", emptySet<String>(), serializers.keys + lenient.keys + unused - files)
    }

    @Test
    fun lenientAndUnusedFixturesDecodeWithTheAppsJson() {
        lenient.forEach { (name, serializer) ->
            val decoded = runCatching { NetworkJson.decodeFromString(serializer, read(name)) as ApiEnvelope<*> }
            assertTrue("$name failed: ${decoded.exceptionOrNull()?.message}", decoded.isSuccess)
            assertNotNull("$name data", decoded.getOrThrow().data)
        }
        unused.forEach { name ->
            val envelope = NetworkJson.decodeFromString(ApiEnvelope.serializer(JsonElement.serializer()), read(name))
            assertTrue(name, envelope.ok)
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
}
