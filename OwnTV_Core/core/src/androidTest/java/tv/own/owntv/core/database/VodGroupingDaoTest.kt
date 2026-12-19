package tv.own.owntv.core.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import tv.own.owntv.core.database.entity.CategoryEntity
import tv.own.owntv.core.database.entity.FavoriteEntity
import tv.own.owntv.core.database.entity.MovieEntity
import tv.own.owntv.core.database.entity.ProfileEntity
import tv.own.owntv.core.database.entity.SeriesEntity
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.model.SourceType

/**
 * The resolved VOD grouping identity against a real database (v61): a year-less
 * duplicate folds into the one-year card in the census, the counts and the twin
 * lookup; an ambiguous year-less title (remakes on both sides) stays its own
 * card everywhere; year-less duplicates of a title with no year count once.
 */
@RunWith(AndroidJUnit4::class)
class VodGroupingDaoTest {

    private lateinit var db: OwnTVDatabase
    private var profile = 0L
    private var source = 0L
    private var folder = 0L
    private var otherFolder = 0L

    @Before
    fun setUp() = runBlocking {
        db = ownTVTestDatabase()
        profile = db.profileDao().insert(ProfileEntity(name = "Test", avatarColor = 0))
        source = db.sourceDao().insert(SourceEntity(name = "Test", type = SourceType.M3U, url = "http://test"))
        val (a, b) = db.categoryDao().insertAll(
            listOf(
                CategoryEntity(sourceId = source, mediaType = MediaType.MOVIE, name = "Sem categoria"),
                CategoryEntity(sourceId = source, mediaType = MediaType.MOVIE, name = "Drama"),
            ),
        )
        folder = a
        otherFolder = b
        db.movieDao().insertAll(
            listOf(
                // One-year title: year-less Mega block + complete Cineflix block.
                movie(1, "9 Cancoes", year = null, categoryId = folder),
                movie(2, "9 Canções", year = 2004, categoryId = folder, poster = "https://img/9.jpg"),
                // Ambiguous: year-less beside two remakes.
                movie(3, "Duna", year = null, categoryId = folder),
                movie(4, "Duna", year = 1984, categoryId = folder),
                movie(5, "Duna", year = 2021, categoryId = folder),
                // No year anywhere: duplicates merge.
                movie(6, "Sem Ano", year = null, categoryId = folder),
                movie(7, "Sem Ano", year = null, categoryId = folder),
                // Twins across folders: complete in Drama, year-less in Sem categoria.
                movie(8, "Outra", year = 2020, categoryId = otherFolder, poster = "https://img/o.jpg"),
                movie(9, "Outra", year = null, categoryId = folder),
            ),
        )
        db.seriesDao().insertSeries(
            listOf(
                series(1, "Cilada", year = null, categoryId = folder),
                series(2, "Cilada", year = 2024, categoryId = folder),
                series(3, "Cilada", year = 2025, categoryId = folder),
            ),
        )
    }

    @After
    fun tearDown() = db.close()

    private fun movie(id: Long, name: String, year: Int?, categoryId: Long, poster: String? = null) =
        MovieEntity(
            id = id, sourceId = source, categoryId = categoryId, name = name, year = year,
            posterUrl = poster, streamUrl = "mega://$id", remoteId = "$id",
        )

    private fun series(id: Long, name: String, year: Int?, categoryId: Long) =
        SeriesEntity(
            id = id, sourceId = source, categoryId = categoryId, name = name, year = year,
            posterUrl = if (year == null) null else "https://img/$id.jpg", remoteId = "$id",
        )

    @Test
    fun countsFoldYearlessIntoOneYearCardOnly() = runBlocking {
        val movies = db.movieDao()
        // All: 9 Canções(1) + Duna(3) + Sem Ano(1) + Outra(1) = 6 cards from 9 rows.
        assertEquals(6, movies.countAll(listOf(source)).first())
        // Folder scope: Outra's year twin lives in Drama, so its year-less row is
        // the folder's own card: 1 + 3 + 1 + 1 = 6; Drama holds the complete one.
        assertEquals(6, movies.countByCategory(folder).first())
        assertEquals(1, movies.countByCategory(otherFolder).first())
        val rail = movies.observeCountsByCategory(listOf(source)).first()
            .associate { it.categoryId to it.itemCount }
        assertEquals(mapOf(folder to 6, otherFolder to 1), rail)
        // Series: ambiguous year-less Cilada counts apart from both remakes.
        assertEquals(3, db.seriesDao().countAll(listOf(source)).first())
    }

    @Test
    fun censusReportsOnlyTitlesNeedingADecision() = runBlocking {
        val census = db.movieDao().titleCensus(listOf(source), null, "", listOf(-1L)).first()
            .associateBy { it.titleKey }
        assertEquals(1, census.getValue("9 cancoes").yearCount)
        assertEquals(2004, census.getValue("9 cancoes").soleYear)
        assertEquals(2, census.getValue("duna").yearCount)
        assertEquals(1, census.getValue("outra").yearCount)
        // No year at all: no census entry, the Grouper merges the duplicates.
        assertEquals(null, census["sem ano"])
        // Folder scope: Outra has no year inside Sem categoria.
        val folderCensus = db.movieDao().titleCensus(listOf(source), folder, "", listOf(-1L)).first()
            .associateBy { it.titleKey }
        assertEquals(null, folderCensus["outra"])
        assertEquals(1, folderCensus.getValue("9 cancoes").yearCount)
    }

    @Test
    fun twinsFollowTheResolvedIdentity() = runBlocking {
        val movies = db.movieDao()
        val sources = listOf(source)
        // Complete card: the year-less duplicate is its reserve.
        assertEquals(
            listOf(1L),
            movies.twinsByTitleKey("9 cancoes", 2004, includeYearless = true, sources, excludeId = 2).map { it.id },
        )
        // Year-less card opened directly: the complete twin is its reserve.
        assertEquals(
            listOf(2L),
            movies.twinsByTitleKey("9 cancoes", 2004, includeYearless = true, sources, excludeId = 1).map { it.id },
        )
        // Remake card: only its own year twins, never the ambiguous year-less row.
        assertEquals(
            emptyList<Long>(),
            movies.twinsByTitleKey("duna", 2021, includeYearless = false, sources, excludeId = 5).map { it.id },
        )
        val census = movies.titleCensusFor(sources, "duna")
        assertEquals(2, census.yearCount)
    }

    @Test
    fun favoritesCountUsesFavoritesScope() = runBlocking {
        // Only the year-less row favorited: one card. Both favorited: still one.
        db.favoriteDao().add(FavoriteEntity(profileId = profile, mediaType = MediaType.MOVIE, itemId = 1))
        assertEquals(1, db.movieDao().countFavorites(profile, listOf(source)).first())
        db.favoriteDao().add(FavoriteEntity(profileId = profile, mediaType = MediaType.MOVIE, itemId = 2))
        assertEquals(1, db.movieDao().countFavorites(profile, listOf(source)).first())
        val census = db.movieDao().titleCensusFavorites(profile, listOf(source), "", listOf(-1L)).first()
        assertEquals(listOf("9 cancoes"), census.map { it.titleKey })
    }
}
