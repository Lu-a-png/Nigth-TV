package tv.own.owntv

import android.content.Context
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.matchName
import tv.own.owntv.core.live.ChannelVersion
import tv.own.owntv.core.sports.ChannelFacets

/**
 * Night TV channel grouping: channels that are the same station in another
 * quality, category or playlist (SBT, SBT HD, BR| SBT FHD) show once in the
 * lists and the zap order, and their twins become the quick-switch sources
 * in the player. Grouping is presentation-only — database rows are untouched.
 *
 * The key is OwnTV's own normalized name ([ChannelFacets.portableKey], country
 * prefix and quality marks removed) plus the country when the name carries
 * one, so regional feeds (SBT SP vs SBT RJ, whose keys differ) and different
 * countries' same-named channels never merge. Very short keys ("TV", "24")
 * are not grouped at all, matching [tv.own.owntv.core.live.ChannelVersionRules].
 */
object NightChannelGroups {
    /**
     * The station key: normalized name only. Country is checked separately by
     * [Grouper], because "SBT" (no country) and "BR| SBT" are the same station
     * while "ES| DAZN 1" and "AR| DAZN 1" are not — a single string key cannot
     * express both.
     */
    fun groupKey(channel: ChannelEntity): String? {
        val key = ChannelFacets.of(channel.matchName).portableKey
        return key.takeIf { it.length >= 3 }
    }

    /**
     * Stateful grouping for a list being built in order: [accept] returns true
     * for the first channel of each station (and for a same-named channel from
     * a conflicting country, which is a different feed), false for twins.
     */
    class Grouper {
        private val countriesByKey = HashMap<String, MutableList<String?>>()

        fun accept(channel: ChannelEntity): Boolean {
            val facets = ChannelFacets.of(channel.matchName)
            val key = facets.portableKey
            if (key.length < 3) return true
            val seen = countriesByKey.getOrPut(key) { mutableListOf() }
            val twin = seen.any { it == null || facets.country == null || it == facets.country }
            if (!twin) seen.add(facets.country)
            return !twin
        }
    }

    /**
     * One representative per group, in list order. [keepId] (the channel being
     * watched) always survives as its group's representative so the zap list
     * never loses the current channel to a twin.
     */
    fun dedupe(channels: List<ChannelEntity>, keepId: Long = -1L): List<ChannelEntity> {
        val grouper = Grouper()
        val out = ArrayList<ChannelEntity>(channels.size)
        for (channel in channels) {
            val first = grouper.accept(channel)
            if (first || channel.id == keepId) out.add(channel)
        }
        // If keepId was not the first of its group, both it and the earlier twin
        // are in: drop the twin, keep the watched channel.
        val keep = channels.firstOrNull { it.id == keepId } ?: return out
        val keepKey = groupKey(keep) ?: return out
        val keepCountry = ChannelFacets.of(keep.matchName).country
        return out.filter { channel ->
            channel.id == keepId || groupKey(channel) != keepKey ||
                ChannelFacets.of(channel.matchName).country?.let { it != keepCountry && keepCountry != null } == true
        }
    }
}

/** Night TV search grouping: same identity becomes one expandable row. */
object NightSearchGroups {
    fun channelGroups(channels: List<ChannelEntity>): List<List<ChannelEntity>> {
        val groups = LinkedHashMap<String, MutableList<ChannelEntity>>()
        val singles = mutableListOf<List<ChannelEntity>>()
        for (channel in channels) {
            val key = NightChannelGroups.groupKey(channel)
            if (key == null) singles.add(listOf(channel))
            else groups.getOrPut(key) { mutableListOf() }.add(channel)
        }
        // Preserve first-appearance order across groups and singles.
        val order = channels.map { NightChannelGroups.groupKey(it) ?: "single-${it.id}" }.distinct()
        return order.map { k -> groups[k] ?: singles.first { NightChannelGroups.groupKey(it[0]) == null && "single-${it[0].id}" == k } }
    }

