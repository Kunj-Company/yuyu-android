package com.twilighty.yuyu

import com.twilighty.yuyu.navigation.DeepLink
import com.twilighty.yuyu.navigation.DeepLinkParser
import com.twilighty.yuyu.navigation.SignedOutLinks
import org.junit.Assert.assertEquals
import org.junit.Test

class DeepLinkParserTest {
    private fun https(path: String, query: String? = null): DeepLink? {
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        return DeepLinkParser.parse("https", "yuyu.example", segments, query, "https://yuyu.example$path")
    }

    @Test
    fun mapsAppDestinations() {
        assertEquals(DeepLink.Ticket("tkABCDEFGH123"), https("/ticket/tkABCDEFGH123"))
        assertEquals(DeepLink.Event("civic-tech", "spring-hack-night"), https("/civic-tech/spring-hack-night"))
        assertEquals(DeepLink.Feedback("civic-tech", "spring-hack-night"), https("/civic-tech/spring-hack-night/feedback"))
        assertEquals(DeepLink.ShortCode("aB3x9Kq"), https("/aB3x9Kq"))
        assertEquals(DeepLink.Station("civic-tech", "spring-hack-night"), https("/civic-tech/spring-hack-night/check-in"))
        assertEquals(DeepLink.Discover("music"), https("/discover", "q=music"))
    }

    @Test
    fun personalFeedbackLinkKeepsItsTicketToken() {
        assertEquals(
            DeepLink.Feedback("civic-tech", "spring-hack-night", "tkPERSONALfeedback_01"),
            https("/civic-tech/spring-hack-night/feedback", "t=tkPERSONALfeedback_01"),
        )
        // Anything that isn't a ticket token is dropped; the form still opens.
        assertEquals(DeepLink.Feedback("civic-tech", "spring-hack-night"), https("/civic-tech/spring-hack-night/feedback", "t=short"))
        assertEquals(DeepLink.Feedback("civic-tech", "spring-hack-night"), https("/civic-tech/spring-hack-night/feedback", "t=%ZZbad"))
        assertEquals(DeepLink.Feedback("civic-tech", "spring-hack-night"), https("/civic-tech/spring-hack-night/feedback", "t=<script>alert(1)</script>"))
        // The token never appears in logs.
        assertEquals(false, DeepLink.Feedback("o", "e", "tkPERSONALfeedback_01").toString().contains("tkPERSONAL"))
    }

    @Test
    fun feedbackAndStationLinksOpenWithoutAnAccount() {
        val personal = https("/civic-tech/spring-hack-night/feedback", "t=tkPERSONALfeedback_01")
        assertEquals(true, SignedOutLinks.opensWithoutAccount(personal))
        assertEquals(true, SignedOutLinks.opensWithoutAccount(https("/civic-tech/spring-hack-night/feedback")))
        assertEquals(true, SignedOutLinks.opensWithoutAccount(https("/civic-tech/spring-hack-night/check-in")))
        // Everything else waits for sign-in.
        listOf("/ticket/tkABCDEFGH123", "/civic-tech/spring-hack-night", "/discover", "/aB3x9Kq", "/dashboard/x").forEach {
            assertEquals(it, false, SignedOutLinks.opensWithoutAccount(https(it)))
        }
        assertEquals(false, SignedOutLinks.opensWithoutAccount(null))
    }

    @Test
    fun eventGroupPagesOpenInTheBrowser() {
        assertEquals(DeepLink.OpenInBrowser("https://yuyu.example/civic-tech/g/open-day"), https("/civic-tech/g/open-day"))
    }

    @Test
    fun websiteOnlyPagesOpenInTheBrowser() {
        listOf(
            "/join/abc123", "/dashboard/civic-tech", "/account", "/privacy", "/civic-tech", "/a/b/c/d",
            "/super-admin", "/super-admin-mfa", "/api/uploads/x", "/login", "/reset-password", "/verify-email", "/embed/x/y",
            "/civic-tech/hack/check-in/extra", "/civic-tech/i/clinstance1", "/civic-tech/hack/schedule",
            "/civic-tech/hack/sessions/s1", "/civic-tech/hack/speakers/ada",
            // 7 characters but no uppercase letter: an organisation page, not a short code.
            "/abcdefg",
        ).forEach { path ->
            assertEquals(path, DeepLink.OpenInBrowser("https://yuyu.example$path"), https(path))
        }
    }

    @Test
    fun customSchemeTreatsHostAsFirstSegment() {
        assertEquals(DeepLink.Ticket("tkABCDEFGH123"), DeepLinkParser.parse("yuyu", "ticket", listOf("tkABCDEFGH123"), webUrl = null))
        assertEquals(DeepLink.Event("org", "event"), DeepLinkParser.parse("yuyu", "org", listOf("event"), webUrl = null))
        assertEquals(DeepLink.Station("org", "event"), DeepLinkParser.parse("yuyu", "org", listOf("event", "check-in"), webUrl = null))
        assertEquals(null, DeepLinkParser.parse("yuyu", "join", listOf("x"), webUrl = null))
        assertEquals(null, DeepLinkParser.parse("ftp", "x", emptyList(), webUrl = null))
    }

    @Test
    fun ticketTokensAreNotPrinted() {
        assertEquals("Ticket(██)", DeepLink.Ticket("tkSECRET").toString())
    }
}
