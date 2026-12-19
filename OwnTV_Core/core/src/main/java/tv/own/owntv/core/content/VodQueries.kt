package tv.own.owntv.core.content

import androidx.paging.PagingSource
import kotlinx.coroutines.flow.Flow
import tv.own.owntv.core.database.dao.CustomCategoryDao
import tv.own.owntv.core.database.dao.MovieDao
import tv.own.owntv.core.database.dao.SeriesDao
import tv.own.owntv.core.database.entity.ContentOrderEntity
import tv.own.owntv.core.database.entity.MovieEntity
import tv.own.owntv.core.database.entity.SeriesEntity
import tv.own.owntv.core.database.entity.nameKeyOf
import tv.own.owntv.core.live.LiveKey
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.settings.SettingsRepository

/**
 * Which query backs a Movies or Series list selection — the VOD twin of `livePagingSource`.
 *
 * Movies and Series select from the same rail model Live TV uses ([LiveKey]), so one selection type
 * covers all three sections. Catch-up is the exception and degrades to All: channels keep archives,
 * films do not.
 *
 * [contextKey] is the folder's stable customization key and [hasManualOrder] says whether that folder
 * actually carries manual-order rows — without one, the plain indexed query has the identical
 * (sortOrder, name) order and skips the join-sort.
 */
fun moviePagingSource(
    key: LiveKey,
    profileId: Long,
    sourceIds: List<Long>,
    query: String,
    sort: SettingsRepository.SortMode,
    movieDao: MovieDao,
    customCategoryDao: CustomCategoryDao,
    contextKey: (Long) -> String?,
    hasManualOrder: (String) -> Boolean,
): PagingSource<Int, MovieEntity> {
    val ids = sourceIds.ifEmpty { listOf(-1L) }
    val rating = sort == SettingsRepository.SortMode.RATING
    val dateAdded = sort == SettingsRepository.SortMode.DATE_ADDED
    val playlist = sort == SettingsRepository.SortMode.PLAYLIST
    return if (query.isBlank()) {
        when (key) {
            LiveKey.All, LiveKey.Catchup -> when {
                rating -> movieDao.pagingAllRating(ids)
                dateAdded -> movieDao.pagingAllDateAdded(ids)
                playlist -> movieDao.pagingAllOriginal(ids)
                else -> movieDao.pagingAll(ids)
            }
            LiveKey.Favorites -> movieDao.pagingFavoritesManual(profileId, ContentOrderEntity.FAV_CONTEXT, ids)
            LiveKey.History -> movieDao.pagingHistory(profileId, ids)
            is LiveKey.Custom ->
                customCategoryDao.pagingMovies(profileId, key.id, ids, alpha = !playlist)
            // A collection always reads in franchise (year) order, whatever the sort chip says.
            is LiveKey.Collection -> movieDao.pagingByCollection(ids, collectionPattern(key.name))
            is LiveKey.Folder -> {
                val ctxKey = contextKey(key.id).orEmpty()
                when {
                    rating -> movieDao.pagingByCategoryRating(key.id)
                    dateAdded -> movieDao.pagingByCategoryDateAdded(key.id)
                    !hasManualOrder(ctxKey) -> if (playlist) movieDao.pagingByCategory(key.id) else movieDao.pagingByCategoryAlpha(key.id)
                    else -> movieDao.pagingByCategoryManual(key.id, profileId, ctxKey, alpha = !playlist)
                }
            }
        }
    } else {
        when (key) {
            LiveKey.All, LiveKey.Catchup ->
                if (dateAdded) movieDao.searchAllDateAdded(nameKeyOf(query), ids) else movieDao.searchAll(nameKeyOf(query), ids)
            LiveKey.Favorites -> movieDao.searchFavorites(nameKeyOf(query), profileId, ids)
            LiveKey.History -> movieDao.searchHistory(nameKeyOf(query), profileId, ids)
            is LiveKey.Custom -> customCategoryDao.searchMovies(nameKeyOf(query), profileId, key.id, ids)
            is LiveKey.Collection -> movieDao.searchInCollection(nameKeyOf(query), ids, collectionPattern(key.name))
            is LiveKey.Folder ->
                if (dateAdded) movieDao.searchInCategoryDateAdded(nameKeyOf(query), key.id)
                else movieDao.searchInCategory(nameKeyOf(query), key.id)
        }
    }
}

