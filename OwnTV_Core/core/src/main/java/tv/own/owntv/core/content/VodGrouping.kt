package tv.own.owntv.core.content

import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject
import tv.own.owntv.core.database.entity.EpisodeEntity
import tv.own.owntv.core.database.entity.MovieEntity
import tv.own.owntv.core.database.entity.SeriesEntity

/**
 * Identity of a VOD title for reserve-source grouping: the same film or show
 * arriving twice (a Night1 block's `fonte:` lines, an M3U duplicate, the same
 * title in two playlists) is ONE card whose extra rows are reserve sources,
 * exactly as grouped channels already behave.
 *
 * The key is the normalized title plus the year when one is known — a remake
 * (same title, different year) is a different title and never merges. With no
 * year the key falls back to title + source + category, which only merges the
 * exact duplicates a single list carries (reserve lines share name and group)
 * and never guesses across playlists.
 */
object VodGrouping {

    fun normalizeTitle(name: String): String =
        Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    /** Group key, or null when the title is too short to group safely. */
    fun movieKey(name: String, year: Int?, sourceId: Long, categoryId: Long?): String? {
        val title = normalizeTitle(name)
        if (title.length < 2) return null
        return if (year != null) "m|$title|$year" else "m|$title|s$sourceId|c${categoryId ?: -1}"
    }

    fun movieKey(movie: MovieEntity): String? =
        movieKey(movie.name, movie.year ?: movie.parsedYear, movie.sourceId, movie.categoryId)

    fun seriesKey(name: String, year: Int?, sourceId: Long, categoryId: Long?): String? {
        val title = normalizeTitle(name)
        if (title.length < 2) return null
        return if (year != null) "s|$title|$year" else "s|$title|s$sourceId|c${categoryId ?: -1}"
    }

    fun seriesKey(series: SeriesEntity): String? =
        seriesKey(series.name, series.year ?: series.parsedYear, series.sourceId, series.categoryId)

    /** One entry per season×episode, however many reserve sources it carries. */
    fun episodeKey(episode: EpisodeEntity): String = "e|${episode.seasonNumber}x${episode.episodeNumber}"

    /**
     * One row per TxE: duplicate episode rows (reserve sources a sync wrote
     * before the merge, or another playlist's copy under the same show) fold
     * into the first row, their URLs appended to its reserve sources so
     * failover still reaches them and autoplay advances to the next episode
     * instead of replaying this one on the reserve.
     */
    fun dedupeEpisodes(episodes: List<EpisodeEntity>): List<EpisodeEntity> {
        val byTxE = LinkedHashMap<Pair<Int, Int>, MutableList<EpisodeEntity>>()
        episodes.forEach { ep -> byTxE.getOrPut(ep.seasonNumber to ep.episodeNumber) { ArrayList() }.add(ep) }
        if (byTxE.values.all { it.size == 1 }) return episodes
        return byTxE.values.map { rows ->
            val first = rows.first()
            if (rows.size == 1) return@map first
            val extra = rows.drop(1).flatMap { row ->
                listOf(
                    AlternateSource(row.streamUrl, row.httpHeaders, row.drmConfig, row.manifestType, row.sourceLabel),
                ) + row.alternates
            }.filter { it.url != first.streamUrl }
            first.copy(
                alternateSources = AlternateSource.encode(first.alternates + extra),
            )
        }
    }

    /**
     * Stateful dedupe for a list being built in order (the VOD twin of the
     * channel Grouper): [accept] returns true for the first row of each title.
     * Rows whose identity cannot be keyed always pass.
     */
    class Grouper {
        private val seen = HashSet<String>()

        fun accept(key: String?): Boolean {
            if (key == null) return true
            return seen.add(key)
        }
    }
}

/**
 * One reserve source of a movie or episode: everything playback needs to open
 * it instead of the row's own [MovieEntity.streamUrl]. Stored as a JSON array
 * in the row's `alternateSources` column (v59); the row itself stays the
 * representative, so favorites/history/progress pinned to it never move.
 */
data class AlternateSource(
    val url: String,
    val httpHeaders: String? = null,
    val drmConfig: String? = null,
    val manifestType: String? = null,
    /** Label this reserve declares for itself (Night1 `| 720p | dub`); null when it says
     *  nothing — including every JSON written before labels existed. */
    val label: String? = null,
) {
    companion object {
        fun encode(sources: List<AlternateSource>): String? {
            val unique = sources.distinctBy { it.url }
            if (unique.isEmpty()) return null
            val array = JSONArray()
            unique.forEach { source ->
                val item = JSONObject()
                    .put("url", source.url)
                    .put("headers", source.httpHeaders ?: JSONObject.NULL)
                    .put("drm", source.drmConfig ?: JSONObject.NULL)
                    .put("manifest", source.manifestType ?: JSONObject.NULL)
                // Label only when declared: writing `"label":null` would change the
                // stored JSON of every reserve-carrying row and rewrite them all on
                // the next resync for a field they don't use.
                if (source.label != null) item.put("label", source.label)
                array.put(item)
            }
            return array.toString()
        }

        fun decode(encoded: String?): List<AlternateSource> {
            if (encoded.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(encoded)
                List(array.length()) { i ->
                    val item = array.getJSONObject(i)
                    AlternateSource(
                        url = item.getString("url"),
                        httpHeaders = item.optString("headers").takeIf { it.isNotEmpty() && !item.isNull("headers") },
                        drmConfig = item.optString("drm").takeIf { it.isNotEmpty() && !item.isNull("drm") },
                        manifestType = item.optString("manifest").takeIf { it.isNotEmpty() && !item.isNull("manifest") },
                        label = item.optString("label").takeIf { it.isNotEmpty() && !item.isNull("label") },
                    )
                }.filter { it.url.isNotBlank() }
            }.getOrDefault(emptyList())
        }
    }
}

val MovieEntity.alternates: List<AlternateSource> get() = AlternateSource.decode(alternateSources)
val EpisodeEntity.alternates: List<AlternateSource> get() = AlternateSource.decode(alternateSources)
