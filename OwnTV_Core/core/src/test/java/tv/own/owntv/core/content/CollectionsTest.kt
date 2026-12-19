package tv.own.owntv.core.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tv.own.owntv.core.database.entity.decodeCollections
import tv.own.owntv.core.database.entity.encodeCollections

/** Collections storage + rail naming: newline-wrapped exact match, biggest first. */
class CollectionsTest {

    @Test
    fun `encode wraps and dedupes, decode round-trips`() {
        assertEquals("\n007\nUniverso Marvel\n", encodeCollections(listOf("007", " Universo Marvel ", "007", "")))
        assertNull(encodeCollections(emptyList()))
        assertEquals(listOf("007", "Universo Marvel"), decodeCollections("\n007\nUniverso Marvel\n"))
        assertEquals(emptyList<String>(), decodeCollections(null))
    }

    @Test
    fun `rail names count titles, biggest first, singletons out`() {
        val values = listOf(
            encodeCollections(listOf("007", "Universo Marvel"))!!,
            encodeCollections(listOf("007"))!!,
            encodeCollections(listOf("007", "Universo Marvel"))!!,
            encodeCollections(listOf("Sozinha"))!!,
        )
        assertEquals(listOf("007" to 3, "Universo Marvel" to 2), collectionRailNames(values))
    }
}