/** [moviePagingSource] for shows. */
fun seriesPagingSource(
    key: LiveKey,
    profileId: Long,
    sourceIds: List<Long>,
    query: String,
    sort: SettingsRepository.SortMode,
    seriesDao: SeriesDao,
    customCategoryDao: CustomCategoryDao,
    contextKey: (Long) -> String?,
    hasManualOrder: (String) -> Boolean,
): PagingSource<Int, SeriesEntity> {
    val ids = sourceIds.ifEmpty { listOf(-1L) }
    val rating = sort == SettingsRepository.SortMode.RATING
    val dateAdded = sort == SettingsRepository.SortMode.DATE_ADDED
    val playlist = sort == SettingsRepository.SortMode.PLAYLIST
    return if (query.isBlank()) {
        when (key) {
            LiveKey.All, LiveKey.Catchup -> when {
                rating -> seriesDao.pagingAllRating(ids)
                dateAdded -> seriesDao.pagingAllDateAdded(ids)
                playlist -> seriesDao.pagingAllOriginal(ids)
                else -> seriesDao.pagingAll(ids)
            }
            LiveKey.Favorites -> seriesDao.pagingFavoritesManual(profileId, ContentOrderEntity.FAV_CONTEXT, ids)
            LiveKey.History -> seriesDao.pagingHistory(profileId, ids)
            is LiveKey.Custom ->
                customCategoryDao.pagingSeries(profileId, key.id, ids, alpha = !playlist)
            is LiveKey.Collection -> seriesDao.pagingByCollection(ids, collectionPattern(key.name))
            is LiveKey.Folder -> {
                val ctxKey = contextKey(key.id).orEmpty()
                when {
                    rating -> seriesDao.pagingByCategoryRating(key.id)
                    dateAdded -> seriesDao.pagingByCategoryDateAdded(key.id)
                    !hasManualOrder(ctxKey) -> if (playlist) seriesDao.pagingByCategory(key.id) else seriesDao.pagingByCategoryAlpha(key.id)
                    else -> seriesDao.pagingByCategoryManual(key.id, profileId, ctxKey, alpha = !playlist)
                }
            }
        }
    } else {
        when (key) {
            LiveKey.All, LiveKey.Catchup ->
                if (dateAdded) seriesDao.searchAllDateAdded(nameKeyOf(query), ids) else seriesDao.searchAll(nameKeyOf(query), ids)
            LiveKey.Favorites -> seriesDao.searchFavorites(nameKeyOf(query), profileId, ids)
            LiveKey.History -> seriesDao.searchHistory(nameKeyOf(query), profileId, ids)
            is LiveKey.Custom -> customCategoryDao.searchSeries(nameKeyOf(query), profileId, key.id, ids)
            is LiveKey.Collection -> seriesDao.searchInCollection(nameKeyOf(query), ids, collectionPattern(key.name))
            is LiveKey.Folder ->
                if (dateAdded) seriesDao.searchInCategoryDateAdded(nameKeyOf(query), key.id)
                else seriesDao.searchInCategory(nameKeyOf(query), key.id)
        }
    }
}

/**
 * The film count for one selection. [sealedCats] are the locked provider folders: unlike [hiddenCats]
 * they leave Favorites, History and custom categories too, as in Live TV's [tv.own.owntv.core.live.liveCountFlow].
 */
fun movieCountFlow(
    key: LiveKey,
    profileId: Long,
    sourceIds: List<Long>,
    hiddenCats: Set<Long>,
    movieDao: MovieDao,
    customCategoryDao: CustomCategoryDao,
    sealedCats: Set<Long> = emptySet(),
): Flow<Int> {
    val ids = sourceIds.ifEmpty { listOf(-1L) }
    val sealed = sealedCats.toList()
    return when (key) {
        LiveKey.All, LiveKey.Catchup ->
            if (hiddenCats.isEmpty()) movieDao.countAll(ids)
            else movieDao.countAllExcluding(ids, hiddenCats.toList())
        LiveKey.Favorites -> if (sealed.isEmpty()) movieDao.countFavorites(profileId, ids)
            else movieDao.countFavoritesExcluding(profileId, ids, sealed)
        LiveKey.History -> if (sealed.isEmpty()) movieDao.countHistory(profileId, ids)
            else movieDao.countHistoryExcluding(profileId, ids, sealed)
        is LiveKey.Custom -> if (sealed.isEmpty()) customCategoryDao.countMembers(profileId, MediaType.MOVIE, key.id, ids)
            else customCategoryDao.countMembersExcluding(profileId, MediaType.MOVIE, key.id, ids, sealed)
        is LiveKey.Collection -> movieDao.countByCollection(ids, collectionPattern(key.name))
        is LiveKey.Folder -> movieDao.countByCategory(key.id)
    }
}

/** [movieCountFlow] for shows. */
fun seriesCountFlow(
    key: LiveKey,
    profileId: Long,
    sourceIds: List<Long>,
    hiddenCats: Set<Long>,
    seriesDao: SeriesDao,
    customCategoryDao: CustomCategoryDao,
    sealedCats: Set<Long> = emptySet(),
): Flow<Int> {
    val ids = sourceIds.ifEmpty { listOf(-1L) }
    val sealed = sealedCats.toList()
    return when (key) {
        LiveKey.All, LiveKey.Catchup ->
            if (hiddenCats.isEmpty()) seriesDao.countAll(ids)
            else seriesDao.countAllExcluding(ids, hiddenCats.toList())
        LiveKey.Favorites -> if (sealed.isEmpty()) seriesDao.countFavorites(profileId, ids)
            else seriesDao.countFavoritesExcluding(profileId, ids, sealed)
        LiveKey.History -> if (sealed.isEmpty()) seriesDao.countHistory(profileId, ids)
            else seriesDao.countHistoryExcluding(profileId, ids, sealed)
        is LiveKey.Custom -> if (sealed.isEmpty()) customCategoryDao.countMembers(profileId, MediaType.SERIES, key.id, ids)
            else customCategoryDao.countMembersExcluding(profileId, MediaType.SERIES, key.id, ids, sealed)
        is LiveKey.Collection -> seriesDao.countByCollection(ids, collectionPattern(key.name))
        is LiveKey.Folder -> seriesDao.countByCategory(key.id)
    }
}

/** The exact stored form of one collection name (newline-wrapped, see encodeCollections). */
internal fun collectionPattern(name: String): String = "\n" + name.trim() + "\n"

/**
 * The collections in scope with their title counts, biggest first (the rail's
 * "Coleções" block): [values] is one stored collections value per title.
 * Only collections with at least [minTitles] titles earn a rail entry — a
 * one-title "franchise" is just that title wearing a second hat.
 */
fun collectionRailNames(values: List<String>, minTitles: Int = 2): List<Pair<String, Int>> {
    val counts = HashMap<String, Int>()
    for (value in values) {
        for (name in tv.own.owntv.core.database.entity.decodeCollections(value)) {
            counts[name] = (counts[name] ?: 0) + 1
        }
    }
    return counts.entries
        .filter { it.value >= minTitles }
        .map { it.key to it.value }
        .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
}
