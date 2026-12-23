package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.CertificateNotice
import com.twilighty.yuyu.core.network.model.FeedbackSubmitRequest
import com.twilighty.yuyu.core.network.model.FeedbackSubmitResultDto
import com.twilighty.yuyu.core.network.model.PublicEventResponseDto
import com.twilighty.yuyu.core.network.model.RsvpResultDto
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app's [NetworkJson] must accept every answer a current or future server may send for the attendee flows. */
class TolerantParsingTest {
    private fun <T> data(serializer: kotlinx.serialization.KSerializer<T>, json: String): T =
        NetworkJson.decodeFromString(ApiEnvelope.serializer(serializer), json).data!!

    @Test
    fun guestRsvpAnswerHasNoTicket() {
        val guest = data(RsvpResultDto.serializer(), """{"ok":true,"data":{"rsvpId":"","status":"CONFIRMED","ticketToken":null}}""")
        assertEquals("", guest.rsvpId)
        assertFalse(guest.hasTicket)
        // Missing fields and new statuses or fields never fail.
        val sparse = data(RsvpResultDto.serializer(), """{"ok":true,"data":{"status":"SOMETHING_NEW","teamId":"t1","extra":{"a":1}}}""")
        assertEquals("", sparse.rsvpId)
        assertEquals("SOMETHING_NEW", sparse.status)
        assertFalse(sparse.hasTicket)
        assertTrue(data(RsvpResultDto.serializer(), """{"ok":true,"data":{"rsvpId":"r","status":"CONFIRMED","ticketToken":"tkABCDEFGH"}}""").hasTicket)
    }

    @Test
    fun feedbackAnswerWithNoticeAndUnknownFields() {
        val result = data(FeedbackSubmitResultDto.serializer(), """{"ok":true,"data":{"certificateToken":null,"certificateNotice":"checked-in-only","future":true}}""")
        assertNull(result.certificateToken)
        assertEquals(CertificateNotice.CHECKED_IN_ONLY, result.certificateNotice)
    }

    @Test
    fun feedbackRequestOmitsAbsentTokenAndEmail() {
        val body = NetworkJson.encodeToJsonElement(FeedbackSubmitRequest.serializer(), FeedbackSubmitRequest("o", "e")).jsonObject
        assertFalse("ticketToken" in body)
        assertFalse("email" in body)
        val withToken = NetworkJson.encodeToJsonElement(FeedbackSubmitRequest.serializer(), FeedbackSubmitRequest("o", "e", ticketToken = "tkPERSONAL01")).jsonObject
        assertEquals("tkPERSONAL01", withToken["ticketToken"]!!.jsonPrimitive.content)
    }

    @Test
    fun publicEventToleratesGroupLinkVariantsAndNewFields() {
        val fixture = File(requireNotNull(javaClass.classLoader?.getResource("fixtures/public-event-grouped.json")).toURI()).readText()
        val root = NetworkJson.parseToJsonElement(fixture).jsonObject
        val event = root["data"]!!.jsonObject["event"]!!.jsonObject
        // A future entry mode, extra link fields and extra event fields.
        val changed = JsonObject(
            root + ("data" to JsonObject(
                root["data"]!!.jsonObject + ("event" to JsonObject(
                    event + ("eventGroup" to NetworkJson.parseToJsonElement("""{"title":"G","url":"https://yuyu.example/o/g/x","entry":"lottery","icon":"x"}""")) +
                        ("somethingNew" to NetworkJson.parseToJsonElement("[1,2]")),
                )),
            )),
        )
        val dto = NetworkJson.decodeFromString(ApiEnvelope.serializer(PublicEventResponseDto.serializer()), changed.toString()).data!!
        assertEquals("lottery", dto.event.eventGroup?.entry)
        // Without the link (older servers, unpublished group) it is simply absent.
        val without = JsonObject(root + ("data" to JsonObject(root["data"]!!.jsonObject + ("event" to JsonObject(event - "eventGroup" - "registrationMode")))))
        val plain = NetworkJson.decodeFromString(ApiEnvelope.serializer(PublicEventResponseDto.serializer()), without.toString()).data!!
        assertNull(plain.event.eventGroup)
        assertNull(plain.event.registrationMode)
    }
}
