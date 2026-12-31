package tv.own.owntv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.own.owntv.core.database.entity.EpisodeEntity
import tv.own.owntv.core.database.entity.MovieEntity
import tv.own.owntv.core.network.HttpClient
import tv.own.owntv.core.settings.SourceOverrides
import tv.own.owntv.features.shell.components.VodSourceTestState
import tv.own.owntv.features.shell.components.vodTestSource

/**
 * Last VOD source that actually played, per movie/episode — the VOD twin of
 * [NightSourceHealth]'s last-good channel. SharedPreferences, no Room schema
 * change: the stored value is the source's stored URL (scheme URLs like
 * mega:// are stable identities; a direct URL that later rotates simply stops
 * matching and the list order takes over again).
 */
object NightVodSourceMemory {
    private const val PREFS = "night_vod_source_memory"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun movieKey(movie: MovieEntity): String =
        "movie|${movie.sourceId}|" + (movie.remoteId?.takeIf { it.isNotBlank() }
            ?: "${movie.name.lowercase()}|${movie.year ?: ""}")

    fun episodeKey(episode: EpisodeEntity): String =
        "episode|" + (episode.remoteId?.takeIf { it.isNotBlank() }
            ?: "${episode.seriesId}|${episode.seasonNumber}x${episode.episodeNumber}")

    fun rememberedUrl(context: Context, key: String): String? =
        prefs(context).getString(key, null)?.takeIf { it.isNotBlank() }

    fun recordPlayed(context: Context, key: String, streamUrl: String) {
        if (streamUrl.isBlank()) return
        prefs(context).edit().putString(key, streamUrl).apply()
    }

    /** The remembered source failed: drop the seal so it stops coming first. */
    fun forget(context: Context, key: String, streamUrl: String) {
        if (rememberedUrl(context, key) == streamUrl) {
            prefs(context).edit().remove(key).apply()
        }
    }
}

/**
 * Light per-source test for the details page, in the channel probe's spirit:
 * resolve the scheme fresh, then one short request — HEAD, falling back to a
 * 1-byte ranged GET when HEAD is refused — with the same UA/headers playback
 * would send. Sequential and short-timeout so the UI never hangs; a verdict
 * is only OK/FAILED, it never quarantines or reorders anything by itself.
 */
object NightVodSourceTester {
    private val client = okhttp3.OkHttpClient.Builder()
        .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    suspend fun test(
        storedUrl: String,
        httpHeaders: String?,
        source: tv.own.owntv.core.database.entity.SourceEntity?,
        resolve: suspend (String) -> String?,
    ): VodSourceTestState = vodTestSource(storedUrl, resolve) { resolved ->
        withContext(Dispatchers.IO) {
            // Headers que o resolvedor cunhou nesta resolução (Referer/UA
            // da receita) valem no teste igual ao play: sem eles a sonda
            // tomava 403 e reprovava fonte viva de esquema novo.
            val minted = tv.own.owntv.core.resolvers.ResolverHeaders.get(storedUrl)
                ?: tv.own.owntv.core.resolvers.ResolverHeaders.get(resolved)
            val headers = tv.own.owntv.core.network.StreamHeaders.decode(
                SourceOverrides.headersWithReferer(httpHeaders, source),
            ) + tv.own.owntv.core.network.StreamHeaders.decode(minted)
            fun request(head: Boolean): Int? = runCatching {
                val builder = okhttp3.Request.Builder().url(resolved)
                    .header("User-Agent", HttpClient.userAgentFor(resolved, source?.userAgent))
                headers.forEach { (name, value) -> builder.header(name, value) }
                if (head) builder.head() else builder.header("Range", "bytes=0-0")
                client.newCall(builder.build()).execute().use { it.code }
            }.getOrNull()
            val headCode = request(head = true)
            // Some CDNs refuse HEAD outright while serving the file fine.
            if (headCode == 403 || headCode == 405 || headCode == 501) request(head = false) else headCode
        }
    }
}
