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
    fun `alternate source label round trip and legacy json`() {
        val sources = listOf(
            AlternateSource("mega://123?audio=dub", label = "dub"),
            AlternateSource("https://cdn.example/f.mp4", label = "720p · leg"),
            AlternateSource("https://cdn.example/g.mp4"),
        )
        assertEquals(sources, AlternateSource.decode(AlternateSource.encode(sources)))
        // JSON written before labels existed decodes with a null label.
        val legacy = """[{"url":"mega://123?audio=dub","headers":null,"drm":null,"manifest":null}]"""
        assertEquals(listOf(AlternateSource("mega://123?audio=dub")), AlternateSource.decode(legacy))
        // An explicit JSON null label is also just "no label".
        val explicitNull = """[{"url":"https://cdn.example/f.mp4","label":null}]"""
        assertEquals(listOf(AlternateSource("https://cdn.example/f.mp4")), AlternateSource.decode(explicitNull))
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

    @Test
    fun `folded episode keeps its label on the reserve`() {
        fun ep(id: Long, url: String, label: String?) = EpisodeEntity(
            id = id, seriesId = 1, seasonNumber = 1, episodeNumber = 1,
            name = "S1E1", streamUrl = url, sourceLabel = label,
        )
        val deduped = VodGrouping.dedupeEpisodes(
            listOf(ep(1, "mega://1?audio=dub", "dub"), ep(2, "mega://2?audio=leg", "leg")),
        )
        assertEquals(1, deduped.size)
        assertEquals("dub", deduped[0].sourceLabel)
        assertEquals(listOf("leg"), deduped[0].alternates.map { it.label })
    }
}
