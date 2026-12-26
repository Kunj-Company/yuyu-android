package com.twilighty.yuyu.push

import android.content.Intent
import com.twilighty.yuyu.navigation.DeepLink
import com.twilighty.yuyu.navigation.DeepLinkParser
import okhttp3.HttpUrl

/**
 * A tapped push notification: [path] is the payload's `data.url`, a path on
 * the Yuyu server. [origin] is the server the notification arrived for, when
 * the app showed it itself; null when Android showed it while the app was
 * closed (FCM then starts the app with the payload's data as extras).
 */
data class PushTap(val path: String, val origin: String?)

/**
 * Where a tapped notification goes. The payload's `url` is only ever taken as
 * a path on the signed-in server: anything else (another host, a scheme,
 * `//host`, a backslash) is ignored. The path then goes through the same
 * [DeepLinkParser] as App Links: tickets, event pages and feedback forms open
 * in the app, other pages of the site in the browser.
 */
object PushLinks {
    /** The action of the content intent of notifications the app shows itself. */
    const val ACTION_OPEN = "com.twilighty.yuyu.action.OPEN_NOTIFICATION"
    const val EXTRA_URL = "url"
    const val EXTRA_KIND = "kind"
    const val EXTRA_ORIGIN = "com.twilighty.yuyu.extra.PUSH_ORIGIN"

    private const val MAX_PATH = 2048

    fun tapFrom(intent: Intent?): PushTap? {
        if (intent == null) return null
        return tapFrom(
            action = intent.action,
            url = intent.getStringExtra(EXTRA_URL),
            kind = intent.getStringExtra(EXTRA_KIND),
            origin = intent.getStringExtra(EXTRA_ORIGIN),
        )
    }

    /**
     * Our own notifications use [ACTION_OPEN]; the ones Android showed itself
     * open the launcher activity with `url` and `kind` among the extras.
     * View intents are links, never notifications.
     */
    fun tapFrom(action: String?, url: String?, kind: String?, origin: String?): PushTap? {
        if (url == null) return null
        return when (action) {
            ACTION_OPEN -> PushTap(url, origin)
            Intent.ACTION_VIEW -> null
            else -> if (kind != null) PushTap(url, null) else null
        }
    }

    /** `scheme://host:port`, to tell whether a notification belongs to the current server. */
    fun origin(server: HttpUrl): String = "${server.scheme}://${server.host}:${server.port}"

    /**
     * The absolute URL of [path] on [server], or null when [path] is not a
     * plain path or [expectedOrigin] (when given) is another server's.
     */
    fun resolve(path: String, server: HttpUrl, expectedOrigin: String? = null): HttpUrl? {
        if (expectedOrigin != null && expectedOrigin != origin(server)) return null
        if (path.isEmpty() || path.length > MAX_PATH) return null
        if (!path.startsWith("/") || path.startsWith("//")) return null
        if (path.any { it == '\\' || it <= ' ' || it == '\u007f' }) return null
        val fragmentAt = path.indexOf('#')
        val beforeFragment = if (fragmentAt >= 0) path.substring(0, fragmentAt) else path
        val queryAt = beforeFragment.indexOf('?')
        val pathPart = if (queryAt >= 0) beforeFragment.substring(0, queryAt) else beforeFragment
        val query = if (queryAt >= 0) beforeFragment.substring(queryAt + 1) else null
        val url = runCatching {
            server.newBuilder()
                .encodedPath(server.encodedPath.trimEnd('/') + pathPart)
                .encodedQuery(query)
                .encodedFragment(null)
                .build()
        }.getOrNull() ?: return null
        val sameOrigin = url.scheme == server.scheme && url.host == server.host && url.port == server.port
        return url.takeIf { sameOrigin }
    }

    /** The in-app destination (or browser hand-off) for [tap] on the signed-in [server]. */
    fun toDeepLink(tap: PushTap, server: HttpUrl): DeepLink? {
        val url = resolve(tap.path, server, tap.origin) ?: return null
        // A server under a sub-path (https://host/yuyu/): its own segments aren't part of the route.
        val base = server.pathSegments.filter { it.isNotEmpty() }
        val segments = url.pathSegments.filter { it.isNotEmpty() }
        val route = if (segments.take(base.size) == base) segments.drop(base.size) else return null
        return DeepLinkParser.parse(url.scheme, url.host, route, url.encodedQuery, url.toString())
    }
}
