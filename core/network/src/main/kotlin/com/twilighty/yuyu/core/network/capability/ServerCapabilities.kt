package com.twilighty.yuyu.core.network.capability

import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.auth.ServerUrlProvider
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/**
 * Mobile API features that a server may not have yet, each with the route that
 * proves it is there. Servers on an older contract (production stays on 1.6.0
 * until the server release deploys) answer 404 for these routes.
 *
 * [probePath] is relative to [YuyuMobileApi.PREFIX]; `_` stands for an id and
 * is never looked up. [method] is the method the feature needs on that route.
 */
enum class MobileFeature(val sinceContract: String, val probePath: String, val method: String) {
    /** Add walk-in: `…/check-in/walk-ins`. */
    WALK_INS("1.7.0", "orgs/_/events/_/check-in/walk-ins", "POST"),

    /** Personal agenda: `me/registrations/:rsvpId/agenda[/:sessionId]`. */
    AGENDA("1.8.0", "me/registrations/_/agenda/_", "PUT"),

    /** Check-in lists: `…/check-in/lists` and the routes under it. */
    CHECK_IN_LISTS("1.9.0", "orgs/_/events/_/check-in/lists/_", "POST"),

    /** Room mode: `…/check-in/rooms/:trackId`. Ships with [CHECK_IN_LISTS]. */
    CHECK_IN_ROOMS("1.9.0", "orgs/_/events/_/check-in/rooms/_", "POST"),

    /**
     * Following organisations: `me/following[/:orgSlug]`. Arrived in the same
     * server release as 1.10.0, though the contract's version notes don't list it.
     */
    FOLLOWING("1.10.0", "me/following/_", "PUT"),

    /** Push devices: `me/push-devices[/:deviceId]`. */
    PUSH_DEVICES("1.10.0", "me/push-devices/_", "PATCH"),

    /**
     * Notifications the app pulls: `me/push-devices/:deviceId/messages[/ack]`
     * (PROVISIONAL 1.11.0). Android phones register without a token and fetch
     * their queued messages; servers without the route can't notify the app.
     */
    PULL_NOTIFICATIONS("1.11.0", "me/push-devices/_/messages", "GET"),
}

/** The answer of [ServerCapabilities.check]. */
enum class FeatureSupport {
    /** The server has the route: show the feature. */
    SUPPORTED,

    /** The server doesn't have it (an older contract): hide the feature. */
    UNSUPPORTED,

    /**
     * Couldn't tell (offline, no server chosen, the server busy or failing).
     * Hide the feature for now and check again next time the screen loads;
     * this answer is never cached.
     */
    UNKNOWN,
}

/**
 * Tells "this server doesn't have the route" apart from a real NOT_FOUND.
 *
 * The body can't: on servers since the catch-all route
 * (`app/api/mobile/v1/[...path]/route.ts`) an unknown path answers exactly
 * the same `404 { ok:false, error:{ code:"NOT_FOUND", message:"Not found." } }`
 * as an id the caller can't see, and older servers send an HTML 404. So this
 * asks the server with `OPTIONS` on the feature's route instead. Next.js answers
 * `OPTIONS` on every route file itself, before any handler, auth or id lookup
 * runs: `204` with an `Allow` header listing the route's methods. A path the
 * server has no route for falls through to the catch-all (or the HTML page)
 * and gets 404. The probe sends no body, changes nothing, needs no ids (`_`
 * placeholders), and works signed in or out.
 *
 * Usage (feature agents, in a repository or view model):
 * ```
 * when (capabilities.check(MobileFeature.CHECK_IN_LISTS)) {
 *     FeatureSupport.SUPPORTED -> showListsEntry()
 *     FeatureSupport.UNSUPPORTED, FeatureSupport.UNKNOWN -> hideListsEntry()
 * }
 * // or simply: if (capabilities.supports(MobileFeature.AGENDA)) …
 * ```
 * Check before showing an entry point, not before every call: answers are
 * cached per server (SUPPORTED until the process ends, UNSUPPORTED for
 * [unsupportedTtlMillis], so a server upgraded while the app runs is noticed).
 * Once a feature is shown, treat a NOT_FOUND from its calls as a real
 * NOT_FOUND (an id that is gone or not yours) and show its message.
 *
 * Don't use it for routes every supported server has (teams, judging,
 * reaccept, `me/registrations/:rsvpId/team`: all before 1.6.0); gate those on
 * `myPermissions` and the event's `registrationMode` as usual.
 */
@Singleton
class ServerCapabilities internal constructor(
    private val api: YuyuMobileApi,
    private val serverUrlProvider: ServerUrlProvider,
    private val clock: () -> Long,
    private val unsupportedTtlMillis: Long,
) {
    @Inject
    constructor(api: YuyuMobileApi, serverUrlProvider: ServerUrlProvider) :
        this(api, serverUrlProvider, System::currentTimeMillis, DEFAULT_UNSUPPORTED_TTL_MILLIS)

    private class Answer(val supported: Boolean, val at: Long)

    private val answers = ConcurrentHashMap<String, Answer>()

    /** Whether the current server has [feature]; see [FeatureSupport]. Never throws (except cancellation). */
    suspend fun check(feature: MobileFeature): FeatureSupport {
        val server = serverUrlProvider.currentServer() ?: return FeatureSupport.UNKNOWN
        val key = "$server ${feature.name}"
        answers[key]?.let { cached ->
            if (cached.supported) return FeatureSupport.SUPPORTED
            if (clock() - cached.at < unsupportedTtlMillis) return FeatureSupport.UNSUPPORTED
        }
        val answer = probe(feature)
        when (answer) {
            FeatureSupport.SUPPORTED -> answers[key] = Answer(true, clock())
            FeatureSupport.UNSUPPORTED -> answers[key] = Answer(false, clock())
            FeatureSupport.UNKNOWN -> Unit
        }
        return answer
    }

    /** True only when the server is known to have [feature]; [FeatureSupport.UNKNOWN] counts as false. */
    suspend fun supports(feature: MobileFeature): Boolean = check(feature) == FeatureSupport.SUPPORTED

    /** Forget every cached answer (for example after the user picks another server; answers are per server anyway). */
    fun clear() = answers.clear()

    private suspend fun probe(feature: MobileFeature): FeatureSupport {
        val response = try {
            api.routeOptions(feature.probePath)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return FeatureSupport.UNKNOWN
        } catch (e: RuntimeException) {
            return FeatureSupport.UNKNOWN
        }
        return classify(response.code(), response.headers()["Allow"], feature.method)
    }

    internal companion object {
        const val DEFAULT_UNSUPPORTED_TTL_MILLIS: Long = 15 * 60 * 1000L

        /**
         * 2xx: the route exists; with an `Allow` header it must list [method]
         * (a proxy that answers OPTIONS itself without one is taken at its word).
         * 404 / 405 / 501: no such route. Anything else (401, 429, 5xx…): unknown.
         */
        fun classify(status: Int, allow: String?, method: String): FeatureSupport = when (status) {
            in 200..299 -> when {
                allow.isNullOrBlank() -> FeatureSupport.SUPPORTED
                allow.split(',').any { it.trim().equals(method, ignoreCase = true) } -> FeatureSupport.SUPPORTED
                else -> FeatureSupport.UNSUPPORTED
            }
            404, 405, 501 -> FeatureSupport.UNSUPPORTED
            else -> FeatureSupport.UNKNOWN
        }
    }
}
