package tv.own.owntv.core.database.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import tv.own.owntv.core.catalog.withProviderCatalogMetadata
import tv.own.owntv.core.database.entity.ContentHashProjection
import tv.own.owntv.core.database.entity.EpisodeEntity
import tv.own.owntv.core.database.entity.SeasonEntity
import tv.own.owntv.core.database.entity.SeriesEntity
import tv.own.owntv.core.database.entity.nameKeyOf

/** Series browsing plus the Show → Season → Episode hierarchy. */
@Dao
interface SeriesDao {
    // --- Series ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSeriesNormalized(series: List<SeriesEntity>)

    suspend fun upsertSeries(series: List<SeriesEntity>) =
        upsertSeriesNormalized(series.map(SeriesEntity::withProviderCatalogMetadata))

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSeriesNormalized(series: List<SeriesEntity>)

    suspend fun insertSeries(series: List<SeriesEntity>) =
        insertSeriesNormalized(series.map(SeriesEntity::withProviderCatalogMetadata))

    /** Like [upsertSeries] but returns the row ids — the M3U series import needs them for episodes. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSeriesReturnIdsNormalized(series: List<SeriesEntity>): List<Long>

    suspend fun upsertSeriesReturnIds(series: List<SeriesEntity>): List<Long> =
        upsertSeriesReturnIdsNormalized(series.map(SeriesEntity::withProviderCatalogMetadata))

    /** Like [upsertSeasons] but returns the row ids — the M3U series import needs them for episodes. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSeasonsReturnIds(seasons: List<SeasonEntity>): List<Long>

    @Update
    suspend fun updateSeriesNormalized(series: List<SeriesEntity>)

    suspend fun updateSeries(series: List<SeriesEntity>) =
        updateSeriesNormalized(series.map(SeriesEntity::withProviderCatalogMetadata))

    @Query("DELETE FROM series WHERE sourceId = :sourceId")
    suspend fun clearSource(sourceId: Long)

    @Query("SELECT * FROM series WHERE id = :id")
    suspend fun getSeriesById(id: Long): SeriesEntity?

    @Query("SELECT * FROM series WHERE id IN (:ids)")
    suspend fun getSeriesByIds(ids: List<Long>): List<SeriesEntity>

    // --- Stable-key lookups (Backup & Restore resolution: content ids change on re-sync) ---
    @Query("SELECT * FROM series WHERE sourceId = :sourceId AND remoteId = :remoteId LIMIT 1")
    suspend fun findSeriesByRemote(sourceId: Long, remoteId: String): SeriesEntity?

    @Query("SELECT remoteId FROM series WHERE sourceId = :sourceId AND remoteId IS NOT NULL")
    suspend fun remoteIdsForSource(sourceId: Long): List<String>

    @Query("SELECT remoteId, id, contentHash, sortOrder FROM series WHERE sourceId = :sourceId AND remoteId IS NOT NULL")
    suspend fun contentHashesForSource(sourceId: Long): List<ContentHashProjection>

    /**
     * Write only the position of a row whose content did not change.
     *
     * The whole point is what it does *not* touch. Room's `@Update` writes every column and, on
     * this table's insert path, re-derives the provider-catalogue metadata from the title — all for
     * a row that is byte-identical and has merely slid down the list because the provider removed
     * something above it. One measured resync had 1,397 real changes producing 255,775 of those.
     */
    @Query("UPDATE series SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun setSortOrder(id: Long, sortOrder: Int)

    /** One transaction for the whole batch; without it each statement pays its own commit. */
    @Transaction
    suspend fun applyPositionMoves(ids: List<Long>, sortOrders: List<Int>) {
        for (i in ids.indices) setSortOrder(ids[i], sortOrders[i])
    }

    /**
     * Shift every row of this source whose position lies in a span.
     *
     * Removing two channels near the top of a 30,000-channel list moves all 30,000 below them by
     * exactly -2. That is one statement, not 30,000 writes. The caller has already proved that the
     * span contains nothing but the rows it means to move — see `collapsePositionRuns`.
     */
    @Query("UPDATE series SET sortOrder = sortOrder + :delta WHERE sourceId = :sourceId AND sortOrder BETWEEN :fromSortOrder AND :toSortOrder")
    suspend fun shiftSortOrders(sourceId: Long, fromSortOrder: Int, toSortOrder: Int, delta: Int)

    /** Takes [PARKED_SORT_ORDER] off the rows [applyPositionRanges] parked. */
    @Query("UPDATE series SET sortOrder = sortOrder - :parked WHERE sourceId = :sourceId AND sortOrder >= :parked / 2")
    suspend fun unparkSortOrders(sourceId: Long, parked: Int = PARKED_SORT_ORDER)

    /** Every range parks its rows (see [PARKED_SORT_ORDER]), so no range shifts a row twice. */
    @Transaction
    suspend fun applyPositionRanges(sourceId: Long, froms: List<Int>, tos: List<Int>, deltas: List<Int>) {
        for (i in froms.indices) shiftSortOrders(sourceId, froms[i], tos[i], deltas[i] + PARKED_SORT_ORDER)
        unparkSortOrders(sourceId)
    }


    @Query("DELETE FROM series WHERE sourceId = :sourceId AND remoteId IN (:remoteIds)")
    suspend fun deleteByRemoteIds(sourceId: Long, remoteIds: List<String>)

    // --- Re-sync delta check (Stalker paged catalogs): skip categories whose item count is unchanged ---
    @Query("SELECT categoryId, COUNT(*) AS itemCount FROM series WHERE sourceId = :sourceId AND categoryId IS NOT NULL GROUP BY categoryId")
    suspend fun countsByCategoryOnce(sourceId: Long): List<CategoryItemCount>

    @Query("SELECT remoteId FROM series WHERE sourceId = :sourceId AND categoryId = :categoryId AND remoteId IS NOT NULL")
    suspend fun remoteIdsForCategory(sourceId: Long, categoryId: Long): List<String>

    /** Prune scope for the per-category sync fallback — see [MovieDao.remoteIdsInCategories]. */
    @Query("SELECT remoteId FROM series WHERE sourceId = :sourceId AND categoryId IN (:categoryIds) AND remoteId IS NOT NULL")
    suspend fun remoteIdsInCategories(sourceId: Long, categoryIds: List<Long>): List<String>

    /** Exact name, read through the `(sourceId, nameKey)` index. */
    suspend fun findSeriesByName(sourceId: Long, name: String): SeriesEntity? = findSeriesByNameByKey(sourceId, nameKeyOf(name), name)

    @Query("SELECT * FROM series WHERE sourceId = :sourceId AND nameKey = :key AND name = :name LIMIT 1")
    suspend fun findSeriesByNameByKey(sourceId: Long, key: String, name: String): SeriesEntity?

    @Query("SELECT * FROM episodes WHERE seriesId = :seriesId AND remoteId = :remoteId LIMIT 1")
    suspend fun findEpisodeByRemote(seriesId: Long, remoteId: String): EpisodeEntity?

    @Query("SELECT e.* FROM episodes e JOIN series s ON s.id = e.seriesId WHERE s.sourceId = :sourceId AND e.remoteId = :remoteId LIMIT 1")
    suspend fun findEpisodeBySourceRemote(sourceId: Long, remoteId: String): EpisodeEntity?

    /** Episodes of [sourceId] with these provider ids, in one read — a media server's watched list. */
    @Query("SELECT e.* FROM episodes e JOIN series s ON s.id = e.seriesId WHERE s.sourceId = :sourceId AND e.remoteId IN (:remoteIds)")
    suspend fun findEpisodesBySourceRemoteIds(sourceId: Long, remoteIds: List<String>): List<EpisodeEntity>

    @Query("SELECT * FROM episodes WHERE seriesId = :seriesId AND seasonNumber = :season AND episodeNumber = :episode LIMIT 1")
    suspend fun findEpisodeByNumber(seriesId: Long, season: Int, episode: Int): EpisodeEntity?

    /**
     * Twins of a show by grouping identity (titleKey) — the series twin of
     * [MovieDao.twinsByTitleKey]: same normalized title carrying [year], plus the
     * year-less rows only when [includeYearless] (the title's census holds exactly
     * one distinct year, or none), so an ambiguous year-less show never folds into
     * a remake. Their episodes fold into the opened show's, TxE by TxE.
     */
    @Query(
        "SELECT * FROM series WHERE sourceId IN (:sourceIds) AND titleKey = :titleKey AND id != :excludeId " +
            "AND ((:year IS NOT NULL AND COALESCE(year, parsedYear) = :year) " +
            "OR (:includeYearless AND COALESCE(year, parsedYear) IS NULL)) " +
            "ORDER BY COALESCE(year, parsedYear) IS NULL, posterUrl IS NULL, sourceId ASC, sortOrder ASC LIMIT 8",
    )
    suspend fun twinsByTitleKey(
        titleKey: String,
        year: Int?,
        includeYearless: Boolean,
        sourceIds: List<Long>,
        excludeId: Long,
    ): List<SeriesEntity>

    /**
     * The grouping census of one browse scope (see VodGrouping): titles carrying both
     * a year-less row and at least one year, with how many distinct years they carry.
     * [categoryId] scopes to one folder (null = every folder of [sourceIds]);
     * [queryKey] is the inline search text already folded with nameKeyOf ("" = no
     * search); [excludedCategoryIds] are the hidden/locked folders the list filters
     * out, so a year twin the user cannot see never swallows the year-less card.
     */
    @Query(
        "SELECT titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM series WHERE sourceId IN (:sourceIds) " +
            "AND (:categoryId IS NULL OR categoryId = :categoryId) " +
            "AND (:queryKey = '' OR nameKey LIKE '%' || :queryKey || '%') " +
            "AND (categoryId IS NULL OR categoryId NOT IN (:excludedCategoryIds)) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND yearCount >= 1 AND length(titleKey) >= 2",
    )
    fun titleCensus(
        sourceIds: List<Long>,
        categoryId: Long?,
        queryKey: String,
        excludedCategoryIds: List<Long>,
    ): Flow<List<tv.own.owntv.core.content.TitleCensusRow>>

    /** [titleCensus] over the profile's favorites — the Favorites list's own scope. */
    @Query(
        "SELECT titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM series INNER JOIN favorites f ON f.itemId = series.id AND f.mediaType = 'SERIES' " +
            "WHERE f.profileId = :profileId AND sourceId IN (:sourceIds) " +
            "AND (:queryKey = '' OR nameKey LIKE '%' || :queryKey || '%') " +
            "AND (categoryId IS NULL OR categoryId NOT IN (:excludedCategoryIds)) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND yearCount >= 1 AND length(titleKey) >= 2",
    )
    fun titleCensusFavorites(
        profileId: Long,
        sourceIds: List<Long>,
        queryKey: String,
        excludedCategoryIds: List<Long>,
    ): Flow<List<tv.own.owntv.core.content.TitleCensusRow>>

    /** [titleCensus] over the profile's watch history — the History list's own scope. */
    @Query(
        "SELECT titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM series INNER JOIN watch_history h ON h.itemId = series.id AND h.mediaType = 'SERIES' " +
            "WHERE h.profileId = :profileId AND sourceId IN (:sourceIds) " +
            "AND (:queryKey = '' OR nameKey LIKE '%' || :queryKey || '%') " +
            "AND (categoryId IS NULL OR categoryId NOT IN (:excludedCategoryIds)) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND yearCount >= 1 AND length(titleKey) >= 2",
    )
    fun titleCensusHistory(
        profileId: Long,
        sourceIds: List<Long>,
        queryKey: String,
        excludedCategoryIds: List<Long>,
    ): Flow<List<tv.own.owntv.core.content.TitleCensusRow>>

    /** The year census of ONE title across [sourceIds] — the details page's scope. */
    @Query(
        "SELECT :titleKey AS titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, " +
            "MAX(COALESCE(year, parsedYear)) AS soleYear FROM series " +
            "WHERE sourceId IN (:sourceIds) AND titleKey = :titleKey",
    )
    suspend fun titleCensusFor(sourceIds: List<Long>, titleKey: String): tv.own.owntv.core.content.TitleCensusRow

    @Query("SELECT * FROM series WHERE categoryId = :categoryId ORDER BY sortOrder ASC, name ASC")
    fun pagingByCategory(categoryId: Long): PagingSource<Int, SeriesEntity>

    @Query("SELECT * FROM series WHERE categoryId = :categoryId ORDER BY nameKey ASC, name ASC")
    fun pagingByCategoryAlpha(categoryId: Long): PagingSource<Int, SeriesEntity>

    @Query("SELECT * FROM series WHERE sourceId IN (:sourceIds) ORDER BY nameKey ASC, name ASC")
    fun pagingAll(sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    // --- Collections (v62) — see MovieDao.pagingByCollection. ---
    @Query(
        "SELECT * FROM series WHERE sourceId IN (:sourceIds) AND collections IS NOT NULL " +
            "AND instr(collections, :pattern) > 0 " +
            "ORDER BY COALESCE(year, parsedYear) IS NULL, COALESCE(year, parsedYear) ASC, nameKey ASC, name ASC",
    )
    fun pagingByCollection(sourceIds: List<Long>, pattern: String): PagingSource<Int, SeriesEntity>

    @Query(
        "SELECT * FROM series WHERE sourceId IN (:sourceIds) AND collections IS NOT NULL " +
            "AND instr(collections, :pattern) > 0 AND nameKey LIKE '%' || :key || '%' " +
            "ORDER BY COALESCE(year, parsedYear) IS NULL, COALESCE(year, parsedYear) ASC, nameKey ASC, name ASC",
    )
    fun searchInCollection(key: String, sourceIds: List<Long>, pattern: String): PagingSource<Int, SeriesEntity>

    @Query(
        "SELECT COUNT(*) FROM series WHERE sourceId IN (:sourceIds) AND collections IS NOT NULL " +
            "AND instr(collections, :pattern) > 0",
    )
    fun countByCollection(sourceIds: List<Long>, pattern: String): Flow<Int>

    @Query("SELECT collections FROM series WHERE sourceId IN (:sourceIds) AND collections IS NOT NULL")
    fun observeCollectionValues(sourceIds: List<Long>): Flow<List<String>>

    @Query("SELECT * FROM series WHERE sourceId IN (:sourceIds) ORDER BY sourceId ASC, sortOrder ASC, name ASC")
    fun pagingAllOriginal(sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    // Highest provider rating first; unrated (NULL) sink to the bottom (SQLite sorts NULL last in DESC).
    // Index-served by (sourceId, rating, name) / (categoryId, rating, name) — see MIGRATION_10_11.
    @Query("SELECT * FROM series WHERE sourceId IN (:sourceIds) ORDER BY rating DESC, name ASC")
    fun pagingAllRating(sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    @Query("SELECT * FROM series WHERE categoryId = :categoryId ORDER BY rating DESC, name ASC")
    fun pagingByCategoryRating(categoryId: Long): PagingSource<Int, SeriesEntity>

    // Date added / last modification (newest first). NULLs sort lowest in SQLite, so unknown
    // dates land last and fall through to sortOrder DESC (reverse playlist order).
    @Query("SELECT * FROM series WHERE sourceId IN (:sourceIds) ORDER BY addedAt DESC, sortOrder DESC, id DESC")
    fun pagingAllDateAdded(sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    /** Newest titles first for Home's recent rows: release year, then when the list added it. */
    @Query(
        "SELECT * FROM series WHERE sourceId IN (:sourceIds) AND COALESCE(year, parsedYear) IS NOT NULL " +
            "ORDER BY COALESCE(year, parsedYear) DESC, addedAt DESC, sortOrder DESC, id DESC LIMIT :limit",
    )
    suspend fun snapshotRecent(sourceIds: List<Long>, limit: Int): List<SeriesEntity>

    @Query("SELECT * FROM series WHERE categoryId = :categoryId ORDER BY addedAt DESC, sortOrder DESC, id DESC")
    fun pagingByCategoryDateAdded(categoryId: Long): PagingSource<Int, SeriesEntity>

    @Query("SELECT * FROM series WHERE sourceId IN (:sourceIds) AND nameKey LIKE '%' || :key || '%' ORDER BY addedAt DESC, sortOrder DESC, id DESC")
    fun searchAllDateAdded(key: String, sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    @Query("SELECT * FROM series WHERE categoryId = :categoryId AND nameKey LIKE '%' || :key || '%' ORDER BY addedAt DESC, sortOrder DESC, id DESC")
    fun searchInCategoryDateAdded(key: String, categoryId: Long): PagingSource<Int, SeriesEntity>

    // --- Manual order (Move) — see ChannelDao for the join shape. ---
    /** Moved rows keep their saved position; the rest follow [alpha] (A–Z) or the playlist order
     *  around them — the same rule as `placePinned` for categories. */
    @Query(
            "WITH base AS (SELECT s.id AS id, s.sortOrder AS so, s.name AS nm, s.nameKey AS nk, 0 AS mp, o.position AS pos " +
            "FROM series s " +
            "LEFT JOIN content_order o ON o.itemId = s.id AND o.profileId = :profileId AND o.mediaType = 'SERIES' AND o.contextKey = :contextKey " +
            "WHERE s.categoryId = :categoryId), " +
            "slots AS (SELECT id, pos - (ROW_NUMBER() OVER (ORDER BY pos, id) - 1) AS slot, 0 AS grp, pos AS tie FROM base WHERE pos IS NOT NULL " +
            "UNION ALL SELECT id, ROW_NUMBER() OVER (ORDER BY CASE WHEN :alpha THEN nk END, mp, so, nm) - 1 AS slot, 1 AS grp, 0 AS tie FROM base WHERE pos IS NULL) " +
            "SELECT s.* FROM series s INNER JOIN slots sl ON sl.id = s.id ORDER BY sl.slot, sl.grp, sl.tie",
    )
    fun pagingByCategoryManual(categoryId: Long, profileId: Long, contextKey: String, alpha: Boolean): PagingSource<Int, SeriesEntity>


    @Query(
        "SELECT s.* FROM series s " +
            "INNER JOIN favorites f ON f.itemId = s.id AND f.mediaType = 'SERIES' " +
            "LEFT JOIN content_order o ON o.itemId = s.id AND o.profileId = :profileId AND o.mediaType = 'SERIES' AND o.contextKey = :contextKey " +
            "WHERE f.profileId = :profileId AND s.sourceId IN (:sourceIds) " +
            "ORDER BY (CASE WHEN o.position IS NULL THEN 1 ELSE 0 END), o.position, f.addedAt DESC",
    )
    fun pagingFavoritesManual(profileId: Long, contextKey: String, sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    /** Moved rows keep their saved position; the rest follow [alpha] (A–Z) or the playlist order
     *  around them — the same rule as `placePinned` for categories. */
    @Query(
            "WITH base AS (SELECT s.id AS id, s.sortOrder AS so, s.name AS nm, s.nameKey AS nk, 0 AS mp, o.position AS pos " +
            "FROM series s " +
            "LEFT JOIN content_order o ON o.itemId = s.id AND o.profileId = :profileId AND o.mediaType = 'SERIES' AND o.contextKey = :contextKey " +
            "WHERE s.categoryId = :categoryId), " +
            "slots AS (SELECT id, pos - (ROW_NUMBER() OVER (ORDER BY pos, id) - 1) AS slot, 0 AS grp, pos AS tie FROM base WHERE pos IS NOT NULL " +
            "UNION ALL SELECT id, ROW_NUMBER() OVER (ORDER BY CASE WHEN :alpha THEN nk END, mp, so, nm) - 1 AS slot, 1 AS grp, 0 AS tie FROM base WHERE pos IS NULL) " +
            "SELECT s.* FROM series s INNER JOIN slots sl ON sl.id = s.id ORDER BY sl.slot, sl.grp, sl.tie LIMIT :limit",
    )
    suspend fun snapshotByCategoryManual(categoryId: Long, profileId: Long, contextKey: String, alpha: Boolean, limit: Int): List<SeriesEntity>

    @Query(
        "SELECT s.* FROM series s " +
            "INNER JOIN favorites f ON f.itemId = s.id AND f.mediaType = 'SERIES' " +
            "LEFT JOIN content_order o ON o.itemId = s.id AND o.profileId = :profileId AND o.mediaType = 'SERIES' AND o.contextKey = :contextKey " +
            "WHERE f.profileId = :profileId AND s.sourceId IN (:sourceIds) " +
            "ORDER BY (CASE WHEN o.position IS NULL THEN 1 ELSE 0 END), o.position, f.addedAt DESC LIMIT :limit",
    )
    suspend fun snapshotFavoritesManual(profileId: Long, contextKey: String, sourceIds: List<Long>, limit: Int): List<SeriesEntity>

    // --- VOD grouping census + counts (v61) ---
    // One card per resolved identity (VodGrouping): titleKey + year, a year-less row
    // folding into the title's only year, an ambiguous year-less row (two or more
    // distinct years) counting as its own card, year-less duplicates of a title with
    // no year at all counting once. The census subquery is the scope's own — the same
    // scope the grid list shows — so count and grid agree folder by folder.
    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(s.titleKey) >= 2 AND COALESCE(s.year, s.parsedYear) IS NOT NULL THEN " +
            "s.titleKey || '|' || COALESCE(s.year, s.parsedYear) WHEN length(s.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "s.titleKey || '|' || c.soleYear WHEN length(s.titleKey) >= 2 AND c.yearCount IS NULL THEN s.titleKey || '|' " +
            "ELSE 'row|' || s.id END) FROM series s LEFT JOIN (SELECT titleKey, COUNT(DISTINCT COALESCE(year, " +
            "parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM series WHERE categoryId = " +
            ":categoryId GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 " +
            "AND yearCount >= 1) c ON c.titleKey = s.titleKey WHERE s.categoryId = :categoryId",
    )
    fun countByCategory(categoryId: Long): Flow<Int>

    /** [countByCategory] for every category of [sourceIds] at once — the counts beside each category. */
    @Query(
        "SELECT s.categoryId AS categoryId, COUNT(DISTINCT CASE WHEN length(s.titleKey) >= 2 AND COALESCE(s.year, " +
            "s.parsedYear) IS NOT NULL THEN s.titleKey || '|' || COALESCE(s.year, s.parsedYear) WHEN length(s.titleKey) " +
            ">= 2 AND c.yearCount = 1 THEN s.titleKey || '|' || c.soleYear WHEN length(s.titleKey) >= 2 AND c.yearCount " +
            "IS NULL THEN s.titleKey || '|' ELSE 'row|' || s.id END) AS itemCount FROM series s LEFT JOIN (SELECT " +
            "categoryId, titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, " +
            "parsedYear)) AS soleYear FROM series WHERE sourceId IN (:sourceIds) AND categoryId IS NOT NULL GROUP BY " +
            "categoryId, titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND " +
            "yearCount >= 1) c ON c.categoryId = s.categoryId AND c.titleKey = s.titleKey WHERE s.sourceId IN " +
            "(:sourceIds) AND s.categoryId IS NOT NULL GROUP BY s.categoryId",
    )
    fun observeCountsByCategory(sourceIds: List<Long>): Flow<List<CategoryItemCount>>

    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(s.titleKey) >= 2 AND COALESCE(s.year, s.parsedYear) IS NOT NULL THEN " +
            "s.titleKey || '|' || COALESCE(s.year, s.parsedYear) WHEN length(s.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "s.titleKey || '|' || c.soleYear WHEN length(s.titleKey) >= 2 AND c.yearCount IS NULL THEN s.titleKey || '|' " +
            "ELSE 'row|' || s.id END) FROM series s LEFT JOIN (SELECT titleKey, COUNT(DISTINCT COALESCE(year, " +
            "parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM series WHERE sourceId IN " +
            "(:sourceIds) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > " +
            "0 AND yearCount >= 1) c ON c.titleKey = s.titleKey WHERE s.sourceId IN (:sourceIds)",
    )
    fun countAll(sourceIds: List<Long>): Flow<Int>

    /** "All" count with hidden categories excluded (matches the filtered ALL list). */
    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(s.titleKey) >= 2 AND COALESCE(s.year, s.parsedYear) IS NOT NULL THEN " +
            "s.titleKey || '|' || COALESCE(s.year, s.parsedYear) WHEN length(s.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "s.titleKey || '|' || c.soleYear WHEN length(s.titleKey) >= 2 AND c.yearCount IS NULL THEN s.titleKey || '|' " +
            "ELSE 'row|' || s.id END) FROM series s LEFT JOIN (SELECT titleKey, COUNT(DISTINCT COALESCE(year, " +
            "parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM series WHERE sourceId IN " +
            "(:sourceIds) AND (categoryId IS NULL OR categoryId NOT IN (:excludedCategoryIds)) GROUP BY titleKey HAVING " +
            "SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND yearCount >= 1) c ON c.titleKey " +
            "= s.titleKey WHERE s.sourceId IN (:sourceIds) AND (s.categoryId IS NULL OR s.categoryId NOT IN " +
            "(:excludedCategoryIds))",
    )
    fun countAllExcluding(sourceIds: List<Long>, excludedCategoryIds: List<Long>): Flow<Int>

    @Query("SELECT COUNT(*) FROM series WHERE sourceId = :sourceId")
    suspend fun countForSourceOnce(sourceId: Long): Int

    @Query("SELECT * FROM series WHERE sourceId = :sourceId AND titleSignature = '' LIMIT :limit")
    suspend fun trendingMetadataBackfill(sourceId: Long, limit: Int): List<SeriesEntity>

    @Query("SELECT COUNT(*) FROM series WHERE sourceId = :sourceId AND titleSignature = ''")
    suspend fun trendingMetadataBackfillCount(sourceId: Long): Int

    @Query(
        "SELECT id, sourceId, categoryId, name, year, remoteId, sortOrder, canonicalTitle, " +
            "titleSignature, parsedYear, providerLanguage, qualityRank, advertisedCapabilities FROM series " +
            "WHERE sourceId = :sourceId AND titleSignature IN (:titleSignatures) " +
            "ORDER BY sortOrder ASC, name ASC, id ASC",
    )
    suspend fun trendingExact(sourceId: Long, titleSignatures: List<String>): List<TrendingCatalogRow>

    @Query(
        "SELECT id, sourceId, categoryId, name, year, remoteId, sortOrder, canonicalTitle, " +
            "titleSignature, parsedYear, providerLanguage, qualityRank, advertisedCapabilities FROM series " +
            "WHERE sourceId = :sourceId AND id IN " +
            "(SELECT rowid FROM series_fts WHERE series_fts MATCH :ftsQuery) " +
            "ORDER BY sortOrder ASC, name ASC, id ASC LIMIT :limit",
    )
    suspend fun trendingFts(sourceId: Long, ftsQuery: String, limit: Int): List<TrendingCatalogRow>

    @Query(
        "SELECT * FROM series WHERE sourceId IN (:sourceIds) " +
            "AND id IN (SELECT rowid FROM series_fts WHERE series_fts MATCH :query) ORDER BY nameKey ASC, name ASC",
    )
    fun search(query: String, sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    // --- Inline folder-scoped search (substring) ---
    @Query("SELECT * FROM series WHERE sourceId IN (:sourceIds) AND nameKey LIKE '%' || :key || '%' ORDER BY nameKey ASC, name ASC")
    fun searchAll(key: String, sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    @Query("SELECT * FROM series WHERE categoryId = :categoryId AND nameKey LIKE '%' || :key || '%' ORDER BY sortOrder ASC, name ASC")
    fun searchInCategory(key: String, categoryId: Long): PagingSource<Int, SeriesEntity>

    /** Bounded list for global search (across all of a profile's sources). */
    @Query("SELECT * FROM series WHERE sourceId IN (:sourceIds) AND nameKey LIKE '%' || :key || '%' ORDER BY nameKey ASC, name ASC LIMIT :limit")
    suspend fun searchList(key: String, sourceIds: List<Long>, limit: Int): List<SeriesEntity>

    /** FTS-backed bounded list for global as-you-type search (see MovieDao.searchListFts). */
    @Query(
        "SELECT * FROM series WHERE sourceId IN (:sourceIds) " +
            "AND id IN (SELECT rowid FROM series_fts WHERE series_fts MATCH :ftsQuery) ORDER BY nameKey ASC, name ASC LIMIT :limit",
    )
    suspend fun searchListFts(ftsQuery: String, sourceIds: List<Long>, limit: Int): List<SeriesEntity>

    @Query(
        "SELECT s.* FROM series s INNER JOIN favorites f ON f.itemId = s.id AND f.mediaType = 'SERIES' " +
            "WHERE f.profileId = :profileId AND s.sourceId IN (:sourceIds) AND s.nameKey LIKE '%' || :key || '%' ORDER BY f.addedAt DESC",
    )
    fun searchFavorites(key: String, profileId: Long, sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    @Query(
        "SELECT s.* FROM series s " +
            "INNER JOIN favorites f ON f.itemId = s.id AND f.mediaType = 'SERIES' " +
            "WHERE f.profileId = :profileId ORDER BY f.addedAt DESC",
    )
    fun pagingFavorites(profileId: Long): PagingSource<Int, SeriesEntity>

    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(s.titleKey) >= 2 AND COALESCE(s.year, s.parsedYear) IS NOT NULL THEN " +
            "s.titleKey || '|' || COALESCE(s.year, s.parsedYear) WHEN length(s.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "s.titleKey || '|' || c.soleYear WHEN length(s.titleKey) >= 2 AND c.yearCount IS NULL THEN s.titleKey || '|' " +
            "ELSE 'row|' || s.id END) FROM favorites f INNER JOIN series s ON s.id = f.itemId LEFT JOIN (SELECT titleKey, " +
            "COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM " +
            "series INNER JOIN favorites f2 ON f2.itemId = series.id AND f2.mediaType = 'SERIES' WHERE f2.profileId = :profileId " +
            "AND sourceId IN (:sourceIds) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN " +
            "1 ELSE 0 END) > 0 AND yearCount >= 1) c ON c.titleKey = s.titleKey WHERE f.profileId = :profileId AND " +
            "f.mediaType = 'SERIES' AND s.sourceId IN (:sourceIds)",
    )
    fun countFavorites(profileId: Long, sourceIds: List<Long>): Flow<Int>

    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(s.titleKey) >= 2 AND COALESCE(s.year, s.parsedYear) IS NOT NULL THEN " +
            "s.titleKey || '|' || COALESCE(s.year, s.parsedYear) WHEN length(s.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "s.titleKey || '|' || c.soleYear WHEN length(s.titleKey) >= 2 AND c.yearCount IS NULL THEN s.titleKey || '|' " +
            "ELSE 'row|' || s.id END) FROM watch_history h INNER JOIN series s ON s.id = h.itemId LEFT JOIN (SELECT " +
            "titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS " +
            "soleYear FROM series INNER JOIN watch_history h2 ON h2.itemId = series.id AND h2.mediaType = 'SERIES' WHERE " +
            "h2.profileId = :profileId AND sourceId IN (:sourceIds) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, " +
            "parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND yearCount >= 1) c ON c.titleKey = s.titleKey WHERE " +
            "h.profileId = :profileId AND h.mediaType = 'SERIES' AND s.sourceId IN (:sourceIds)",
    )
    fun countHistory(profileId: Long, sourceIds: List<Long>): Flow<Int>

    /** [countFavorites] without the titles filed under [excluded] (locked categories). */
    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(s.titleKey) >= 2 AND COALESCE(s.year, s.parsedYear) IS NOT NULL THEN " +
            "s.titleKey || '|' || COALESCE(s.year, s.parsedYear) WHEN length(s.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "s.titleKey || '|' || c.soleYear WHEN length(s.titleKey) >= 2 AND c.yearCount IS NULL THEN s.titleKey || '|' " +
            "ELSE 'row|' || s.id END) FROM favorites f INNER JOIN series s ON s.id = f.itemId LEFT JOIN (SELECT titleKey, " +
            "COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM " +
            "series INNER JOIN favorites f2 ON f2.itemId = series.id AND f2.mediaType = 'SERIES' WHERE f2.profileId = :profileId " +
            "AND sourceId IN (:sourceIds) AND (categoryId IS NULL OR categoryId NOT IN (:excluded)) GROUP BY titleKey " +
            "HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND yearCount >= 1) c ON " +
            "c.titleKey = s.titleKey WHERE f.profileId = :profileId AND f.mediaType = 'SERIES' AND s.sourceId IN " +
            "(:sourceIds) AND (s.categoryId IS NULL OR s.categoryId NOT IN (:excluded))",
    )
    fun countFavoritesExcluding(profileId: Long, sourceIds: List<Long>, excluded: List<Long>): Flow<Int>

    /** [countHistory] without the titles filed under [excluded] (locked categories). */
    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(s.titleKey) >= 2 AND COALESCE(s.year, s.parsedYear) IS NOT NULL THEN " +
            "s.titleKey || '|' || COALESCE(s.year, s.parsedYear) WHEN length(s.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "s.titleKey || '|' || c.soleYear WHEN length(s.titleKey) >= 2 AND c.yearCount IS NULL THEN s.titleKey || '|' " +
            "ELSE 'row|' || s.id END) FROM watch_history h INNER JOIN series s ON s.id = h.itemId LEFT JOIN (SELECT " +
            "titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS " +
            "soleYear FROM series INNER JOIN watch_history h2 ON h2.itemId = series.id AND h2.mediaType = 'SERIES' WHERE " +
            "h2.profileId = :profileId AND sourceId IN (:sourceIds) AND (categoryId IS NULL OR categoryId NOT IN " +
            "(:excluded)) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > " +
            "0 AND yearCount >= 1) c ON c.titleKey = s.titleKey WHERE h.profileId = :profileId AND h.mediaType = 'SERIES' " +
            "AND s.sourceId IN (:sourceIds) AND (s.categoryId IS NULL OR s.categoryId NOT IN (:excluded))",
    )
    fun countHistoryExcluding(profileId: Long, sourceIds: List<Long>, excluded: List<Long>): Flow<Int>

    @Query(
        "SELECT s.* FROM series s INNER JOIN watch_history h ON h.itemId = s.id AND h.mediaType = 'SERIES' " +
            "WHERE h.profileId = :profileId AND s.sourceId IN (:sourceIds) ORDER BY h.watchedAt DESC",
    )
    fun pagingHistory(profileId: Long, sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    @Query(
        "SELECT s.* FROM series s INNER JOIN watch_history h ON h.itemId = s.id AND h.mediaType = 'SERIES' " +
            "WHERE h.profileId = :profileId AND s.sourceId IN (:sourceIds) AND s.nameKey LIKE '%' || :key || '%' ORDER BY h.watchedAt DESC",
    )
    fun searchHistory(key: String, profileId: Long, sourceIds: List<Long>): PagingSource<Int, SeriesEntity>

    /** Search "Continue" chip: recently-watched series snapshot (one-shot). */
    @Query(
        "SELECT s.* FROM series s INNER JOIN watch_history h ON h.itemId = s.id AND h.mediaType = 'SERIES' " +
            "WHERE h.profileId = :profileId AND s.sourceId IN (:sourceIds) ORDER BY h.watchedAt DESC LIMIT :limit",
    )
    suspend fun recentlyWatchedSnapshot(profileId: Long, sourceIds: List<Long>, limit: Int): List<SeriesEntity>

    /** Search "Unwatched" chip: favourite series with no watch-history row (bounded by favourites). */
    @Query(
        "SELECT s.* FROM series s " +
            "INNER JOIN favorites f ON f.itemId = s.id AND f.mediaType = 'SERIES' AND f.profileId = :profileId " +
            "LEFT JOIN watch_history h ON h.itemId = s.id AND h.mediaType = 'SERIES' AND h.profileId = :profileId " +
            "WHERE s.sourceId IN (:sourceIds) AND h.itemId IS NULL ORDER BY f.addedAt DESC LIMIT :limit",
    )
    suspend fun unwatchedFavorites(profileId: Long, sourceIds: List<Long>, limit: Int): List<SeriesEntity>

    // --- Seasons ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSeasons(seasons: List<SeasonEntity>)

    @Update
    suspend fun updateSeasons(seasons: List<SeasonEntity>)

    @Query("SELECT * FROM seasons WHERE seriesId = :seriesId ORDER BY seasonNumber ASC")
    fun seasons(seriesId: Long): Flow<List<SeasonEntity>>

    // --- Episodes ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEpisodes(episodes: List<EpisodeEntity>)

    @Query("SELECT * FROM episodes WHERE id = :id")
    suspend fun getEpisodeById(id: Long): EpisodeEntity?

    @Query("SELECT * FROM episodes WHERE seriesId = :seriesId ORDER BY seasonNumber ASC, episodeNumber ASC")
    fun episodesBySeries(seriesId: Long): Flow<List<EpisodeEntity>>

    /**
     * Episodes of a show and its grouping twins together, the opened show's rows
     * first so dedupeEpisodes keeps its episode ids (progress/history stay pinned)
     * and folds the twins' copies in as reserve sources.
     */
    @Query(
        "SELECT * FROM episodes WHERE seriesId IN (:seriesIds) " +
            "ORDER BY CASE WHEN seriesId = :firstSeriesId THEN 0 ELSE 1 END, seasonNumber ASC, episodeNumber ASC, id ASC",
    )
    fun episodesBySeriesIds(firstSeriesId: Long, seriesIds: List<Long>): Flow<List<EpisodeEntity>>

    @Query("SELECT COUNT(*) FROM episodes WHERE seriesId = :seriesId")
    suspend fun episodeCount(seriesId: Long): Int

    /** Provider seasons OwnTV has actually stored; specials (season 0) are not advertised as a season. */
    @Query("SELECT COUNT(DISTINCT seasonNumber) FROM episodes WHERE seriesId = :seriesId AND seasonNumber > 0")
    suspend fun storedSeasonCount(seriesId: Long): Int

    @Query(
        "SELECT seriesId, COUNT(DISTINCT seasonNumber) AS seasonCount FROM episodes " +
            "WHERE seriesId IN (:seriesIds) AND seasonNumber > 0 GROUP BY seriesId",
    )
    suspend fun storedSeasonCounts(seriesIds: List<Long>): List<SeriesSeasonCountRow>

    @Query(
        "SELECT seriesId, COUNT(*) AS seasonCount FROM episodes " +
            "WHERE seriesId IN (:seriesIds) GROUP BY seriesId",
    )
    suspend fun storedEpisodeCounts(seriesIds: List<Long>): List<SeriesSeasonCountRow>

    @Query("DELETE FROM episodes WHERE seriesId = :seriesId")
    suspend fun deleteEpisodes(seriesId: Long)

    // --- Episode refresh ---
    // The refresh path must preserve episode row ids: watch history, resume positions and
    // next-episode autoplay all key on them, so a delete-then-reinsert would silently detach the
    // user's progress on every refresh. Hence read/update/insert/delete-the-gone rather than
    // deleteEpisodes + upsertEpisodes.

    @Query("SELECT * FROM episodes WHERE seriesId = :seriesId ORDER BY seasonNumber ASC, episodeNumber ASC")
    suspend fun episodesBySeriesOnce(seriesId: Long): List<EpisodeEntity>

    @Update
    suspend fun updateEpisodes(episodes: List<EpisodeEntity>)

    @Query("DELETE FROM episodes WHERE id IN (:ids)")
    suspend fun deleteEpisodesByIds(ids: List<Long>)

    /** Stamps a show's episode cache as freshly loaded (epoch ms). */
    @Query("UPDATE series SET episodesSyncedAt = :at WHERE id = :seriesId")
    suspend fun markEpisodesSynced(seriesId: Long, at: Long)

    /**
     * Invalidates every episode cache belonging to a source, so the next open of any of its shows
     * re-fetches. Called after a successful sync: "just resync" is what a user does when episodes
     * look stale, and once that did nothing at all for episodes.
     *
     * The `!= 0` keeps this proportional to the shows actually opened rather than to the catalog:
     * a 46k-series source where the user has opened twelve shows writes twelve rows. It also makes
     * the call a genuine no-op for M3U, whose shows are never stamped.
     */
    @Query("UPDATE series SET episodesSyncedAt = 0 WHERE sourceId = :sourceId AND episodesSyncedAt != 0")
    suspend fun invalidateEpisodeCaches(sourceId: Long)

    @Query("DELETE FROM seasons WHERE seriesId = :seriesId")
    suspend fun deleteSeasons(seriesId: Long)

    @Query("DELETE FROM seasons WHERE id IN (:ids)")
    suspend fun deleteSeasonsByIds(ids: List<Long>)

    /** One-time cleanup of pre-stable-key M3U rows (remoteId was always NULL under clear-then-insert). */
    @Query("DELETE FROM series WHERE sourceId = :sourceId AND remoteId IS NULL")
    suspend fun deleteNullRemoteIds(sourceId: Long)
}
