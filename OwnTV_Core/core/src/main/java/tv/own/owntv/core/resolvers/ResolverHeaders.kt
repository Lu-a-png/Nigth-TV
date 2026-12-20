package tv.own.owntv.core.resolvers

import java.util.concurrent.ConcurrentHashMap

/** Headers a scheme resolver minted alongside its URL (proxyHeaders), keyed by stored scheme URL. */
object ResolverHeaders {
    private val bySchemeUrl = ConcurrentHashMap<String, String>()
    fun put(schemeUrl: String, headers: String) { bySchemeUrl[schemeUrl.lowercase()] = headers }
    fun get(schemeUrl: String): String? = bySchemeUrl[schemeUrl.lowercase()]
}
