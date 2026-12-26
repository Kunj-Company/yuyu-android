package com.twilighty.yuyu.navigation

/** Where an incoming link should take the person. */
sealed interface DeepLink {
    data class Ticket(val token: String) : DeepLink {
        override fun toString() = "Ticket(██)"
    }
    data class Event(val orgSlug: String, val eventSlug: String) : DeepLink
    /**
     * [ticketToken] comes from a personal feedback link (`?t=`): it opens an
     * invite-only event's form and issues the guest's certificate. Secret.
     */
    data class Feedback(val orgSlug: String, val eventSlug: String, val ticketToken: String? = null) : DeepLink {
        override fun toString() = "Feedback(orgSlug=$orgSlug, eventSlug=$eventSlug, ticket=${if (ticketToken != null) "██" else "none"})"
    }

    /** `/{org}/{event}/check-in`: the PIN-protected door station (no account needed). */
    data class Station(val orgSlug: String, val eventSlug: String) : DeepLink
    data class ShortCode(val code: String) : DeepLink
    data class Discover(val query: String?) : DeepLink

    /** `/account/registrations` (where "you're in" notifications point): the Tickets tab. */
    data object MyTickets : DeepLink

    /** `/account/notifications`: Account → Notifications. */
    data object Notifications : DeepLink

    /** Website-only pages (e.g. `/join/…`, dashboard): hand over to the browser. */
    data class OpenInBrowser(val url: String) : DeepLink
}

/**
 * Maps `https://{host}/…` App Links and `yuyu://…` links to app destinations:
 * `/ticket/{token}`, `/{org}/{event}`, `/{org}/{event}/feedback[?t=ticket]`,
 * `/{org}/{event}/check-in` (door station), short codes
 * (7 characters with an uppercase letter; resolved via `GET /public/short/:code`,
 * arriving through `yuyu://` or shared links — they are not App Link claimed)
 * `/discover`, and the account pages the app has (`/account/registrations`,
 * `/account/notifications`). Website-only pages go back to the browser. Pure function so
 * it is unit-tested.
 */
object DeepLinkParser {
    private val SHORT_CODE = Regex("^(?=.*[A-Z])[A-Za-z0-9]{7}$")
    private val SLUG = Regex("^[A-Za-z0-9][A-Za-z0-9_-]*$")

    /** A ticket token as `POST /api/feedback` accepts it. */
    private val FEEDBACK_TICKET = Regex("^[A-Za-z0-9_-]{8,128}$")

    /** First path segments that are Yuyu website sections, never organisation slugs. */
    private val RESERVED = setOf(
        "about", "account", "actions", "api", "dashboard", "discover", "embed", "features", "join",
        "login", "privacy", "reset-password", "search", "terms", "ticket", "verify-email", "_next",
    )

    /** Event sub-pages the app doesn't have: `/{org}/{event}/<x>[/…]`. */
    private val WEB_ONLY_EVENT_SUBPAGES = setOf("schedule", "sessions", "speakers")

    /**
     * @param scheme `https` or `yuyu`
     * @param host the link host (for `yuyu://ticket/x` the host is the first segment)
     * @param pathSegments decoded path segments
     * @param webUrl the https URL to fall back to in the browser (null for custom-scheme links)
     */
    fun parse(scheme: String?, host: String?, pathSegments: List<String>, query: String? = null, webUrl: String?): DeepLink? {
        val segments = when (scheme?.lowercase()) {
            "yuyu" -> listOfNotNull(host?.takeIf { it.isNotBlank() }) + pathSegments
            "https", "http" -> pathSegments
            else -> return null
        }.filter { it.isNotEmpty() }

        val fallback = webUrl?.let { DeepLink.OpenInBrowser(it) }
        if (segments.isEmpty()) return fallback
        val first = segments[0]
        val firstLower = first.lowercase()
        return when {
            firstLower == "ticket" && segments.size == 2 && segments[1].length >= 8 -> DeepLink.Ticket(segments[1])
            firstLower == "discover" && segments.size == 1 -> DeepLink.Discover(query?.let { parseQuery(it)["q"] })
            firstLower == "account" && segments.size == 2 && segments[1] == "registrations" -> DeepLink.MyTickets
            firstLower == "account" && segments.size == 2 && segments[1] == "notifications" -> DeepLink.Notifications
            firstLower in RESERVED || firstLower.startsWith("super-admin") -> fallback
            segments.size == 1 && SHORT_CODE.matches(first) -> DeepLink.ShortCode(first)
            segments.size == 3 && segments[2] == "check-in" && SLUG.matches(first) && SLUG.matches(segments[1]) ->
                DeepLink.Station(first, segments[1])
            segments.size >= 2 && (segments[1] == "i" || segments.getOrNull(2) == "check-in" || segments.getOrNull(2) in WEB_ONLY_EVENT_SUBPAGES) -> fallback
            segments.size == 2 && SLUG.matches(first) && SLUG.matches(segments[1]) -> DeepLink.Event(first, segments[1])
            segments.size == 3 && segments[2] == "feedback" && SLUG.matches(first) && SLUG.matches(segments[1]) ->
                DeepLink.Feedback(first, segments[1], query?.let { parseQuery(it)["t"] }?.takeIf { FEEDBACK_TICKET.matches(it) })
            else -> fallback
        }
    }

    private fun parseQuery(query: String): Map<String, String> = query.split('&').mapNotNull { part ->
        val idx = part.indexOf('=')
        if (idx <= 0) {
            null
        } else {
            // A malformed escape must never crash link handling.
            runCatching { part.substring(0, idx) to java.net.URLDecoder.decode(part.substring(idx + 1), "UTF-8") }.getOrNull()
        }
    }.toMap()
}

/**
 * Links that work without an account, so they are opened before the sign-in
 * screen: door stations (PIN-protected) and feedback forms (a personal link's
 * ticket token identifies the guest; public events' forms need nothing). Every
 * other link waits until the person signs in.
 */
object SignedOutLinks {
    fun opensWithoutAccount(link: DeepLink?): Boolean = link is DeepLink.Station || link is DeepLink.Feedback
}
