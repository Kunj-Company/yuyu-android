package com.twilighty.yuyu.core.network.error

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.network.NetworkJson
import com.twilighty.yuyu.core.network.interceptor.RetryAfter
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.ApiErrorBody
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * Turns the error envelope into a typed [AppError]. Understands both the mobile
 * shape (`error: { code, message, fieldErrors }`) and the reused web endpoints'
 * shape (`error: "text"`, optional `needsForce`), falling back to the HTTP status.
 * A code this app doesn't know is treated like a missing code (mapped from the
 * HTTP status, keeping the server's message), so new server codes never crash
 * or silently change meaning.
 */
object ApiErrorParser {

    fun parse(httpStatus: Int, body: String?, retryAfter: String? = null): AppError {
        val root: JsonObject? = body?.takeIf { it.isNotBlank() }?.let {
            runCatching { NetworkJson.parseToJsonElement(it).jsonObject }.getOrNull()
        }
        val needsForce = (root?.get("needsForce") as? JsonPrimitive)?.booleanOrNull
        return fromError(root?.get("error"), httpStatus, retryAfter, needsForce)
    }

    /** For `ok:false` envelopes that arrive with a 2xx status (station gate failures). */
    fun fromEnvelope(envelope: ApiEnvelope<*>, httpStatus: Int = 200): AppError =
        fromError(envelope.error, httpStatus, null, envelope.needsForce)

    fun fromError(error: JsonElement?, httpStatus: Int, retryAfter: String?, needsForce: Boolean?): AppError {
        val parsed: ApiErrorBody = when (error) {
            is JsonObject -> runCatching { NetworkJson.decodeFromJsonElement<ApiErrorBody>(error) }.getOrDefault(ApiErrorBody())
            is JsonPrimitive -> ApiErrorBody(message = error.content.takeIf { error.isString })
            else -> ApiErrorBody()
        }
        val message = parsed.message?.takeIf { it.isNotBlank() }
        val retrySeconds = RetryAfter.parseSeconds(retryAfter)
        val known = parsed.code?.takeIf { it in KNOWN_CODES }
        val code = known ?: when {
            needsForce == true -> ApiErrorCode.NEEDS_FORCE
            // An unknown code on a 401 must not look like a lost session.
            parsed.code != null && httpStatus == 401 -> null
            else -> codeForStatus(httpStatus)
        }
        // Statuses the reused web endpoints answer without a code.
        if (parsed.code == null) {
            when (httpStatus) {
                413 -> return AppError.InvalidRequest(message ?: "That's too much to send at once. Shorten your answers and try again.")
                415 -> return AppError.Unknown(message ?: "The server refused the app's request. Update the app and try again.")
            }
        }
        return when (code) {
            ApiErrorCode.INVALID_REQUEST -> AppError.InvalidRequest(
                message ?: "Check the highlighted fields and try again.",
                parsed.fieldErrors.orEmpty(),
            )
            ApiErrorCode.UNAUTHENTICATED -> message?.let { AppError.Unauthenticated(it) } ?: AppError.Unauthenticated()
            ApiErrorCode.MFA_REQUIRED -> message?.let { AppError.MfaRequired(it) } ?: AppError.MfaRequired()
            ApiErrorCode.EMAIL_VERIFICATION_REQUIRED ->
                message?.let { AppError.EmailVerificationRequired(it) } ?: AppError.EmailVerificationRequired()
            ApiErrorCode.FORBIDDEN -> message?.let { AppError.Forbidden(it) } ?: AppError.Forbidden()
            ApiErrorCode.NOT_FOUND -> message?.let { AppError.NotFound(it) } ?: AppError.NotFound()
            ApiErrorCode.CONFLICT -> AppError.Conflict(message ?: "That changed in the meantime. Refresh and try again.")
            ApiErrorCode.NEEDS_FORCE -> AppError.NeedsForce(message ?: "This guest isn't confirmed. Check them in anyway?")
            ApiErrorCode.RATE_LIMITED -> AppError.RateLimited(message ?: "Too many attempts. Try again shortly.", retrySeconds)
            ApiErrorCode.TEAM_REQUIRED -> message?.let { AppError.TeamRequired(it) } ?: AppError.TeamRequired()
            ApiErrorCode.PASS_REQUIRED -> message?.let { AppError.PassRequired(it) } ?: AppError.PassRequired()
            ApiErrorCode.NOT_REGISTERED -> conflict(code, message, "This pass isn't registered for this event.")
            ApiErrorCode.TEAM_MEMBER -> conflict(code, message, "This registration belongs to a team. Change the whole team instead.")
            ApiErrorCode.TEAM_INCOMPLETE -> conflict(code, message, "This team is below the event's minimum size.")
            ApiErrorCode.CAPACITY_FULL -> conflict(code, message, "There's no free place left.")
            ApiErrorCode.JUDGING_CLOSED -> conflict(code, message, "Judging isn't open.")
            ApiErrorCode.INCOMPLETE_SCORES -> conflict(code, message, "Score every criterion before submitting.")
            ApiErrorCode.NO_SESSION -> conflict(code, message, "Nothing is open for check-in in this room right now.")
            ApiErrorCode.NOT_VISIBLE -> AppError.NotFound(message ?: "This submission isn't available to you.", code)
            ApiErrorCode.INTERNAL_ERROR -> message?.let { AppError.Server(it) } ?: AppError.Server()
            else -> message?.let { AppError.Unknown(it) } ?: AppError.Unknown()
        }
    }

    private fun conflict(code: String?, message: String?, fallback: String) = AppError.Conflict(message ?: fallback, code)

    private val KNOWN_CODES = setOf(
        ApiErrorCode.INVALID_REQUEST, ApiErrorCode.UNAUTHENTICATED, ApiErrorCode.MFA_REQUIRED,
        ApiErrorCode.EMAIL_VERIFICATION_REQUIRED, ApiErrorCode.FORBIDDEN, ApiErrorCode.NOT_FOUND,
        ApiErrorCode.CONFLICT, ApiErrorCode.NEEDS_FORCE, ApiErrorCode.RATE_LIMITED, ApiErrorCode.TEAM_REQUIRED,
        ApiErrorCode.PASS_REQUIRED, ApiErrorCode.NOT_REGISTERED, ApiErrorCode.TEAM_MEMBER, ApiErrorCode.TEAM_INCOMPLETE,
        ApiErrorCode.CAPACITY_FULL, ApiErrorCode.JUDGING_CLOSED, ApiErrorCode.INCOMPLETE_SCORES, ApiErrorCode.NOT_VISIBLE,
        ApiErrorCode.NO_SESSION, ApiErrorCode.INTERNAL_ERROR,
    )

    private fun codeForStatus(status: Int): String? = when (status) {
        400, 413, 422 -> ApiErrorCode.INVALID_REQUEST
        401 -> ApiErrorCode.UNAUTHENTICATED
        403 -> ApiErrorCode.FORBIDDEN
        404 -> ApiErrorCode.NOT_FOUND
        409 -> ApiErrorCode.CONFLICT
        429 -> ApiErrorCode.RATE_LIMITED
        in 500..599 -> ApiErrorCode.INTERNAL_ERROR
        else -> null
    }
}
