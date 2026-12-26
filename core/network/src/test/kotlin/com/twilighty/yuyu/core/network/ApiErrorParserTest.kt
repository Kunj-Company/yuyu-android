package com.twilighty.yuyu.core.network

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.network.error.ApiErrorParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiErrorParserTest {
    private fun envelope(code: String, message: String = "msg") =
        """{"ok":false,"error":{"code":"$code","message":"$message"}}"""

    @Test
    fun mapsEveryContractCode() {
        assertTrue(ApiErrorParser.parse(401, envelope("UNAUTHENTICATED")) is AppError.Unauthenticated)
        assertTrue(ApiErrorParser.parse(401, envelope("MFA_REQUIRED")) is AppError.MfaRequired)
        assertTrue(ApiErrorParser.parse(403, envelope("EMAIL_VERIFICATION_REQUIRED")) is AppError.EmailVerificationRequired)
        assertTrue(ApiErrorParser.parse(403, envelope("FORBIDDEN")) is AppError.Forbidden)
        assertTrue(ApiErrorParser.parse(404, envelope("NOT_FOUND")) is AppError.NotFound)
        assertTrue(ApiErrorParser.parse(409, envelope("CONFLICT")) is AppError.Conflict)
        assertTrue(ApiErrorParser.parse(409, envelope("NEEDS_FORCE")) is AppError.NeedsForce)
        assertTrue(ApiErrorParser.parse(409, envelope("TEAM_REQUIRED")) is AppError.TeamRequired)
        assertTrue(ApiErrorParser.parse(500, envelope("INTERNAL_ERROR")) is AppError.Server)
        assertTrue(ApiErrorParser.parse(400, envelope("INVALID_REQUEST")) is AppError.InvalidRequest)
    }

    @Test
    fun keepsServerMessageAndRetryAfter() {
        val error = ApiErrorParser.parse(429, envelope("RATE_LIMITED", "Slow down."), retryAfter = "60")
        assertEquals(AppError.RateLimited("Slow down.", 60), error)
    }

    @Test
    fun understandsWebStringErrorsAndNeedsForce() {
        val error = ApiErrorParser.parse(200, """{"ok":false,"error":"Guest is on the waitlist.","needsForce":true}""")
        assertEquals(AppError.NeedsForce("Guest is on the waitlist."), error)
        val station = ApiErrorParser.parse(401, """{"ok":false,"error":"Station access has expired."}""")
        assertEquals(AppError.Unauthenticated("Station access has expired."), station)
    }

    @Test
    fun mapsRefusalCodesWithTheirCode() {
        val pass = ApiErrorParser.parse(409, envelope("PASS_REQUIRED", "Register on the group page: https://yuyu.example/o/g/x"))
        assertEquals(AppError.PassRequired("Register on the group page: https://yuyu.example/o/g/x"), pass)
        assertEquals(
            AppError.Conflict("Not registered.", "NOT_REGISTERED"),
            ApiErrorParser.parse(409, envelope("NOT_REGISTERED", "Not registered.")),
        )
        listOf("TEAM_MEMBER", "TEAM_INCOMPLETE", "CAPACITY_FULL", "JUDGING_CLOSED", "INCOMPLETE_SCORES", "NO_SESSION").forEach {
            assertEquals(it, AppError.Conflict("m", it), ApiErrorParser.parse(409, envelope(it, "m")))
        }
        assertEquals(AppError.NotFound("m", "NOT_VISIBLE"), ApiErrorParser.parse(404, envelope("NOT_VISIBLE", "m")))
        // A plain CONFLICT or NOT_FOUND carries no code.
        assertEquals(AppError.Conflict("m"), ApiErrorParser.parse(409, envelope("CONFLICT", "m")))
        assertEquals(AppError.NotFound("m"), ApiErrorParser.parse(404, envelope("NOT_FOUND", "m")))
        // Without a message every code still has a UI-safe default.
        listOf("NOT_REGISTERED", "TEAM_MEMBER", "TEAM_INCOMPLETE", "CAPACITY_FULL", "JUDGING_CLOSED", "INCOMPLETE_SCORES", "NO_SESSION", "NOT_VISIBLE").forEach {
            assertTrue(it, ApiErrorParser.parse(409, """{"ok":false,"error":{"code":"$it"}}""").message.isNotBlank())
        }
    }

    @Test
    fun unknownCodesFallBackToTheStatusAndKeepTheMessage() {
        assertEquals(AppError.Conflict("Something new."), ApiErrorParser.parse(409, envelope("SOMETHING_NEW", "Something new.")))
        assertEquals(AppError.InvalidRequest("Bad.", emptyMap()), ApiErrorParser.parse(400, envelope("BRAND_NEW", "Bad.")))
        assertEquals(AppError.RateLimited("Later.", 30), ApiErrorParser.parse(429, envelope("NEW_LIMIT", "Later."), retryAfter = "30"))
        // An unknown code on a 401 is not a lost session.
        assertEquals(AppError.Unknown("Hmm."), ApiErrorParser.parse(401, envelope("NEW_AUTH_THING", "Hmm.")))
        // Unknown statuses and shapes never throw.
        assertTrue(ApiErrorParser.parse(409, """{"ok":false,"error":{"code":42,"message":["x"]}}""") is AppError.Conflict)
        assertTrue(ApiErrorParser.parse(400, """{"ok":false,"error":{"code":"INVALID_REQUEST","fieldErrors":{"a":"not a list"}}}""") is AppError.InvalidRequest)
    }

    @Test
    fun webEndpointBodyLimitsAndMediaType() {
        assertEquals(AppError.InvalidRequest("Feedback request is too large."), ApiErrorParser.parse(413, """{"ok":false,"error":"Feedback request is too large."}"""))
        assertTrue(ApiErrorParser.parse(413, "").message.contains("too much"))
        assertTrue(ApiErrorParser.parse(415, """{"ok":false,"error":"Unsupported content type."}""") is AppError.Unknown)
        assertEquals(AppError.Forbidden("Cross-site request refused."), ApiErrorParser.parse(403, """{"ok":false,"error":"Cross-site request refused."}"""))
    }

    @Test
    fun rateLimitWaitIsAddedOnlyWhenTheMessageDoesNotSayWhen() {
        // The server's own texts (lib/rateLimit.ts, lib/mfaLockout.ts, lib/mobile/http.ts) are shown as they are.
        listOf(
            "Too many registration attempts. Please try again shortly." to 60L,
            "Too many registrations from this network today. Please try again later, or ask the organiser to add you." to 32_400L,
            "Too many incorrect codes. Try again in 4 minutes." to 240L,
            "Too many sign-in attempts. Try again shortly." to 60L,
            "Too many requests. Try again shortly." to 60L,
            "Too many attempts. Try again shortly." to 60L,
        ).forEach { (text, seconds) ->
            assertEquals(text, AppError.RateLimited(text, seconds).messageWithWait)
            assertEquals(text, (ApiErrorParser.parse(429, envelope("RATE_LIMITED", text), retryAfter = seconds.toString()) as AppError.RateLimited).messageWithWait)
        }
        // A text that doesn't say when gets the Retry-After wait.
        assertEquals("Slow down. Try again in 2 minutes.", AppError.RateLimited("Slow down.", 90).messageWithWait)
        assertEquals("Slow down. Try again in 1 hour.", AppError.RateLimited("Slow down.", 3600).messageWithWait)
        assertEquals("Slow down.", AppError.RateLimited("Slow down.", null).messageWithWait)
        assertEquals(AppError.RateLimited("Slow down.", null), ApiErrorParser.parse(429, envelope("RATE_LIMITED", "Slow down."), retryAfter = "Wed, 21 Oct 2026 07:28:00 GMT"))
    }

    @Test
    fun fallsBackToStatusForEmptyOrHtmlBodies() {
        assertTrue(ApiErrorParser.parse(404, null) is AppError.NotFound)
        assertTrue(ApiErrorParser.parse(502, "<html>Bad gateway</html>") is AppError.Server)
        assertTrue(ApiErrorParser.parse(418, "") is AppError.Unknown)
    }
}
