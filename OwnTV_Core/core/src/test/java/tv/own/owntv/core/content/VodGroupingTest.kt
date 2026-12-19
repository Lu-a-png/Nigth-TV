package tv.own.owntv.core.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.core.database.entity.EpisodeEntity

class VodGroupingTest {

    @Test
    fun `same title and year group across playlists`() {
        assertEquals(
            VodGrouping.movieKey("Ação Total", 2020, sourceId = 1, categoryId = null),
            VodGrouping.movieKey("acao total", 2020, sourceId = 2, categoryId = 9),
        )
    }

    @Test
    fun `remake with another year never groups`() {
        assertNotEquals(
            VodGrouping.movieKey("Duna", 1984, sourceId = 1, categoryId = null),
            VodGrouping.movieKey("Duna", 2021, sourceId = 1, categoryId = null),
        )
    }

    @Test
    fun `no year only groups exact duplicates inside one list`() {
        assertEquals(
            VodGrouping.movieKey("Filme", null, sourceId = 1, categoryId = 3),
            VodGrouping.movieKey("Filme", null, sourceId = 1, categoryId = 3),
        )
        assertNotEquals(
            VodGrouping.movieKey("Filme", null, sourceId = 1, categoryId = 3),
            VodGrouping.movieKey("Filme", null, sourceId = 2, categoryId = 3),
        )
    }

    @Test
    fun `short titles do not group`() {
        assertNull(VodGrouping.movieKey("E", 2009, sourceId = 1, categoryId = null))
    }

    @Test
    fun `alternate sources round trip`() {
        val sources = listOf(
            AlternateSource("mega://123?audio=dub"),
            AlternateSource("https://cdn.example/f.m3u8", httpHeaders = "Referer: https://x"),
        )
        assertEquals(sources, AlternateSource.decode(AlternateSource.encode(sources)))
        assertEquals(emptyList<AlternateSource>(), AlternateSource.decode(null))
        assertEquals(emptyList<AlternateSource>(), AlternateSource.decode("not json"))
    }

    @Test
    fun `duplicate episodes fold into one with reserves`() {
        fun ep(id: Long, season: Int, episode: Int, url: String) = EpisodeEntity(
            id = id, seriesId = 1, seasonNumber = season, episodeNumber = episode,
            name = "S${season}E$episode", streamUrl = url,
        )
        val deduped = VodGrouping.dedupeEpisodes(
            listOf(
                ep(1, 1, 1, "mega://1?audio=dub"),
                ep(2, 1, 1, "https://cdn.example/e1.m3u8"),
                ep(3, 1, 2, "mega://2?audio=dub"),
            ),
        )
        assertEquals(2, deduped.size)
        assertEquals("mega://1?audio=dub", deduped[0].streamUrl)
        assertEquals(listOf("https://cdn.example/e1.m3u8"), deduped[0].alternates.map { it.url })
        assertEquals(2, deduped[1].episodeNumber)
    }
}
