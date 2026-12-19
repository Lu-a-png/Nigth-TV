package tv.own.owntv.core.content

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
 * The identity is the normalized title ([normalizeTitle], stored on the row as
 * `titleKey`) plus the year when one is known — a remake (same title, different
 * year) is a different title and never merges. A row with NO year (the Mega
 * block of a Night1 list: no `ano:`, no `capa:`) folds into the card that has
 * the year and the poster, but only when the title carries exactly ONE distinct
 * year in the scope being shown: with two or more years the year-less row could
 * belong to either remake, so it stays its own card rather than guessing. When
 * no row of the title has a year, the year-less duplicates merge with each
 * other. Which case a title is in cannot be decided from one row, so every
 * surface resolves it against a census of its scope ([TitleCensusRow] from the
 * DAOs for the grid and the counts, the result list itself for search, the
 * same-title rows for the details/sources): grid, search, counts and
 * failover all apply the one rule above.
 */
object VodGrouping {

    /** Accent/case/punctuation-folded title — see [tv.own.owntv.core.database.entity.titleKeyOf]. */
    fun normalizeTitle(name: String): String = tv.own.owntv.core.database.entity.titleKeyOf(name)

    /** The year a row is grouped by: the declared one, else the one its title carried. */
    fun effectiveYear(year: Int?, parsedYear: Int?): Int? = year ?: parsedYear

    /**
     * The resolved identity of one row given its title's census in the scope, or
     * null when the row never groups (title too short, or a year-less row of an
     * ambiguous title — two or more distinct years, so it is its own card).
     * [census] is null when the scope holds no year for the title at all.
     */
    fun identityKey(titleKey: String, year: Int?, census: TitleCensusRow?): String? {
        if (titleKey.length < 2) return null
        return when {
            year != null -> "$titleKey|$year"
            census == null -> "$titleKey|"
            census.yearCount == 1 -> "$titleKey|${census.soleYear}"
            else -> null
        }
    }

    /**
     * Resolved identity per item of a list already in hand (search results, the
     * same-title rows behind a details page): the census is the list itself.
     * Null = never groups, see [identityKey].
     */
    fun resolvedKeys(items: List<Pair<String, Int?>>): List<String?> {
        val census = censusOf(items)
        return items.map { (titleKey, year) -> identityKey(titleKey, year, census[titleKey]) }
    }

    /**
     * The census of [items] (titleKey to effective year): one entry per title
     * that has both a year-less row and at least one distinct year — the only
     * titles whose year-less rows need a decision. A title absent here has no
     * year in scope, so its year-less rows merge with each other.
     */
    fun censusOf(items: List<Pair<String, Int?>>): Map<String, TitleCensusRow> {
        val years = HashMap<String, MutableSet<Int>>()
        val yearless = HashSet<String>()
        for ((titleKey, year) in items) {
            if (titleKey.length < 2) continue
            if (year == null) yearless.add(titleKey)
            else years.getOrPut(titleKey) { HashSet() }.add(year)
        }
        return yearless.mapNotNull { titleKey ->
            val distinct = years[titleKey]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            titleKey to TitleCensusRow(titleKey, distinct.size, distinct.max())
        }.toMap()
    }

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
     * Stateful dedupe for a paged list being built in order (the VOD twin of the
     * channel Grouper): [accept] returns true for the first row of each resolved
     * identity. The [census] of the list's scope is what lets a year-less row be
     * dropped even when it sorts BEFORE the card with the year and poster (the
     * unaccented Mega block precedes the accented Cineflix one in playlist and
     * A–Z order alike): with exactly one year in scope the year-less row is a
     * reserve of that card wherever it sits, and with two or more it is
     * ambiguous and always shows. Rows whose identity cannot be keyed always pass.
     */
    class Grouper(private val census: Map<String, TitleCensusRow> = emptyMap()) {
        private val seen = HashSet<String>()

        fun accept(titleKey: String, year: Int?): Boolean {
            val key = identityKey(titleKey, year, census[titleKey]) ?: return true
            // A year-less row resolved into the year's card is never the card
            // itself, even when it arrives first: the row carrying the year (and
            // the poster) is the representative, this one is its reserve source.
            if (year == null && census[titleKey]?.yearCount == 1) return false
            return seen.add(key)
        }

        fun accept(movie: MovieEntity): Boolean =
            accept(movie.titleKey, effectiveYear(movie.year, movie.parsedYear))

        fun accept(series: SeriesEntity): Boolean =
            accept(series.titleKey, effectiveYear(series.year, series.parsedYear))
    }
}

/**
 * One title's year census in a scope: how many distinct years its rows carry
 * and the largest of them (the only one, when [yearCount] is 1). The DAOs
 * return these for titles that have both a year-less row and a year; see
 * [VodGrouping.censusOf] for the same shape built from a list in hand.
 */
data class TitleCensusRow(
    val titleKey: String,
    val yearCount: Int,
    val soleYear: Int?,
)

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
