package com.twilighty.yuyu.core.network.interceptor

import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.auth.ServerUrlProvider
import javax.inject.Inject
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Network interceptor: the device token header goes only to the chosen Yuyu
 * server's origin (scheme, host and port). OkHttp removes `Authorization` when a
 * redirect leaves the host, but not custom headers, so this runs on every hop.
 */
class DeviceTokenOriginInterceptor @Inject constructor(
    private val serverUrlProvider: ServerUrlProvider,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header(YuyuMobileApi.DEVICE_TOKEN_HEADER) == null) return chain.proceed(request)
        val server = serverUrlProvider.currentServer()
        val url = request.url
        val sameOrigin = server != null && url.scheme == server.scheme && url.host == server.host && url.port == server.port
        return chain.proceed(if (sameOrigin) request else request.newBuilder().removeHeader(YuyuMobileApi.DEVICE_TOKEN_HEADER).build())
    }
}