    /**
     * Movie results grouped by resolved identity (VodGrouping over the result
     * list itself): a year-less duplicate folds into the one-year card, an
     * ambiguous year-less title stays its own row, remakes never merge. Each
     * group is ordered representative-first — the row with the year and poster
     * leads, year-less reserves follow — and groups keep first-appearance order.
     */
    fun movieGroups(movies: List<tv.own.owntv.core.database.entity.MovieEntity>): List<List<tv.own.owntv.core.database.entity.MovieEntity>> {
        val grouping = tv.own.owntv.core.content.VodGrouping
        val keys = grouping.resolvedKeys(movies.map { it.titleKey to grouping.effectiveYear(it.year, it.parsedYear) })
        val groups = LinkedHashMap<String, MutableList<tv.own.owntv.core.database.entity.MovieEntity>>()
        movies.forEachIndexed { index, movie ->
            groups.getOrPut(keys[index] ?: "single-${movie.id}") { ArrayList() }.add(movie)
        }
        return groups.values.map { group ->
            group.sortedWith(
                compareBy(
                    { grouping.effectiveYear(it.year, it.parsedYear) == null },
                    { it.posterUrl == null },
                ),
            )
        }
    }

    /**
     * Series results grouped like [movieGroups], with the standing search rule on
     * top: shows only group when their season AND episode counts are known and
     * equal ([counts] by series id), so a partial copy never hides behind a
     * complete one in search.
     */
    fun seriesGroups(
        series: List<tv.own.owntv.core.database.entity.SeriesEntity>,
        counts: Map<Long, Pair<Int, Int>>,
    ): List<List<tv.own.owntv.core.database.entity.SeriesEntity>> {
        val grouping = tv.own.owntv.core.content.VodGrouping
        val keys = grouping.resolvedKeys(series.map { it.titleKey to grouping.effectiveYear(it.year, it.parsedYear) })
        val groups = LinkedHashMap<String, MutableList<tv.own.owntv.core.database.entity.SeriesEntity>>()
        series.forEachIndexed { index, show ->
            val countsForShow = counts[show.id]
            val base = keys[index]
            val key = if (base == null || countsForShow == null || countsForShow.first == 0 || countsForShow.second == 0) {
                "single-${show.id}"
            } else {
                base + "|" + countsForShow.first + "|" + countsForShow.second
            }
            groups.getOrPut(key) { ArrayList() }.add(show)
        }
        return groups.values.map { group ->
            group.sortedWith(
                compareBy(
                    { grouping.effectiveYear(it.year, it.parsedYear) == null },
                    { it.posterUrl == null },
                ),
            )
        }
    }
}

/**
 * Per-source health, learned from real playback: how often a source opened,
 * how often it failed for good, and when it last failed. Drives the order
 * automatic failover tries sources in — a stable 720p beats a 4K that drops.
 * Also remembers the last source that worked for each grouped channel.
 */
object NightSourceHealth {
    private const val PREFS = "night_source_health"
    private const val COOLDOWN_MS = 10 * 60 * 1000L
    const val FAILURES_TO_QUARANTINE = 3
    const val BASE_QUARANTINE_MS = 30 * 60 * 1000L
    const val MAX_QUARANTINE_MS = 4 * 60 * 60 * 1000L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun recordSuccess(context: Context, channel: ChannelEntity) {
        val p = prefs(context)
        val key = NightChannelGroups.groupKey(channel)
        p.edit()
            .putInt("ok_${channel.id}", p.getInt("ok_${channel.id}", 0) + 1)
            .putInt("streak_${channel.id}", 0)
            .putLong("quarUntil_${channel.id}", 0L)
            .putInt("quarLevel_${channel.id}", 0)
            .apply {
                if (key != null) putLong("good_$key", channel.id)
            }
            .apply()
    }

    fun recordFailure(context: Context, channel: ChannelEntity, now: Long = System.currentTimeMillis()) {
        val p = prefs(context)
        val streak = p.getInt("streak_${channel.id}", 0) + 1
        val editor = p.edit()
            .putInt("bad_${channel.id}", p.getInt("bad_${channel.id}", 0) + 1)
            .putInt("streak_${channel.id}", streak)
            .putLong("badAt_${channel.id}", now)
        if (enabled(context) && streak >= FAILURES_TO_QUARANTINE) {
            val level = p.getInt("quarLevel_${channel.id}", 0)
            editor.putLong("quarUntil_${channel.id}", now + quarantineDurationMs(level))
                .putInt("quarLevel_${channel.id}", level + 1)
                .putInt("streak_${channel.id}", 0)
        }
        editor.apply()
    }

