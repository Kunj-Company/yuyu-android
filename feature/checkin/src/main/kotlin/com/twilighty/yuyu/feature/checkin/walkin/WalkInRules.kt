package com.twilighty.yuyu.feature.checkin.walkin

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.forms.FormLogic
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.RegistrationFieldDto

/**
 * Add walk-in rules and wording, mirroring the web desk
 * (`components/door/WalkInPersonFields.tsx`, `lib/walkInRules.ts`). The server
 * validates everything again under the event lock.
 */
internal object WalkInRules {
    const val NAME_MAX = 200
    const val EMAIL_MAX = 254
    private val EMAIL = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

    const val NEEDS_CONNECTION = "Walk-ins need a connection. Connect to the internet and try again."
    const val CONNECTION_DROPPED =
        "Couldn't reach the server, so we can't tell whether they were added. " +
            "If they aren't under Recent check-ins on the desk, try again."
    const val ASK_A_MANAGER = "Ask someone who manages registrations to add them over capacity."

    fun nameError(name: String): String? = when {
        name.isBlank() -> "Enter a name."
        name.trim().length > NAME_MAX -> "Keep the name to $NAME_MAX characters."
        else -> null
    }

    /** The email is optional; when typed it must look like one. */
    fun emailError(email: String): String? {
        val typed = email.trim()
        return when {
            typed.isEmpty() -> null
            typed.length > EMAIL_MAX || !EMAIL.matches(typed) -> "Enter a valid email, or leave it empty."
            else -> null
        }
    }

    /** "18 of 20 places taken", or "18 in" when the event has no capacity. */
    fun placesLabel(taken: Int, capacity: Int?): String =
        if (capacity == null) "$taken in" else "$taken of $capacity places taken"

    fun isFull(taken: Int, capacity: Int?): Boolean = capacity != null && taken >= capacity

    /** The server's walk-in refusal for an email that already holds a registration (no code of its own). */
    fun isAlreadyRegistered(error: AppError): Boolean =
        error is AppError.Conflict && error.code == null && error.message.contains("already registered", ignoreCase = true)
}

/** Where a failed Add walk-in lands on the form. */
internal data class WalkInProblem(
    val nameError: String? = null,
    val emailError: String? = null,
    val fieldErrors: Map<String, String> = emptyMap(),
    val formError: String? = null,
    /** CAPACITY_FULL: nobody was added. */
    val full: Boolean = false,
    /** The email already holds a registration here: look the guest up instead. */
    val alreadyRegistered: Boolean = false,
)

/**
 * Maps the server's answer onto the form: field errors by name (`name`,
 * `email`, `answers.<key>`), answer messages by question label ("T-shirt size
 * is required."), and the walk-in refusals as a message for the whole form.
 * Server messages are UI-safe and shown as they are.
 */
internal fun walkInProblem(error: AppError, questions: List<RegistrationFieldDto>): WalkInProblem = when {
    error is AppError.Conflict && error.code == ApiErrorCode.CAPACITY_FULL -> WalkInProblem(formError = error.message, full = true)
    WalkInRules.isAlreadyRegistered(error) -> WalkInProblem(formError = error.message, alreadyRegistered = true)
    error is AppError.Network -> WalkInProblem(formError = WalkInRules.CONNECTION_DROPPED)
    error is AppError.InvalidRequest -> invalidRequestProblem(error, questions)
    else -> WalkInProblem(formError = error.displayMessage)
}

private fun invalidRequestProblem(error: AppError.InvalidRequest, questions: List<RegistrationFieldDto>): WalkInProblem {
    val keys = questions.map { it.key }.toSet()
    var nameError: String? = null
    var emailError: String? = null
    val fieldErrors = LinkedHashMap<String, String>()
    var unmatched = false
    error.fieldErrors.forEach { (rawKey, messages) ->
        val message = messages.firstOrNull() ?: return@forEach
        val key = rawKey.removePrefix("answers.")
        when {
            rawKey == "name" -> nameError = message
            rawKey == "email" -> emailError = message
            key in keys -> fieldErrors[key] = message
            else -> unmatched = true
        }
    }
    if (error.fieldErrors.isNotEmpty() && !unmatched) {
        return WalkInProblem(nameError = nameError, emailError = emailError, fieldErrors = fieldErrors)
    }
    // A single message: the person's name or email, or the question it names.
    val message = error.message
    if (error.fieldErrors.isEmpty()) {
        when {
            message.startsWith("Enter a name") || message.startsWith("Keep the name") -> return WalkInProblem(nameError = message)
            message.startsWith("Enter a valid email") -> return WalkInProblem(emailError = message)
        }
        FormLogic.fieldForServerMessage(questions, message)?.let { key ->
            return WalkInProblem(fieldErrors = mapOf(key to message))
        }
    }
    return WalkInProblem(nameError = nameError, emailError = emailError, fieldErrors = fieldErrors, formError = message)
}

/** Saved-state key: an rsvp id the desk below should open when Add walk-in returns to it. */
internal const val OPEN_GUEST_KEY = "walkIn.openGuest"
