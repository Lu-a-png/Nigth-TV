package tv.own.owntv.core.resolvers

import java.io.File
import java.io.IOException

/**
 * Shared pieces for the Night1 scheme resolvers (filmeflix://, megafilmeshd1://,
 * pobreflix://, seriesflix://), following the MegaResolver pattern: the list stores a
 * stable scheme URL, resolution happens on the device at play time (tokens are short
 * and possibly bound to the resolving IP/network), and a resolved URL is only ever
 * cached in memory until shortly before its token expires — never persisted, never
 * written back to a list.
 */

/** Whole-call ceiling for one resolver HTTP hop. The shared client only bounds inactivity
 *  (connect 15 s / read 20 s), so a silent or slow-dripping host held one hop for 20 s — or
 *  forever, a byte at a time — and a chain of hops held the play spinner for minutes before
 *  failover ever saw a failure. 10 s is far past a healthy hop (filmeflix's whole ajax+embed
 *  chain measured 14–18 s) and still fails a dead host fast. The chain as a whole is capped
 *  separately in StreamUrlResolver. */
internal const val RESOLVER_HTTP_TIMEOUT_MS = 6_000L

/** Embed candidates one resolve walks before giving up to the next source. The pages can list
 *  many; each is a full HTTP hop, so an unbounded walk is an unbounded spinner. */
internal const val MAX_EMBED_CANDIDATES = 3

/** Browser UA the source sites were proven with (same family as MegaResolver's). */
internal const val RESOLVER_UA =
    "Mozilla/5.0 (Linux; Android 13; SM-S918B) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

/** In-memory cache of resolved URLs, keyed by the scheme URL, expiring with the token. */
internal class ResolvedUrlCache {
    data class Entry(val url: String, val headers: String?, val expiresEpochSec: Long)

    // Access-ordered, capped: ~200 titles x ~1 KB, replay/troca de fonte imediatos.
    private val entries = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) =
            size > MAX_ENTRIES
    }

    fun getEntry(key: String, nowEpochSec: Long = System.currentTimeMillis() / 1000): Entry? =
        synchronized(entries) {
            val e = entries[key] ?: return null
            if (e.expiresEpochSec <= nowEpochSec) { entries.remove(key); null } else e
        }

    fun get(key: String, nowEpochSec: Long = System.currentTimeMillis() / 1000): String? =
        getEntry(key, nowEpochSec)?.url

    fun put(key: String, url: String, expiresEpochSec: Long, headers: String? = null) {
        synchronized(entries) { entries[key] = Entry(url, headers, expiresEpochSec) }
    }

    fun remove(key: String) { synchronized(entries) { entries.remove(key) } }

    private companion object { const val MAX_ENTRIES = 200 }
}

/** `expires=<epoch>` / `e=<epoch>` token expiry from a resolved URL, when present. */
internal fun tokenExpiryEpochSec(url: String, vararg params: String): Long? {
    for (param in params) {
        Regex("""[?&]${Regex.escape(param)}=(\d+)""").find(url)
            ?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
    }
    return null
}

/**
 * First playable-looking media URL (.m3u8/.mp4) in an embed page — the generic scrape the
 * pobreflix design allows for embeds whose real extraction is not proven yet (vaiquecol /
 * superflix answered 403 to the vetting machine but the dubbed chain played on the owner's
 * device). Escaped slashes (`\/`, common in JSON-in-HTML) are undone first. Null when the
 * page carries none (403/Turnstile/challenge pages land here and the caller moves on).
 */
internal fun firstMediaUrl(html: String): String? =
    MEDIA_URL.find(html.replace("\\/", "/"))?.value?.trimEnd('\\', '"', '\'')

private val MEDIA_URL = Regex("""https?://[^\s"'\\<>]+\.(?:m3u8|mp4)(?:\?[^\s"'\\<>]*)?""")

/**
 * Tiny persistent key→value cache for stable slug→id mappings (megafilmeshd1 slug→TMDB/IMDb,
 * pobreflix slug→plenoflu path). Append-only log file, last write wins, compacted when it
 * grows past twice the live entries. A null [file] (tests) keeps it in memory only. Values
 * must not contain tabs/newlines; callers store `field|field|epoch` shapes. Never used for
 * resolved/token URLs — those stay in [ResolvedUrlCache].
 */
internal class PersistentStringCache(private val file: File?) {
    private val entries = LinkedHashMap<String, String>()
    private var lines = 0

    init {
        val arquivo = file
        if (arquivo != null && arquivo.isFile) {
            runCatching {
                arquivo.forEachLine { line ->
                    lines++
                    val tab = line.indexOf('\t')
                    if (tab > 0) entries[line.substring(0, tab)] = line.substring(tab + 1)
                }
            }
        }
    }

    @Synchronized
    fun get(key: String): String? = entries[key]

    @Synchronized
    fun put(key: String, value: String) {
        if (entries[key] == value) return
        entries.remove(key)
        entries[key] = value
        // Teto ~1.000 mapeamentos (~100 KB): sai o mais antigo.
        while (entries.size > 1000) entries.remove(entries.keys.first())
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            f.appendText("$key\t$value\n")
            lines++
            if (lines > entries.size * 2 + 1000) {
                f.writeText(entries.entries.joinToString("") { "${it.key}\t${it.value}\n" })
                lines = entries.size
            }
        }
    }

    @Synchronized
    fun remove(key: String) {
        if (entries.remove(key) == null) return
        val f = file ?: return
        runCatching {
            f.writeText(entries.entries.joinToString("") { "${it.key}\t${it.value}\n" })
            lines = entries.size
        }
    }
}

internal fun resolverFailure(schemeUrl: String, cause: Exception? = null): IOException =
    IOException("$schemeUrl não resolveu", cause)
