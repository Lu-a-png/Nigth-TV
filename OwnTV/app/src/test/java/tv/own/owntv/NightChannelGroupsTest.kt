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

    @Test
    fun `vod grouping needs same title and year, accents ignored`() {
        assertEquals(NightSearchGroups.vodKey("Ação Total", 2020), NightSearchGroups.vodKey("acao total", 2020))
        assertNotEquals(NightSearchGroups.vodKey("Ação Total", 2020), NightSearchGroups.vodKey("Ação Total", 2021))
        assertNull(NightSearchGroups.vodKey("Ação Total", null))
    }
}
