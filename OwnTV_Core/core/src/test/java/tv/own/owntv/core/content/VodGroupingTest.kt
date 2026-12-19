package tv.own.owntv.core.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tv.own.owntv.core.database.entity.EpisodeEntity

class VodGroupingTest {

    private fun keys(vararg items: Pair<String, Int?>) =
        VodGrouping.resolvedKeys(items.map { (name, year) -> VodGrouping.normalizeTitle(name) to year })

    @Test
    fun `same title and year group across playlists, accents ignored`() {
        val resolved = keys("Ação Total" to 2020, "acao total" to 2020)
        assertEquals(resolved[0], resolved[1])
    }

    @Test
    fun `remake with another year never groups`() {
        val resolved = keys("Duna" to 1984, "Duna" to 2021)
        assertNotEquals(resolved[0], resolved[1])
    }

    @Test
    fun `year-less duplicate folds into the one-year card`() {
        // The Night1 shape: Mega block without ano/capa, Cineflix block with both.
        val resolved = keys("9 Cancoes" to null, "9 Canções" to 2004)
        assertEquals(resolved[0], resolved[1])
        assertEquals("9 cancoes|2004", resolved[0])
    }

    @Test
    fun `year-less duplicate of a remake pair stays its own card`() {
        val resolved = keys("A Cor Purpura" to null, "A Cor Púrpura" to 2023, "A Cor Púrpura" to 1985)
        assertNull(resolved[0])
        assertNotEquals(resolved[1], resolved[2])
    }

    @Test
    fun `year-less duplicates merge when no year exists at all`() {
        val resolved = keys("Filme Sem Ano" to null, "filme sem ano" to null)
        assertEquals(resolved[0], resolved[1])
    }

    @Test
    fun `short titles do not group`() {
        assertNull(keys("E" to 2009)[0])
        assertNull(keys("E" to null, "E" to 2009)[0])
    }

    @Test
    fun `normalizeTitle folds accents case and punctuation`() {
        assertEquals("9 cancoes", VodGrouping.normalizeTitle("9 Canções"))
        assertEquals("a beira do colapso", VodGrouping.normalizeTitle("À Beira do Colapso"))
        assertEquals("o morro dos ventos uivantes", VodGrouping.normalizeTitle("\u201CO Morro dos Ventos Uivantes\u201D"))
        assertEquals("60 minutos", VodGrouping.normalizeTitle("  60   Minutos "))
        assertEquals("", VodGrouping.normalizeTitle("!!!"))
    }

    @Test
    fun `grouper drops the year-less row even when it arrives first`() {
        val census = VodGrouping.censusOf(
            listOf("9 cancoes" to null, "9 cancoes" to 2004),
        )
        val grouper = VodGrouping.Grouper(census)
        // Playlist/A-Z order puts the unaccented year-less block first; the card
        // with the year and poster must still be the representative.
        assertEquals(false, grouper.accept("9 cancoes", null))
        assertEquals(true, grouper.accept("9 cancoes", 2004))
        assertEquals(false, grouper.accept("9 cancoes", 2004))
    }

    @Test
    fun `grouper keeps ambiguous year-less rows and both remakes`() {
        val census = VodGrouping.censusOf(
            listOf("duna" to null, "duna" to 1984, "duna" to 2021, "duna" to null),
        )
        val grouper = VodGrouping.Grouper(census)
        assertEquals(true, grouper.accept("duna", null))
        assertEquals(true, grouper.accept("duna", 1984))
        assertEquals(true, grouper.accept("duna", 2021))
        // Ambiguous year-less rows do not fold into each other either.
        assertEquals(true, grouper.accept("duna", null))
        assertEquals(false, grouper.accept("duna", 2021))
    }

    @Test
    fun `grouper merges year-less duplicates when the census has no year`() {
        val grouper = VodGrouping.Grouper(emptyMap())
        assertEquals(true, grouper.accept("filme sem ano", null))
        assertEquals(false, grouper.accept("filme sem ano", null))
        assertEquals(true, grouper.accept("outro filme", null))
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
