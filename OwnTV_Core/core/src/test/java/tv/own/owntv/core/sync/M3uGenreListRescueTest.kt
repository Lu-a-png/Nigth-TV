package tv.own.owntv.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Rows stored before a Night1 title's category became a single genre carry the
 * old group in their stable key: the whole declared list (`Drama, Mistério`),
 * a synonym (`Thriller`), or empty when no genre was declared. The corrected
 * key must relink to the stored row so favourites/history survive the resync
 * that cleans the one-title combination categories away. See
 * `M3uSyncer.rescueGenreListKeys`.
 */
class M3uGenreListRescueTest {

    /** [M3uSyncer] joins name and group with this. */
    private val sep = "\u0001"

    private fun stored(vararg keys: Pair<String, Long>): Map<String, StoredRow> =
        keys.associate { (k, id) -> k to StoredRow(id = id, contentHash = 1, sortOrder = 0) }

    private fun rescue(stored: Map<String, StoredRow>, vararg current: String) =
        M3uSyncer.rescueGenreListKeys(stored, current.toList())

    @Test
    fun combinationGroupRowIsRelinkedToItsSingleGenre() {
        val db = stored("Serie Misteriosa${sep}Drama, Mistério" to 42L)
        val out = rescue(db, "Serie Misteriosa${sep}Mistério")
        assertEquals(42L, out["Serie Misteriosa${sep}Mistério"]?.id)
    }

    @Test
    fun synonymAndEmptyGroupRowsAreRelinked() {
        val db = stored(
            "Filme Tenso${sep}Thriller" to 1L,
            "Filme Sem Genero$sep" to 2L,
            "Desenho${sep}Animation, Comedy" to 3L,
        )
        val out = rescue(
            db,
            "Filme Tenso${sep}Suspense",
            "Filme Sem Genero${sep}Sem categoria",
            "Desenho${sep}Animação",
        )
        assertEquals(1L, out["Filme Tenso${sep}Suspense"]?.id)
        assertEquals(2L, out["Filme Sem Genero${sep}Sem categoria"]?.id)
        assertEquals(3L, out["Desenho${sep}Animação"]?.id)
    }

    @Test
    fun unchangedKeysAreLeftAlone() {
        val db = stored("Filme${sep}Drama" to 7L)
        assertSame(db, rescue(db, "Filme${sep}Drama"))
    }

    /** A group that resolves to a different genre is a different declaration, not a rescue. */
    @Test
    fun differentGenreIsNotRescued() {
        val db = stored("Filme${sep}Drama, Mistério" to 7L)
        val out = rescue(db, "Filme${sep}Drama")
        assertNull(out["Filme${sep}Drama"])
    }

    /** Two stored combinations resolving to the same genre: which row is meant is a guess. */
    @Test
    fun ambiguousStoredRowsAreNotRescued() {
        val db = stored(
            "Filme${sep}Drama, Mistério" to 1L,
            "Filme${sep}Crime, Mistério" to 2L,
        )
        val out = rescue(db, "Filme${sep}Mistério")
        assertNull(out["Filme${sep}Mistério"])
    }

    /** The stored combination is itself a current entry: it is a real row, not an old key. */
    @Test
    fun storedKeyStillCurrentIsNotClaimed() {
        val db = stored(
            "Filme${sep}Drama, Mistério" to 1L,
            "Outro${sep}Drama" to 2L,
        )
        val out = rescue(db, "Filme${sep}Drama, Mistério", "Filme${sep}Mistério", "Outro${sep}Drama")
        assertNull(out["Filme${sep}Mistério"])
    }

    /** Reserve duplicates under `#n`: the unsuffixed representative is the one relinked. */
    @Test
    fun representativeRowWinsOverReserveDuplicates() {
        val db = stored(
            "Filme${sep}Terror, Thriller" to 1L,
            "Filme${sep}Terror, Thriller${sep}#2" to 2L,
        )
        val out = rescue(db, "Filme${sep}Terror")
        assertEquals(1L, out["Filme${sep}Terror"]?.id)
    }
}
