package tv.own.owntv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tv.own.owntv.core.database.entity.ChannelEntity

/** Night TV grouping: same-name channels become one item with sources. */
class NightChannelGroupsTest {

    private fun channel(id: Long, name: String, sourceId: Long = 1) = ChannelEntity(
        id = id, sourceId = sourceId, categoryId = 10, name = name,
        streamUrl = "http://x/$id.ts", remoteId = "$id",
    )

    @Test
    fun `quality and country-prefix variants group together`() {
        val sbt = channel(1, "SBT")
        assertEquals(NightChannelGroups.groupKey(sbt), NightChannelGroups.groupKey(channel(2, "SBT HD")))
        assertEquals(NightChannelGroups.groupKey(sbt), NightChannelGroups.groupKey(channel(3, "BR| SBT FHD")))
    }

    @Test
    fun `regional feeds do not merge`() {
        assertNotEquals(
            NightChannelGroups.groupKey(channel(1, "SBT SP")),
            NightChannelGroups.groupKey(channel(2, "SBT RJ")),
        )
    }

    @Test
    fun `conflicting countries do not merge but no-country joins either`() {
        val list = listOf(
            channel(1, "ES| DAZN 1"),
            channel(2, "AR| DAZN 1", sourceId = 2),
            channel(3, "DAZN 1 HD", sourceId = 3),
            channel(4, "ES| DAZN 1 FHD", sourceId = 4),
        )
        assertEquals(listOf(1L, 2L), NightChannelGroups.dedupe(list).map { it.id })
    }

    @Test
    fun `very short names are not grouped`() {
        assertNull(NightChannelGroups.groupKey(channel(1, "TV")))
    }

    @Test
    fun `dedupe keeps one representative and always the watched channel`() {
        val list = listOf(
            channel(1, "SBT HD"),
            channel(2, "Globo"),
            channel(3, "BR| SBT FHD", sourceId = 2),
            channel(4, "SBT", sourceId = 3),
        )
        assertEquals(listOf(1L, 2L), NightChannelGroups.dedupe(list).map { it.id })
        assertEquals(listOf(2L, 4L), NightChannelGroups.dedupe(list, keepId = 4).map { it.id })
    }

    @Test
    fun `quarantine duration doubles and caps at four hours`() {
        assertEquals(30L * 60 * 1000, NightSourceHealth.quarantineDurationMs(0))
        assertEquals(60L * 60 * 1000, NightSourceHealth.quarantineDurationMs(1))
        assertEquals(4L * 60 * 60 * 1000, NightSourceHealth.quarantineDurationMs(3))
        assertEquals(4L * 60 * 60 * 1000, NightSourceHealth.quarantineDurationMs(9))
    }

    @Test
    fun `quarantine needs three consecutive failures`() {
        assertEquals(3, NightSourceHealth.FAILURES_TO_QUARANTINE)
    }

    @Test
    fun `search groups same channel and keeps regionals apart`() {
        val groups = NightSearchGroups.channelGroups(listOf(channel(1, "SBT"), channel(2, "SBT HD"), channel(3, "SBT SP"), channel(4, "Globo")))
        assertEquals(3, groups.size)
        assertEquals(2, groups.first { it[0].name.startsWith("SBT") && it.size == 2 }.size)
    }

    private fun movie(id: Long, name: String, year: Int?, poster: String? = null) =
        tv.own.owntv.core.database.entity.MovieEntity(
            id = id, sourceId = 1, name = name, year = year, posterUrl = poster,
            streamUrl = "mega://$id",
        )

    @Test
    fun `search folds year-less movie into the one-year card, representative first`() {
        val groups = NightSearchGroups.movieGroups(
            listOf(
                movie(1, "9 Cancoes", null),
                movie(2, "9 Canções", 2004, poster = "https://img/9.jpg"),
                movie(3, "Duna", 1984),
                movie(4, "Duna", 2021),
                movie(5, "Duna", null),
            ),
        )
        assertEquals(4, groups.size)
        val folded = groups.first { it.size == 2 }
        assertEquals(listOf(2L, 1L), folded.map { it.id })
        // Remakes stay apart and the ambiguous year-less Duna is its own row.
        assertEquals(listOf(3L, 4L, 5L), groups.filter { it.size == 1 }.map { it[0].id })
    }

    @Test
    fun `search series group only with known equal season and episode counts`() {
        fun series(id: Long, name: String, year: Int?) =
            tv.own.owntv.core.database.entity.SeriesEntity(
                id = id, sourceId = 1, name = name, year = year,
                posterUrl = if (year == null) null else "https://img/$id.jpg",
            )
        val shows = listOf(series(1, "Cilada", null), series(2, "Cilada", 2024), series(3, "Outra", 2020))
        val equal = NightSearchGroups.seriesGroups(shows, mapOf(1L to (1 to 10), 2L to (1 to 10), 3L to (2 to 8)))
        assertEquals(2, equal.size)
        assertEquals(listOf(2L, 1L), equal.first { it.size == 2 }.map { it.id })
        val unequal = NightSearchGroups.seriesGroups(shows, mapOf(1L to (1 to 6), 2L to (1 to 10), 3L to (2 to 8)))
        assertEquals(3, unequal.size)
    }
}