    /** Background probe result: success clears quarantine; failure alone never quarantines. */
    fun recordProbe(context: Context, channelId: Long, ok: Boolean) {
        val p = prefs(context)
        if (ok) {
            p.edit().putInt("streak_$channelId", 0).putLong("quarUntil_$channelId", 0L)
                .putInt("ok_$channelId", p.getInt("ok_$channelId", 0) + 1).apply()
        } else if (p.getInt("streak_$channelId", 0) == 0) {
            p.edit().putInt("streak_$channelId", 1)
                .putInt("bad_$channelId", p.getInt("bad_$channelId", 0) + 1).apply()
        }
    }

    enum class State { UNTESTED, AVAILABLE, UNSTABLE, UNAVAILABLE, QUARANTINED }

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences("night_launcher", Context.MODE_PRIVATE)
            .getBoolean("night_quarantine_enabled", true)

    fun quarantineDurationMs(level: Int): Long =
        minOf(BASE_QUARANTINE_MS shl level.coerceIn(0, 3), MAX_QUARANTINE_MS)

    fun quarantinedUntil(context: Context, channelId: Long): Long =
        if (enabled(context)) prefs(context).getLong("quarUntil_$channelId", 0L) else 0L

    fun isQuarantined(context: Context, channelId: Long, now: Long = System.currentTimeMillis()): Boolean =
        quarantinedUntil(context, channelId) > now

    fun clearQuarantine(context: Context, channelId: Long) {
        prefs(context).edit()
            .putLong("quarUntil_$channelId", 0L)
            .putInt("quarLevel_$channelId", 0)
            .putInt("streak_$channelId", 0)
            .apply()
    }

    fun state(context: Context, channelId: Long, now: Long = System.currentTimeMillis()): State {
        if (isQuarantined(context, channelId, now)) return State.QUARANTINED
        val p = prefs(context)
        val ok = p.getInt("ok_$channelId", 0)
        val bad = p.getInt("bad_$channelId", 0)
        val streak = p.getInt("streak_$channelId", 0)
        return when {
            ok == 0 && bad == 0 -> State.UNTESTED
            streak >= 2 -> State.UNAVAILABLE
            streak == 1 || bad > ok -> State.UNSTABLE
            else -> State.AVAILABLE
        }
    }

    fun lastGoodId(context: Context, channel: ChannelEntity): Long {
        val key = NightChannelGroups.groupKey(channel) ?: return -1L
        return prefs(context).getLong("good_$key", -1L)
    }

    private fun score(context: Context, channelId: Long): Double {
        val p = prefs(context)
        val ok = p.getInt("ok_$channelId", 0)
        val bad = p.getInt("bad_$channelId", 0)
        if (ok == 0 && bad == 0) return 0.5 // unknown: neutral, quality decides
        var score = (ok + 1.0) / (ok + bad + 2.0)
        val badAt = p.getLong("badAt_$channelId", 0L)
        if (badAt > 0 && System.currentTimeMillis() - badAt < COOLDOWN_MS) score -= 0.5
        return score
    }

    /**
     * Sources in the order to try them for [profile]. The last source that
     * worked leads (except under Maximum quality / Data saver, where the
     * quality choice is the point); then health, then quality — ascending
     * quality for Data saver, descending otherwise.
     */
    fun ordered(
        context: Context,
        versions: List<ChannelVersion>,
        profile: NightPrefs.QualityProfile,
        lastGoodId: Long = -1L,
    ): List<ChannelVersion> {
        val quality = when (profile) {
            NightPrefs.QualityProfile.DATA_SAVER ->
                compareBy<ChannelVersion> { it.qualityRank }
            NightPrefs.QualityProfile.STABILITY ->
                compareBy<ChannelVersion> { kotlin.math.abs(it.qualityRank - 2) }
            else -> compareByDescending<ChannelVersion> { it.qualityRank }
        }
        val healthFirst = profile != NightPrefs.QualityProfile.MAX &&
            profile != NightPrefs.QualityProfile.DATA_SAVER
        return versions.sortedWith(
            compareBy<ChannelVersion> { isQuarantined(context, it.channel.id) }
                .thenByDescending {
                healthFirst && it.channel.id == lastGoodId
            }.thenByDescending {
                if (healthFirst) score(context, it.channel.id) else 0.0
            }.then(quality)
                .thenBy { it.channel.sortOrder },
        )
    }
}
