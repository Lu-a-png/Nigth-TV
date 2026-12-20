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
import tv.own.owntv.core.database.entity.MovieEntity
import tv.own.owntv.core.database.entity.nameKeyOf

/** One category's current item count for a source (re-sync delta check). */
data class CategoryItemCount(val categoryId: Long, val itemCount: Int)

@Dao
interface MovieDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAllNormalized(movies: List<MovieEntity>)

    suspend fun upsertAll(movies: List<MovieEntity>) =
        upsertAllNormalized(movies.map(MovieEntity::withProviderCatalogMetadata))

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllNormalized(movies: List<MovieEntity>)

    suspend fun insertAll(movies: List<MovieEntity>) =
        insertAllNormalized(movies.map(MovieEntity::withProviderCatalogMetadata))

    @Update
    suspend fun updateAllNormalized(movies: List<MovieEntity>)

    suspend fun updateAll(movies: List<MovieEntity>) =
        updateAllNormalized(movies.map(MovieEntity::withProviderCatalogMetadata))

    @Query("DELETE FROM movies WHERE sourceId = :sourceId")
    suspend fun clearSource(sourceId: Long)

    @Query("SELECT * FROM movies WHERE id = :id")
    suspend fun getById(id: Long): MovieEntity?

    @Query("SELECT * FROM movies WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<MovieEntity>

    // --- Stable-key lookups (Backup & Restore resolution: content ids change on re-sync) ---
    @Query("SELECT * FROM movies WHERE sourceId = :sourceId AND remoteId = :remoteId LIMIT 1")
    suspend fun findByRemote(sourceId: Long, remoteId: String): MovieEntity?

    @Query("SELECT * FROM movies WHERE sourceId = :sourceId AND remoteId IN (:remoteIds)")
    suspend fun findByRemoteIds(sourceId: Long, remoteIds: List<String>): List<MovieEntity>

    @Query("SELECT remoteId FROM movies WHERE sourceId = :sourceId AND remoteId IS NOT NULL")
    suspend fun remoteIdsForSource(sourceId: Long): List<String>

    @Query("SELECT remoteId, id, contentHash, sortOrder FROM movies WHERE sourceId = :sourceId AND remoteId IS NOT NULL")
    suspend fun contentHashesForSource(sourceId: Long): List<ContentHashProjection>

    /**
     * Write only the position of a row whose content did not change.
     *
     * The whole point is what it does *not* touch. Room's `@Update` writes every column and, on
     * this table's insert path, re-derives the provider-catalogue metadata from the title — all for
     * a row that is byte-identical and has merely slid down the list because the provider removed
     * something above it. One measured resync had 1,397 real changes producing 255,775 of those.
     */
    @Query("UPDATE movies SET sortOrder = :sortOrder WHERE id = :id")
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
    @Query("UPDATE movies SET sortOrder = sortOrder + :delta WHERE sourceId = :sourceId AND sortOrder BETWEEN :fromSortOrder AND :toSortOrder")
    suspend fun shiftSortOrders(sourceId: Long, fromSortOrder: Int, toSortOrder: Int, delta: Int)

    /** Takes [PARKED_SORT_ORDER] off the rows [applyPositionRanges] parked. */
    @Query("UPDATE movies SET sortOrder = sortOrder - :parked WHERE sourceId = :sourceId AND sortOrder >= :parked / 2")
    suspend fun unparkSortOrders(sourceId: Long, parked: Int = PARKED_SORT_ORDER)

    /** Every range parks its rows (see [PARKED_SORT_ORDER]), so no range shifts a row twice. */
    @Transaction
    suspend fun applyPositionRanges(sourceId: Long, froms: List<Int>, tos: List<Int>, deltas: List<Int>) {
        for (i in froms.indices) shiftSortOrders(sourceId, froms[i], tos[i], deltas[i] + PARKED_SORT_ORDER)
        unparkSortOrders(sourceId)
    }


    @Query("DELETE FROM movies WHERE sourceId = :sourceId AND remoteId IN (:remoteIds)")
    suspend fun deleteByRemoteIds(sourceId: Long, remoteIds: List<String>)

    /** One-time cleanup of pre-stable-key M3U rows (remoteId was always NULL under clear-then-insert). */
    @Query("DELETE FROM movies WHERE sourceId = :sourceId AND remoteId IS NULL")
    suspend fun deleteNullRemoteIds(sourceId: Long)

    // --- Re-sync delta check (Stalker paged catalogs): skip categories whose item count is unchanged ---
    @Query("SELECT categoryId, COUNT(*) AS itemCount FROM movies WHERE sourceId = :sourceId AND categoryId IS NOT NULL GROUP BY categoryId")
    suspend fun countsByCategoryOnce(sourceId: Long): List<CategoryItemCount>

    @Query("SELECT remoteId FROM movies WHERE sourceId = :sourceId AND categoryId = :categoryId AND remoteId IS NOT NULL")
    suspend fun remoteIdsForCategory(sourceId: Long, categoryId: Long): List<String>

    /** Prune scope for the per-category sync fallback: rows in the categories that were fetched
     *  successfully. Rows with no category are never returned by a per-category request, so they
     *  must stay out of scope or a fallback pass would delete them all. */
    @Query("SELECT remoteId FROM movies WHERE sourceId = :sourceId AND categoryId IN (:categoryIds) AND remoteId IS NOT NULL")
    suspend fun remoteIdsInCategories(sourceId: Long, categoryIds: List<Long>): List<String>

    /** Exact name, read through the `(sourceId, nameKey)` index. */
    suspend fun findByName(sourceId: Long, name: String): MovieEntity? = findByNameByKey(sourceId, nameKeyOf(name), name)

    @Query("SELECT * FROM movies WHERE sourceId = :sourceId AND nameKey = :key AND name = :name LIMIT 1")
    suspend fun findByNameByKey(sourceId: Long, key: String, name: String): MovieEntity?

    // --- Reserve-source merge (v59): user data pinned to a duplicate row ---
    // A previous sync wrote reserve sources as their own rows (remoteId
    // `name\u0001group\u0001#n`); the merge keeps only the representative
    // (`name\u0001group`) and prunes the rest. Before that prune, favorites,
    // history and progress pointing at a duplicate move to the representative
    // so nothing the user saved is lost. UPDATE OR IGNORE + delete of the
    // leftovers: when both rows were favorited, the representative's wins.
    /** Duplicate reserve rows of a source (remoteId `...#n`), for the merge
     *  remap — the caller filters to rows this sync did NOT see again, so a
     *  legitimate homonym that is still listed keeps its own user data. */
    @Query("SELECT * FROM movies WHERE sourceId = :sourceId AND instr(remoteId, char(1) || '#') > 0")
    suspend fun duplicateRows(sourceId: Long): List<MovieEntity>

    @Query(
        "UPDATE OR IGNORE favorites SET itemId = (" +
            "SELECT rep.id FROM movies dup JOIN movies rep " +
            "ON rep.sourceId = dup.sourceId AND rep.remoteId = substr(dup.remoteId, 1, instr(dup.remoteId, char(1) || '#') - 1) " +
            "WHERE dup.id = favorites.itemId) " +
            "WHERE mediaType = 'MOVIE' AND itemId IN (" +
            "SELECT dup.id FROM movies dup JOIN movies rep " +
            "ON rep.sourceId = dup.sourceId AND rep.remoteId = substr(dup.remoteId, 1, instr(dup.remoteId, char(1) || '#') - 1) " +
            "WHERE dup.id IN (:ids))",
    )
    suspend fun remapFavoriteDuplicates(ids: List<Long>)

    @Query(
        "DELETE FROM favorites WHERE mediaType = 'MOVIE' AND itemId IN (" +
            "SELECT dup.id FROM movies dup JOIN movies rep " +
            "ON rep.sourceId = dup.sourceId AND rep.remoteId = substr(dup.remoteId, 1, instr(dup.remoteId, char(1) || '#') - 1) " +
            "WHERE dup.id IN (:ids))",
    )
    suspend fun deleteFavoriteDuplicates(ids: List<Long>)

    @Query(
        "UPDATE OR IGNORE watch_history SET itemId = (" +
            "SELECT rep.id FROM movies dup JOIN movies rep " +
            "ON rep.sourceId = dup.sourceId AND rep.remoteId = substr(dup.remoteId, 1, instr(dup.remoteId, char(1) || '#') - 1) " +
            "WHERE dup.id = watch_history.itemId) " +
            "WHERE mediaType = 'MOVIE' AND itemId IN (" +
            "SELECT dup.id FROM movies dup JOIN movies rep " +
            "ON rep.sourceId = dup.sourceId AND rep.remoteId = substr(dup.remoteId, 1, instr(dup.remoteId, char(1) || '#') - 1) " +
            "WHERE dup.id IN (:ids))",
    )
    suspend fun remapHistoryDuplicates(ids: List<Long>)

    @Query(
        "DELETE FROM watch_history WHERE mediaType = 'MOVIE' AND itemId IN (" +
            "SELECT dup.id FROM movies dup JOIN movies rep " +
            "ON rep.sourceId = dup.sourceId AND rep.remoteId = substr(dup.remoteId, 1, instr(dup.remoteId, char(1) || '#') - 1) " +
            "WHERE dup.id IN (:ids))",
    )
    suspend fun deleteHistoryDuplicates(ids: List<Long>)

    @Query(
        "UPDATE OR IGNORE playback_progress SET itemId = (" +
            "SELECT rep.id FROM movies dup JOIN movies rep " +
            "ON rep.sourceId = dup.sourceId AND rep.remoteId = substr(dup.remoteId, 1, instr(dup.remoteId, char(1) || '#') - 1) " +
            "WHERE dup.id = playback_progress.itemId) " +
            "WHERE mediaType = 'MOVIE' AND itemId IN (" +
            "SELECT dup.id FROM movies dup JOIN movies rep " +
            "ON rep.sourceId = dup.sourceId AND rep.remoteId = substr(dup.remoteId, 1, instr(dup.remoteId, char(1) || '#') - 1) " +
            "WHERE dup.id IN (:ids))",
    )
    suspend fun remapProgressDuplicates(ids: List<Long>)

    @Query(
        "DELETE FROM playback_progress WHERE mediaType = 'MOVIE' AND itemId IN (" +
            "SELECT dup.id FROM movies dup JOIN movies rep " +
            "ON rep.sourceId = dup.sourceId AND rep.remoteId = substr(dup.remoteId, 1, instr(dup.remoteId, char(1) || '#') - 1) " +
            "WHERE dup.id IN (:ids))",
    )
    suspend fun deleteProgressDuplicates(ids: List<Long>)

    /**
     * Twins of a film by grouping identity (titleKey): rows of the same normalized
     * title carrying [year] — plus the year-less rows when [includeYearless], which
     * the caller sets only when the title's census holds exactly one distinct year
     * (or none), so an ambiguous year-less row never becomes a remake's reserve.
     * Year rows first, poster rows before poster-less, then playlist order.
     */
    @Query(
        "SELECT * FROM movies WHERE sourceId IN (:sourceIds) AND titleKey = :titleKey AND id != :excludeId " +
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
    ): List<MovieEntity>

    /**
     * Every row sharing the normalized title signature — the broader identity
     * trending uses, so "Pateta 2 (2000)" and "Pateta 2 - Dublado" twin where the
     * titleKey never matched and the reserve source was invisible to failover.
     * Returned unfiltered by year: the caller applies the grouping rule (a
     * different year never twins; a year-less row twins only when the signature
     * carries exactly one distinct year).
     */
    @Query(
        "SELECT * FROM movies WHERE sourceId IN (:sourceIds) AND titleSignature = :signature " +
            "AND id != :excludeId " +
            "ORDER BY COALESCE(year, parsedYear) IS NULL, posterUrl IS NULL, sourceId ASC, sortOrder ASC LIMIT 32",
    )
    suspend fun sameSignature(signature: String, sourceIds: List<Long>, excludeId: Long): List<MovieEntity>

    /**
     * The grouping census of one browse scope (see VodGrouping): titles carrying both
     * a year-less row and at least one year, with how many distinct years they carry.
     * [categoryId] scopes to one folder (null = every folder of [sourceIds]);
     * [queryKey] is the inline search text already folded with nameKeyOf ("" = no
     * search); [excludedCategoryIds] are the hidden/locked folders the list filters
     * out, so a year twin the user cannot see never swallows the year-less card.
     */
    @Query(
        "SELECT titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM movies WHERE sourceId IN (:sourceIds) " +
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
        "SELECT titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM movies INNER JOIN favorites f ON f.itemId = movies.id AND f.mediaType = 'MOVIE' " +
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
        "SELECT titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM movies INNER JOIN watch_history h ON h.itemId = movies.id AND h.mediaType = 'MOVIE' " +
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
            "MAX(COALESCE(year, parsedYear)) AS soleYear FROM movies " +
            "WHERE sourceId IN (:sourceIds) AND titleKey = :titleKey",
    )
    suspend fun titleCensusFor(sourceIds: List<Long>, titleKey: String): tv.own.owntv.core.content.TitleCensusRow

    @Query("SELECT * FROM movies WHERE categoryId = :categoryId ORDER BY sortOrder ASC, name ASC")
    fun pagingByCategory(categoryId: Long): PagingSource<Int, MovieEntity>

    @Query("SELECT * FROM movies WHERE categoryId = :categoryId ORDER BY nameKey ASC, name ASC")
    fun pagingByCategoryAlpha(categoryId: Long): PagingSource<Int, MovieEntity>

    @Query("SELECT * FROM movies WHERE sourceId IN (:sourceIds) ORDER BY nameKey ASC, name ASC")
    fun pagingAll(sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    // --- Collections (v62, Night1 `colecao:`): newline-wrapped names, exact instr match,
    // franchise order = year first (unknown years last), then title. ---
    @Query(
        "SELECT * FROM movies WHERE sourceId IN (:sourceIds) AND collections IS NOT NULL " +
            "AND instr(collections, :pattern) > 0 " +
            "ORDER BY COALESCE(year, parsedYear) IS NULL, COALESCE(year, parsedYear) ASC, nameKey ASC, name ASC",
    )
    fun pagingByCollection(sourceIds: List<Long>, pattern: String): PagingSource<Int, MovieEntity>

    @Query(
        "SELECT * FROM movies WHERE sourceId IN (:sourceIds) AND collections IS NOT NULL " +
            "AND instr(collections, :pattern) > 0 AND nameKey LIKE '%' || :key || '%' " +
            "ORDER BY COALESCE(year, parsedYear) IS NULL, COALESCE(year, parsedYear) ASC, nameKey ASC, name ASC",
    )
    fun searchInCollection(key: String, sourceIds: List<Long>, pattern: String): PagingSource<Int, MovieEntity>

    @Query(
        "SELECT COUNT(*) FROM movies WHERE sourceId IN (:sourceIds) AND collections IS NOT NULL " +
            "AND instr(collections, :pattern) > 0",
    )
    fun countByCollection(sourceIds: List<Long>, pattern: String): Flow<Int>

    /** Every stored collections value in scope — the rail decodes the distinct names. */
    @Query("SELECT collections FROM movies WHERE sourceId IN (:sourceIds) AND collections IS NOT NULL")
    fun observeCollectionValues(sourceIds: List<Long>): Flow<List<String>>

    @Query("SELECT * FROM movies WHERE sourceId IN (:sourceIds) ORDER BY sourceId ASC, sortOrder ASC, name ASC")
    fun pagingAllOriginal(sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    // Highest provider rating first; unrated (NULL) sink to the bottom (SQLite sorts NULL last in DESC).
    // Index-served by (sourceId, rating, name) / (categoryId, rating, name) — see MIGRATION_10_11.
    @Query("SELECT * FROM movies WHERE sourceId IN (:sourceIds) ORDER BY rating DESC, name ASC")
    fun pagingAllRating(sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    @Query("SELECT * FROM movies WHERE categoryId = :categoryId ORDER BY rating DESC, name ASC")
    fun pagingByCategoryRating(categoryId: Long): PagingSource<Int, MovieEntity>

    // Date added / last modification (newest first). NULLs sort lowest in SQLite, so unknown
    // dates land last and fall through to sortOrder DESC (reverse playlist order).
    @Query("SELECT * FROM movies WHERE sourceId IN (:sourceIds) ORDER BY addedAt DESC, sortOrder DESC, id DESC")
    fun pagingAllDateAdded(sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    /** Newest titles first for Home's recent rows: release year, then when the list added it. */
    @Query(
        "SELECT * FROM movies WHERE sourceId IN (:sourceIds) AND COALESCE(year, parsedYear) IS NOT NULL " +
            "ORDER BY COALESCE(year, parsedYear) DESC, addedAt DESC, sortOrder DESC, id DESC LIMIT :limit",
    )
    suspend fun snapshotRecent(sourceIds: List<Long>, limit: Int): List<MovieEntity>

    @Query("SELECT * FROM movies WHERE categoryId = :categoryId ORDER BY addedAt DESC, sortOrder DESC, id DESC")
    fun pagingByCategoryDateAdded(categoryId: Long): PagingSource<Int, MovieEntity>

    @Query("SELECT * FROM movies WHERE sourceId IN (:sourceIds) AND nameKey LIKE '%' || :key || '%' ORDER BY addedAt DESC, sortOrder DESC, id DESC")
    fun searchAllDateAdded(key: String, sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    @Query("SELECT * FROM movies WHERE categoryId = :categoryId AND nameKey LIKE '%' || :key || '%' ORDER BY addedAt DESC, sortOrder DESC, id DESC")
    fun searchInCategoryDateAdded(key: String, categoryId: Long): PagingSource<Int, MovieEntity>

    // --- Manual order (Move) — see ChannelDao for the join shape. ---
    /** Moved rows keep their saved position; the rest follow [alpha] (A–Z) or the playlist order
     *  around them — the same rule as `placePinned` for categories. */
    @Query(
            "WITH base AS (SELECT m.id AS id, m.sortOrder AS so, m.name AS nm, m.nameKey AS nk, 0 AS mp, o.position AS pos " +
            "FROM movies m " +
            "LEFT JOIN content_order o ON o.itemId = m.id AND o.profileId = :profileId AND o.mediaType = 'MOVIE' AND o.contextKey = :contextKey " +
            "WHERE m.categoryId = :categoryId), " +
            "slots AS (SELECT id, pos - (ROW_NUMBER() OVER (ORDER BY pos, id) - 1) AS slot, 0 AS grp, pos AS tie FROM base WHERE pos IS NOT NULL " +
            "UNION ALL SELECT id, ROW_NUMBER() OVER (ORDER BY CASE WHEN :alpha THEN nk END, mp, so, nm) - 1 AS slot, 1 AS grp, 0 AS tie FROM base WHERE pos IS NULL) " +
            "SELECT m.* FROM movies m INNER JOIN slots sl ON sl.id = m.id ORDER BY sl.slot, sl.grp, sl.tie",
    )
    fun pagingByCategoryManual(categoryId: Long, profileId: Long, contextKey: String, alpha: Boolean): PagingSource<Int, MovieEntity>


    @Query(
        "SELECT m.* FROM movies m " +
            "INNER JOIN favorites f ON f.itemId = m.id AND f.mediaType = 'MOVIE' " +
            "LEFT JOIN content_order o ON o.itemId = m.id AND o.profileId = :profileId AND o.mediaType = 'MOVIE' AND o.contextKey = :contextKey " +
            "WHERE f.profileId = :profileId AND m.sourceId IN (:sourceIds) " +
            "ORDER BY (CASE WHEN o.position IS NULL THEN 1 ELSE 0 END), o.position, f.addedAt DESC",
    )
    fun pagingFavoritesManual(profileId: Long, contextKey: String, sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    /** Moved rows keep their saved position; the rest follow [alpha] (A–Z) or the playlist order
     *  around them — the same rule as `placePinned` for categories. */
    @Query(
            "WITH base AS (SELECT m.id AS id, m.sortOrder AS so, m.name AS nm, m.nameKey AS nk, 0 AS mp, o.position AS pos " +
            "FROM movies m " +
            "LEFT JOIN content_order o ON o.itemId = m.id AND o.profileId = :profileId AND o.mediaType = 'MOVIE' AND o.contextKey = :contextKey " +
            "WHERE m.categoryId = :categoryId), " +
            "slots AS (SELECT id, pos - (ROW_NUMBER() OVER (ORDER BY pos, id) - 1) AS slot, 0 AS grp, pos AS tie FROM base WHERE pos IS NOT NULL " +
            "UNION ALL SELECT id, ROW_NUMBER() OVER (ORDER BY CASE WHEN :alpha THEN nk END, mp, so, nm) - 1 AS slot, 1 AS grp, 0 AS tie FROM base WHERE pos IS NULL) " +
            "SELECT m.* FROM movies m INNER JOIN slots sl ON sl.id = m.id ORDER BY sl.slot, sl.grp, sl.tie LIMIT :limit",
    )
    suspend fun snapshotByCategoryManual(categoryId: Long, profileId: Long, contextKey: String, alpha: Boolean, limit: Int): List<MovieEntity>

    @Query(
        "SELECT m.* FROM movies m " +
            "INNER JOIN favorites f ON f.itemId = m.id AND f.mediaType = 'MOVIE' " +
            "LEFT JOIN content_order o ON o.itemId = m.id AND o.profileId = :profileId AND o.mediaType = 'MOVIE' AND o.contextKey = :contextKey " +
            "WHERE f.profileId = :profileId AND m.sourceId IN (:sourceIds) " +
            "ORDER BY (CASE WHEN o.position IS NULL THEN 1 ELSE 0 END), o.position, f.addedAt DESC LIMIT :limit",
    )
    suspend fun snapshotFavoritesManual(profileId: Long, contextKey: String, sourceIds: List<Long>, limit: Int): List<MovieEntity>

    // --- VOD grouping census + counts (v61) ---
    // One card per resolved identity (VodGrouping): titleKey + year, a year-less row
    // folding into the title's only year, an ambiguous year-less row (two or more
    // distinct years) counting as its own card, year-less duplicates of a title with
    // no year at all counting once. The census subquery is the scope's own — the same
    // scope the grid list shows — so count and grid agree folder by folder.
    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(m.titleKey) >= 2 AND COALESCE(m.year, m.parsedYear) IS NOT NULL THEN " +
            "m.titleKey || '|' || COALESCE(m.year, m.parsedYear) WHEN length(m.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "m.titleKey || '|' || c.soleYear WHEN length(m.titleKey) >= 2 AND c.yearCount IS NULL THEN m.titleKey || '|' " +
            "ELSE 'row|' || m.id END) FROM movies m LEFT JOIN (SELECT titleKey, COUNT(DISTINCT COALESCE(year, " +
            "parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM movies WHERE categoryId = " +
            ":categoryId GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 " +
            "AND yearCount >= 1) c ON c.titleKey = m.titleKey WHERE m.categoryId = :categoryId",
    )
    fun countByCategory(categoryId: Long): Flow<Int>

    /** [countByCategory] for every category of [sourceIds] at once — the counts beside each category. */
    @Query(
        "SELECT m.categoryId AS categoryId, COUNT(DISTINCT CASE WHEN length(m.titleKey) >= 2 AND COALESCE(m.year, " +
            "m.parsedYear) IS NOT NULL THEN m.titleKey || '|' || COALESCE(m.year, m.parsedYear) WHEN length(m.titleKey) " +
            ">= 2 AND c.yearCount = 1 THEN m.titleKey || '|' || c.soleYear WHEN length(m.titleKey) >= 2 AND c.yearCount " +
            "IS NULL THEN m.titleKey || '|' ELSE 'row|' || m.id END) AS itemCount FROM movies m LEFT JOIN (SELECT " +
            "categoryId, titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, " +
            "parsedYear)) AS soleYear FROM movies WHERE sourceId IN (:sourceIds) AND categoryId IS NOT NULL GROUP BY " +
            "categoryId, titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND " +
            "yearCount >= 1) c ON c.categoryId = m.categoryId AND c.titleKey = m.titleKey WHERE m.sourceId IN " +
            "(:sourceIds) AND m.categoryId IS NOT NULL GROUP BY m.categoryId",
    )
    fun observeCountsByCategory(sourceIds: List<Long>): Flow<List<CategoryItemCount>>

    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(m.titleKey) >= 2 AND COALESCE(m.year, m.parsedYear) IS NOT NULL THEN " +
            "m.titleKey || '|' || COALESCE(m.year, m.parsedYear) WHEN length(m.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "m.titleKey || '|' || c.soleYear WHEN length(m.titleKey) >= 2 AND c.yearCount IS NULL THEN m.titleKey || '|' " +
            "ELSE 'row|' || m.id END) FROM movies m LEFT JOIN (SELECT titleKey, COUNT(DISTINCT COALESCE(year, " +
            "parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM movies WHERE sourceId IN " +
            "(:sourceIds) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > " +
            "0 AND yearCount >= 1) c ON c.titleKey = m.titleKey WHERE m.sourceId IN (:sourceIds)",
    )
    fun countAll(sourceIds: List<Long>): Flow<Int>

    /** "All" count with hidden categories excluded (matches the filtered ALL list). */
    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(m.titleKey) >= 2 AND COALESCE(m.year, m.parsedYear) IS NOT NULL THEN " +
            "m.titleKey || '|' || COALESCE(m.year, m.parsedYear) WHEN length(m.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "m.titleKey || '|' || c.soleYear WHEN length(m.titleKey) >= 2 AND c.yearCount IS NULL THEN m.titleKey || '|' " +
            "ELSE 'row|' || m.id END) FROM movies m LEFT JOIN (SELECT titleKey, COUNT(DISTINCT COALESCE(year, " +
            "parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM movies WHERE sourceId IN " +
            "(:sourceIds) AND (categoryId IS NULL OR categoryId NOT IN (:excludedCategoryIds)) GROUP BY titleKey HAVING " +
            "SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND yearCount >= 1) c ON c.titleKey " +
            "= m.titleKey WHERE m.sourceId IN (:sourceIds) AND (m.categoryId IS NULL OR m.categoryId NOT IN " +
            "(:excludedCategoryIds))",
    )
    fun countAllExcluding(sourceIds: List<Long>, excludedCategoryIds: List<Long>): Flow<Int>

    @Query("SELECT COUNT(*) FROM movies WHERE sourceId = :sourceId")
    suspend fun countForSourceOnce(sourceId: Long): Int

    @Query("SELECT * FROM movies WHERE sourceId = :sourceId AND titleSignature = '' LIMIT :limit")
    suspend fun trendingMetadataBackfill(sourceId: Long, limit: Int): List<MovieEntity>

    @Query("SELECT COUNT(*) FROM movies WHERE sourceId = :sourceId AND titleSignature = ''")
    suspend fun trendingMetadataBackfillCount(sourceId: Long): Int

    @Query(
        "SELECT id, sourceId, categoryId, name, year, remoteId, sortOrder, canonicalTitle, " +
            "titleSignature, parsedYear, providerLanguage, qualityRank, advertisedCapabilities FROM movies " +
            "WHERE sourceId = :sourceId AND titleSignature IN (:titleSignatures) " +
            "ORDER BY sortOrder ASC, name ASC, id ASC",
    )
    suspend fun trendingExact(sourceId: Long, titleSignatures: List<String>): List<TrendingCatalogRow>

    @Query(
        "SELECT id, sourceId, categoryId, name, year, remoteId, sortOrder, canonicalTitle, " +
            "titleSignature, parsedYear, providerLanguage, qualityRank, advertisedCapabilities FROM movies " +
            "WHERE sourceId = :sourceId AND id IN " +
            "(SELECT rowid FROM movies_fts WHERE movies_fts MATCH :ftsQuery) " +
            "ORDER BY sortOrder ASC, name ASC, id ASC LIMIT :limit",
    )
    suspend fun trendingFts(sourceId: Long, ftsQuery: String, limit: Int): List<TrendingCatalogRow>

    @Query(
        "SELECT * FROM movies WHERE sourceId IN (:sourceIds) " +
            "AND id IN (SELECT rowid FROM movies_fts WHERE movies_fts MATCH :query) ORDER BY nameKey ASC, name ASC",
    )
    fun search(query: String, sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    // --- Inline folder-scoped search (substring) ---
    @Query("SELECT * FROM movies WHERE sourceId IN (:sourceIds) AND nameKey LIKE '%' || :key || '%' ORDER BY nameKey ASC, name ASC")
    fun searchAll(key: String, sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    @Query("SELECT * FROM movies WHERE categoryId = :categoryId AND nameKey LIKE '%' || :key || '%' ORDER BY sortOrder ASC, name ASC")
    fun searchInCategory(key: String, categoryId: Long): PagingSource<Int, MovieEntity>

    /** Bounded list for global search (across all of a profile's sources). */
    @Query("SELECT * FROM movies WHERE sourceId IN (:sourceIds) AND nameKey LIKE '%' || :key || '%' ORDER BY nameKey ASC, name ASC LIMIT :limit")
    suspend fun searchList(key: String, sourceIds: List<Long>, limit: Int): List<MovieEntity>

    /** FTS-backed bounded list for global as-you-type search: index-served prefix-token match instead
     *  of the leading-wildcard LIKE above, which scans all ~170k rows per keystroke. [ftsQuery] must be
     *  a sanitized FTS MATCH expression (see SearchViewModel.ftsQueryFor). */
    @Query(
        "SELECT * FROM movies WHERE sourceId IN (:sourceIds) " +
            "AND id IN (SELECT rowid FROM movies_fts WHERE movies_fts MATCH :ftsQuery) ORDER BY nameKey ASC, name ASC LIMIT :limit",
    )
    suspend fun searchListFts(ftsQuery: String, sourceIds: List<Long>, limit: Int): List<MovieEntity>

    @Query(
        "SELECT m.* FROM movies m INNER JOIN favorites f ON f.itemId = m.id AND f.mediaType = 'MOVIE' " +
            "WHERE f.profileId = :profileId AND m.sourceId IN (:sourceIds) AND m.nameKey LIKE '%' || :key || '%' ORDER BY f.addedAt DESC",
    )
    fun searchFavorites(key: String, profileId: Long, sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    @Query(
        "SELECT m.* FROM movies m INNER JOIN watch_history h ON h.itemId = m.id AND h.mediaType = 'MOVIE' " +
            "WHERE h.profileId = :profileId AND m.sourceId IN (:sourceIds) AND m.nameKey LIKE '%' || :key || '%' ORDER BY h.watchedAt DESC",
    )
    fun searchHistory(key: String, profileId: Long, sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    @Query(
        "SELECT m.* FROM movies m " +
            "INNER JOIN favorites f ON f.itemId = m.id AND f.mediaType = 'MOVIE' " +
            "WHERE f.profileId = :profileId ORDER BY f.addedAt DESC",
    )
    fun pagingFavorites(profileId: Long): PagingSource<Int, MovieEntity>

    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(m.titleKey) >= 2 AND COALESCE(m.year, m.parsedYear) IS NOT NULL THEN " +
            "m.titleKey || '|' || COALESCE(m.year, m.parsedYear) WHEN length(m.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "m.titleKey || '|' || c.soleYear WHEN length(m.titleKey) >= 2 AND c.yearCount IS NULL THEN m.titleKey || '|' " +
            "ELSE 'row|' || m.id END) FROM favorites f INNER JOIN movies m ON m.id = f.itemId LEFT JOIN (SELECT titleKey, " +
            "COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM " +
            "movies INNER JOIN favorites f2 ON f2.itemId = movies.id AND f2.mediaType = 'MOVIE' WHERE f2.profileId = :profileId " +
            "AND sourceId IN (:sourceIds) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN " +
            "1 ELSE 0 END) > 0 AND yearCount >= 1) c ON c.titleKey = m.titleKey WHERE f.profileId = :profileId AND " +
            "f.mediaType = 'MOVIE' AND m.sourceId IN (:sourceIds)",
    )
    fun countFavorites(profileId: Long, sourceIds: List<Long>): Flow<Int>

    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(m.titleKey) >= 2 AND COALESCE(m.year, m.parsedYear) IS NOT NULL THEN " +
            "m.titleKey || '|' || COALESCE(m.year, m.parsedYear) WHEN length(m.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "m.titleKey || '|' || c.soleYear WHEN length(m.titleKey) >= 2 AND c.yearCount IS NULL THEN m.titleKey || '|' " +
            "ELSE 'row|' || m.id END) FROM watch_history h INNER JOIN movies m ON m.id = h.itemId LEFT JOIN (SELECT " +
            "titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS " +
            "soleYear FROM movies INNER JOIN watch_history h2 ON h2.itemId = movies.id AND h2.mediaType = 'MOVIE' WHERE " +
            "h2.profileId = :profileId AND sourceId IN (:sourceIds) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, " +
            "parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND yearCount >= 1) c ON c.titleKey = m.titleKey WHERE " +
            "h.profileId = :profileId AND h.mediaType = 'MOVIE' AND m.sourceId IN (:sourceIds)",
    )
    fun countHistory(profileId: Long, sourceIds: List<Long>): Flow<Int>

    /** [countFavorites] without the titles filed under [excluded] (locked categories). */
    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(m.titleKey) >= 2 AND COALESCE(m.year, m.parsedYear) IS NOT NULL THEN " +
            "m.titleKey || '|' || COALESCE(m.year, m.parsedYear) WHEN length(m.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "m.titleKey || '|' || c.soleYear WHEN length(m.titleKey) >= 2 AND c.yearCount IS NULL THEN m.titleKey || '|' " +
            "ELSE 'row|' || m.id END) FROM favorites f INNER JOIN movies m ON m.id = f.itemId LEFT JOIN (SELECT titleKey, " +
            "COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS soleYear FROM " +
            "movies INNER JOIN favorites f2 ON f2.itemId = movies.id AND f2.mediaType = 'MOVIE' WHERE f2.profileId = :profileId " +
            "AND sourceId IN (:sourceIds) AND (categoryId IS NULL OR categoryId NOT IN (:excluded)) GROUP BY titleKey " +
            "HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > 0 AND yearCount >= 1) c ON " +
            "c.titleKey = m.titleKey WHERE f.profileId = :profileId AND f.mediaType = 'MOVIE' AND m.sourceId IN " +
            "(:sourceIds) AND (m.categoryId IS NULL OR m.categoryId NOT IN (:excluded))",
    )
    fun countFavoritesExcluding(profileId: Long, sourceIds: List<Long>, excluded: List<Long>): Flow<Int>

    /** [countHistory] without the titles filed under [excluded] (locked categories). */
    @Query(
        "SELECT COUNT(DISTINCT CASE WHEN length(m.titleKey) >= 2 AND COALESCE(m.year, m.parsedYear) IS NOT NULL THEN " +
            "m.titleKey || '|' || COALESCE(m.year, m.parsedYear) WHEN length(m.titleKey) >= 2 AND c.yearCount = 1 THEN " +
            "m.titleKey || '|' || c.soleYear WHEN length(m.titleKey) >= 2 AND c.yearCount IS NULL THEN m.titleKey || '|' " +
            "ELSE 'row|' || m.id END) FROM watch_history h INNER JOIN movies m ON m.id = h.itemId LEFT JOIN (SELECT " +
            "titleKey, COUNT(DISTINCT COALESCE(year, parsedYear)) AS yearCount, MAX(COALESCE(year, parsedYear)) AS " +
            "soleYear FROM movies INNER JOIN watch_history h2 ON h2.itemId = movies.id AND h2.mediaType = 'MOVIE' WHERE " +
            "h2.profileId = :profileId AND sourceId IN (:sourceIds) AND (categoryId IS NULL OR categoryId NOT IN " +
            "(:excluded)) GROUP BY titleKey HAVING SUM(CASE WHEN COALESCE(year, parsedYear) IS NULL THEN 1 ELSE 0 END) > " +
            "0 AND yearCount >= 1) c ON c.titleKey = m.titleKey WHERE h.profileId = :profileId AND h.mediaType = 'MOVIE' " +
            "AND m.sourceId IN (:sourceIds) AND (m.categoryId IS NULL OR m.categoryId NOT IN (:excluded))",
    )
    fun countHistoryExcluding(profileId: Long, sourceIds: List<Long>, excluded: List<Long>): Flow<Int>

    @Query(
        "SELECT m.* FROM movies m " +
            "INNER JOIN watch_history h ON h.itemId = m.id AND h.mediaType = 'MOVIE' " +
            "WHERE h.profileId = :profileId AND m.sourceId IN (:sourceIds) ORDER BY h.watchedAt DESC",
    )
    fun pagingHistory(profileId: Long, sourceIds: List<Long>): PagingSource<Int, MovieEntity>

    /** Recently-watched / continue-watching row at the top of Movies. */
    @Query(
        "SELECT m.* FROM movies m " +
            "INNER JOIN watch_history h ON h.itemId = m.id AND h.mediaType = 'MOVIE' " +
            "WHERE h.profileId = :profileId ORDER BY h.watchedAt DESC LIMIT :limit",
    )
    fun recentlyWatched(profileId: Long, limit: Int): Flow<List<MovieEntity>>

    /** Search "Continue" chip: recently-watched snapshot (one-shot), scoped to the active sources. */
    @Query(
        "SELECT m.* FROM movies m " +
            "INNER JOIN watch_history h ON h.itemId = m.id AND h.mediaType = 'MOVIE' " +
            "WHERE h.profileId = :profileId AND m.sourceId IN (:sourceIds) ORDER BY h.watchedAt DESC LIMIT :limit",
    )
    suspend fun recentlyWatchedSnapshot(profileId: Long, sourceIds: List<Long>, limit: Int): List<MovieEntity>

    /** Search "Unwatched" chip: favourite movies with no watch-history row (bounded by favourites). */
    @Query(
        "SELECT m.* FROM movies m " +
            "INNER JOIN favorites f ON f.itemId = m.id AND f.mediaType = 'MOVIE' AND f.profileId = :profileId " +
            "LEFT JOIN watch_history h ON h.itemId = m.id AND h.mediaType = 'MOVIE' AND h.profileId = :profileId " +
            "WHERE m.sourceId IN (:sourceIds) AND h.itemId IS NULL ORDER BY f.addedAt DESC LIMIT :limit",
    )
    suspend fun unwatchedFavorites(profileId: Long, sourceIds: List<Long>, limit: Int): List<MovieEntity>
}
