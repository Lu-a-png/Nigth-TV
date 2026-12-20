package tv.own.owntv.core.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audit items 1/5/28: a partial feed or a missing snapshot must never delete user data. */
class SyncSafetyTest {

    @Test
    fun `complete type with entries prunes`() {
        assertTrue(shouldPruneType(processed = 10, incomplete = false))
    }

    @Test
    fun `incomplete type never prunes, even with entries`() {
        // Night1 letter file 404/network failure: the rest arrived, the letter did not.
        assertFalse(shouldPruneType(processed = 10_000, incomplete = true))
    }

    @Test
    fun `empty type never prunes`() {
        assertFalse(shouldPruneType(processed = 0, incomplete = false))
        assertFalse(shouldPruneType(processed = 0, incomplete = true))
    }
}
