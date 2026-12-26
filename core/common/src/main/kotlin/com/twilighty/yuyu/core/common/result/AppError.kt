package com.twilighty.yuyu.core.common.result

/**
 * Typed failures, mirroring the mobile API error codes (docs/MOBILE_API.md
 * "Conventions") plus client-side transport failures. [message] is always
 * UI-safe: either the server's message or a plain-language default.
 */
sealed interface AppError {
    val message: String

    /** 400 INVALID_REQUEST. [fieldErrors] maps request field names to messages. */
    data class InvalidRequest(
        override val message: String,
        val fieldErrors: Map<String, List<String>> = emptyMap(),
    ) : AppError

    /** 401 UNAUTHENTICATED: the session is gone (after one refresh attempt). */
    data class Unauthenticated(override val message: String = "Please sign in again.") : AppError

    /** 401 MFA_REQUIRED (sign-in only): ask for an authenticator or recovery code. */
    data class MfaRequired(override val message: String = "Enter the code from your authenticator app.") : AppError

    /** 403 EMAIL_VERIFICATION_REQUIRED (sign-in only). */
    data class EmailVerificationRequired(override val message: String = "Verify your email address, then sign in.") : AppError

    /** 403 FORBIDDEN. */
    data class Forbidden(override val message: String = "You don't have permission to do that.") : AppError

    /**
     * 404 NOT_FOUND (also cross-organisation ids). [code] names a more specific
     * refusal the server sent (NOT_VISIBLE: a project this judge may not score);
     * null for a plain NOT_FOUND. A route the server doesn't have yet also
     * answers a plain NOT_FOUND: check the feature with the network layer's
     * `ServerCapabilities` instead of reading this.
     */
    data class NotFound(
        override val message: String = "We couldn't find that.",
        val code: String? = null,
    ) : AppError

    /**
     * 409 CONFLICT. [code] names a more specific refusal the server sent, for
     * screens that react to it (the network layer's `ApiErrorCode`:
     * CAPACITY_FULL, NO_SESSION, TEAM_MEMBER, TEAM_INCOMPLETE, JUDGING_CLOSED,
     * INCOMPLETE_SCORES, NOT_REGISTERED); null for a plain CONFLICT or a code
     * this app doesn't know. [message] is always the server's text when it sent one.
     */
    data class Conflict(
        override val message: String,
        val code: String? = null,
    ) : AppError

    /** 409 NEEDS_FORCE: a check-in status override is available. */
    data class NeedsForce(override val message: String) : AppError

    /** 409 TEAM_REQUIRED: the event registers teams only, which the app can't do yet. */
    data class TeamRequired(
        override val message: String = "This event registers teams only. Register your team on the event's website.",
    ) : AppError

    /**
     * 409 PASS_REQUIRED (contract 1.3.0): the event is part of an event group and
     * registers only through the group's web page. The server's message ends with
     * the group page's address when the group is published.
     */
    data class PassRequired(
        override val message: String = "Registration for this event is through its event group. Register on the group's page on the website.",
    ) : AppError

    /** 429 RATE_LIMITED. [retryAfterSeconds] comes from the Retry-After header when present. */
    data class RateLimited(
        override val message: String = "Too many attempts. Try again shortly.",
        val retryAfterSeconds: Long? = null,
    ) : AppError {
        /**
         * The server's [message] as is when it already tells people to try again
         * or wait (every current server text does); otherwise [message] plus
         * "Try again in …" from Retry-After.
         */
        val messageWithWait: String
            get() {
                val seconds = retryAfterSeconds?.takeIf { it > 0 } ?: return message
                if (ALREADY_SAYS_WHEN.any { message.contains(it, ignoreCase = true) }) return message
                val wait = when {
                    seconds < 60 -> "a few seconds".takeIf { seconds < 15 } ?: "under a minute"
                    seconds < 3600 -> ((seconds + 59) / 60).let { if (it == 1L) "1 minute" else "$it minutes" }
                    else -> ((seconds + 3599) / 3600).let { if (it == 1L) "1 hour" else "$it hours" }
                }
                return "${message.trimEnd()} Try again in $wait."
            }

        private companion object {
            val ALREADY_SAYS_WHEN = listOf("try again", "wait")
        }
    }

    /** 5xx / INTERNAL_ERROR. */
    data class Server(override val message: String = "Something went wrong on the server. Try again.") : AppError

    /** No connection, DNS, TLS or timeout. */
    data class Network(override val message: String = "You're offline or the server can't be reached.") : AppError

    /** No server has been chosen yet. */
    data class NoServer(override val message: String = "Choose a Yuyu server first.") : AppError

    /** Anything unexpected (malformed response, unknown code). */
    data class Unknown(override val message: String = "Something went wrong. Try again.") : AppError
}

/** [AppError.message] for display; a rate limit says how long to wait when the server's text doesn't. */
val AppError.displayMessage: String
    get() = (this as? AppError.RateLimited)?.messageWithWait ?: message
