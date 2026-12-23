package com.twilighty.yuyu.core.network.auth

import com.twilighty.yuyu.core.network.NetworkJson
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.di.BareClient
import com.twilighty.yuyu.core.network.interceptor.BaseUrlInterceptor
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.RefreshRequest
import com.twilighty.yuyu.core.network.model.SessionDto
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.serialization.SerializationException
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Calls `POST /auth/refresh` on a client without the authenticator (so a
 * failing refresh can never recurse). Blocking: only called from OkHttp's
 * authenticator thread.
 */
class TokenRefresher @Inject constructor(
    @param:BareClient private val client: OkHttpClient,
) {
    sealed interface Outcome {
        data class Success(val session: SessionDto) : Outcome

        /** 4xx: the refresh token is unknown, expired, revoked, reused or stale. Sign out. */
        data object Rejected : Outcome

        /**
         * The request reached the server but no usable answer came back (an unreadable 2xx,
         * or the connection failed after the request was sent). The token may already be
         * exchanged: treat it as spent.
         */
        data object Lost : Outcome

        /** Not sent (offline, DNS, connect failure), 5xx or 429: keep the session and let the caller fail softly. */
        data object Unavailable : Outcome
    }

    fun refresh(refreshToken: String): Outcome {
        val body = NetworkJson.encodeToString(RefreshRequest.serializer(), RefreshRequest(refreshToken))
            .toRequestBody(JSON)
        val request = Request.Builder()
            .url(BaseUrlInterceptor.PLACEHOLDER_BASE_URL + YuyuMobileApi.PREFIX + "/auth/refresh")
            .post(body)
            .build()
        val sent = AtomicBoolean(false)
        // No automatic retry (a retried refresh reuses the token), and note whether the
        // request left the device, so a failure afterwards counts as a lost answer.
        val call = client.newBuilder()
            .retryOnConnectionFailure(false)
            .eventListener(
                object : EventListener() {
                    // The whole request was written: the server may have exchanged the token.
                    override fun requestBodyEnd(call: Call, byteCount: Long) = sent.set(true)
                },
            )
            .build()
            .newCall(request)
        return try {
            call.execute().use { response ->
                when {
                    response.isSuccessful -> {
                        val envelope = try {
                            NetworkJson.decodeFromString(ApiEnvelope.serializer(SessionDto.serializer()), response.body.string())
                        } catch (e: SerializationException) {
                            return Outcome.Lost
                        } catch (e: IllegalArgumentException) {
                            return Outcome.Lost
                        }
                        envelope.data?.takeIf { envelope.ok }?.let { Outcome.Success(it) } ?: Outcome.Rejected
                    }
                    response.code in 400..499 && response.code != 429 && response.code != 408 -> Outcome.Rejected
                    else -> Outcome.Unavailable
                }
            }
        } catch (e: IOException) {
            if (sent.get()) Outcome.Lost else Outcome.Unavailable
        }
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
