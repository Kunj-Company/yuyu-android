package com.twilighty.yuyu.push

import com.twilighty.yuyu.navigation.DeepLink
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A notification's `data.url` only ever opens a path on the signed-in server. */
class PushLinksTest {
    private val server = "https://events.example.org/".toHttpUrl()
    private val origin = PushLinks.origin(server)

    private fun link(path: String, from: String? = origin) = PushLinks.toDeepLink(PushTap(path, from), server)

    @Test
    fun eventTicketAndFeedbackPagesOpenInTheApp() {
        assertEquals(DeepLink.Event("civic-tech", "meetup"), link("/civic-tech/meetup"))
        assertEquals(DeepLink.Feedback("civic-tech", "meetup", null), link("/civic-tech/meetup/feedback"))
        assertEquals(DeepLink.Ticket("abcdefgh1234"), link("/ticket/abcdefgh1234"))
    }

    @Test
    fun accountPagesTheAppHasOpenInTheApp() {
        assertEquals(DeepLink.MyTickets, link("/account/registrations"))
        assertEquals(DeepLink.Notifications, link("/account/notifications"))
    }

    @Test
    fun otherPagesOfTheSiteOpenInTheBrowser() {
        assertEquals(
            DeepLink.OpenInBrowser("https://events.example.org/civic-tech/meetup/sessions/s1"),
            link("/civic-tech/meetup/sessions/s1"),
        )
        assertEquals(
            DeepLink.OpenInBrowser("https://events.example.org/dashboard/civic-tech/events/e1/guests?status=pending"),
            link("/dashboard/civic-tech/events/e1/guests?status=pending"),
        )
    }

    @Test
    fun anythingButAPlainPathIsIgnored() {
        listOf(
            "https://evil.example/civic-tech/meetup",
            "//evil.example/civic-tech/meetup",
            "/\\evil.example/x",
            "javascript:alert(1)",
            "civic-tech/meetup",
            "",
            "/civic-tech/meetup\nx",
            "/a b",
            "/" + "a".repeat(3000),
        ).forEach { path -> assertNull("must ignore '$path'", link(path)) }
    }

    @Test
    fun aNotificationForAnotherServerIsIgnored() {
        assertNull(link("/civic-tech/meetup", from = "https://other.example.org:443"))
    }

    @Test
    fun notificationsAndroidShowedItselfUseTheSignedInServer() {
        assertEquals(DeepLink.Event("civic-tech", "meetup"), link("/civic-tech/meetup", from = null))
    }

    @Test
    fun dotSegmentsCannotLeaveTheServer() {
        val url = PushLinks.resolve("/../../civic-tech/meetup", server)
        assertEquals("events.example.org", url?.host)
    }

    @Test
    fun aServerUnderASubPathKeepsItsPrefix() {
        val sub = "https://example.org/yuyu/".toHttpUrl()
        assertEquals("https://example.org/yuyu/civic-tech/meetup", PushLinks.resolve("/civic-tech/meetup", sub).toString())
        assertEquals(DeepLink.Event("civic-tech", "meetup"), PushLinks.toDeepLink(PushTap("/civic-tech/meetup", null), sub))
    }

    @Test
    fun tapsComeFromOurNotificationsOrFromThoseAndroidShowed() {
        assertEquals(PushTap("/a/b", origin), PushLinks.tapFrom(PushLinks.ACTION_OPEN, "/a/b", null, origin))
        // Shown by Android while the app was closed: the launcher intent carries the data as extras.
        assertEquals(PushTap("/a/b", null), PushLinks.tapFrom("android.intent.action.MAIN", "/a/b", "event-message", null))
        assertEquals(PushTap("/a/b", null), PushLinks.tapFrom(null, "/a/b", "event-message", null))
        // A plain launch, or a link: not a notification.
        assertNull(PushLinks.tapFrom("android.intent.action.MAIN", null, null, null))
        assertNull(PushLinks.tapFrom("android.intent.action.MAIN", "/a/b", null, null))
        assertNull(PushLinks.tapFrom("android.intent.action.VIEW", "/a/b", "event-message", null))
    }

    @Test
    fun everyKnownKindHasItsCategoryChannel() {
        assertEquals("essential", PushChannels.channelFor("registration-approved"))
        assertEquals("essential", PushChannels.channelFor("event-cancelled"))
        assertEquals("essential", PushChannels.channelFor("event-moved"))
        assertEquals("essential", PushChannels.channelFor("session-moved"))
        assertEquals("event_messages", PushChannels.channelFor("event-message"))
        assertEquals("org_announcements", PushChannels.channelFor("follower-new-event"))
        assertEquals("organiser", PushChannels.channelFor("approval-digest"))
        assertEquals(PushChannels.OTHER, PushChannels.channelFor("something-new"))
        assertEquals(PushChannels.OTHER, PushChannels.channelFor(null))
    }
}
