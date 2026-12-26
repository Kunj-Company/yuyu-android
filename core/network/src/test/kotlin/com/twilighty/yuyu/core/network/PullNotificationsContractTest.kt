package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.network.capability.MobileFeature
import com.twilighty.yuyu.core.network.model.AckPushMessagesRequest
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.PushCategory
import com.twilighty.yuyu.core.network.model.PushDeviceResultDto
import com.twilighty.yuyu.core.network.model.PushMessagesDto
import com.twilighty.yuyu.core.network.model.PushPlatform
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PROVISIONAL: pulled notifications (mobile API 1.11.0, still being built on
 * the server). The fixtures in `provisional-fixtures/` were written by hand
 * from the proposed contract, not copied from the server. When the server's
 * fixtures arrive, copy them into `docs/mobile-api-fixtures/` and
 * `fixtures/`, map them in [FixtureContractTest], and delete this test and
 * `provisional-fixtures/`.
 */
class PullNotificationsContractTest {
    private val strict = Json {
        ignoreUnknownKeys = false
        explicitNulls = false
        isLenient = false
    }

    private fun read(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("provisional-fixtures/$name")) { "missing $name" }.readText()

    private fun <T> decode(name: String, serializer: KSerializer<T>): T {
        val text = read(name)
        // Strict (every field modelled) and with the app's own tolerant decoder.
        val envelope = strict.decodeFromString(ApiEnvelope.serializer(serializer), text)
        NetworkJson.decodeFromString(ApiEnvelope.serializer(serializer), text)
        assertTrue(envelope.ok)
        return requireNotNull(envelope.data)
    }

    @Test
    fun queuedMessagesDecode() {
        val messages = decode("push-messages.json", PushMessagesDto.serializer()).messages
        assertEquals(listOf("cmpushmsg0001", "cmpushmsg0002"), messages.map { it.id })
        val first = messages.first()
        assertEquals("registration-approved", first.kind)
        assertEquals(PushCategory.ESSENTIAL, first.category)
        assertEquals("/ticket/abcdefgh1234", first.url)
        assertEquals("rsvp-cmrsvp0001", first.tag)
        assertEquals("2026-12-27T09:00:00.000Z", first.expiresAt)
        assertNull(messages[1].tag)
        assertTrue(decode("push-messages-empty.json", PushMessagesDto.serializer()).messages.isEmpty())
    }

    @Test
    fun aPullDeviceDecodes() {
        val device = decode("push-device-pull.json", PushDeviceResultDto.serializer()).device
        assertEquals(PushPlatform.ANDROID, device.platform)
        assertTrue(device.thisApp)
    }

    @Test
    fun theAcknowledgementIsEmpty() {
        val envelope = NetworkJson.decodeFromString(ApiEnvelope.serializer(JsonElement.serializer()), read("push-messages-ack.json"))
        assertTrue(envelope.ok)
        assertEquals(
            """{"ids":["cmpushmsg0001","cmpushmsg0002"]}""",
            NetworkJson.encodeToString(AckPushMessagesRequest.serializer(), AckPushMessagesRequest(listOf("cmpushmsg0001", "cmpushmsg0002"))),
        )
    }

    @Test
    fun aMessageWithOnlyTheEssentialsDecodes() {
        val messages = NetworkJson.decodeFromString(
            ApiEnvelope.serializer(PushMessagesDto.serializer()),
            """{"ok":true,"data":{"messages":[{"id":"m1","title":"Hello","newField":1}]}}""",
        ).data!!.messages
        assertEquals("m1", messages.single().id)
        assertNull(messages.single().url)
        assertNull(messages.single().expiresAt)
    }

    @Test
    fun theFeatureIsProbedOnTheMessagesRoute() {
        assertEquals("me/push-devices/_/messages", MobileFeature.PULL_NOTIFICATIONS.probePath)
        assertEquals("GET", MobileFeature.PULL_NOTIFICATIONS.method)
        assertEquals("1.11.0", MobileFeature.PULL_NOTIFICATIONS.sinceContract)
    }
}
