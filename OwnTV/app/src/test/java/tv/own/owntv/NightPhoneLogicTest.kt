package tv.own.owntv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.player.phoneLiveScrubDeltaSec
import tv.own.owntv.player.phoneSeekTargetMs

/** Pure logic behind the phone screens (0.3.22): seek/scrub, guide now-next, PIN dots. */
class NightPhoneLogicTest {

    @Test fun `seek clamps fraction and rejects bad duration`() {
        assertEquals(0L, phoneSeekTargetMs(0.5f, 0L))
        assertEquals(0L, phoneSeekTargetMs(-1f, 10_000L))
        assertEquals(10_000L, phoneSeekTargetMs(2f, 10_000L))
        assertEquals(2_500L, phoneSeekTargetMs(0.25f, 10_000L))
    }

    @Test fun `live scrub sign - left is further back, right toward live`() {
        // At live (offset 0), tapping the left edge asks to go back the whole window.
        assertTrue(phoneLiveScrubDeltaSec(0f, 0, 3600) > 0)
        // Tapping the right edge while behind asks toward live (negative).
        assertTrue(phoneLiveScrubDeltaSec(1f, 1800, 3600) < 0)
        assertEquals(0, phoneLiveScrubDeltaSec(0.5f, 1800, 3600))
    }

    private fun prog(id: Long, start: Long, stop: Long) =
        EpgProgrammeEntity(id = id, sourceId = 1, epgChannelId = "c", startMs = start, stopMs = stop, title = "P$id")

    @Test fun `now next handles empty gap and order`() {
        assertEquals(null to null, nightPhoneNowNext(null, 100))
        assertEquals(null to null, nightPhoneNowNext(emptyList(), 100))
        val a = prog(1, 0, 100); val b = prog(2, 200, 300)
        val (cur, next) = nightPhoneNowNext(listOf(b, a), 50)
        assertEquals(a, cur); assertEquals(b, next)
        val (gapCur, gapNext) = nightPhoneNowNext(listOf(a, b), 150)
        assertNull(gapCur); assertEquals(b, gapNext)
    }

    @Test fun `progress clamps and zero span is zero`() {
        assertEquals(0f, nightPhoneProgress(100, 100, 100))
        assertEquals(0f, nightPhoneProgress(100, 50, 75))
        assertEquals(0f, nightPhoneProgress(0, 100, -50))
        assertEquals(1f, nightPhoneProgress(0, 100, 150))
        assertEquals(0.5f, nightPhoneProgress(0, 100, 50), 0.001f)
    }

    @Test fun `pin dots and submit rule 4 to 6`() {
        assertEquals(4, nightPhonePinDots(0))
        assertEquals(5, nightPhonePinDots(5))
        assertEquals(6, nightPhonePinDots(9))
        assertFalse(nightPhonePinCanSubmit(3))
        assertTrue(nightPhonePinCanSubmit(4))
        assertTrue(nightPhonePinCanSubmit(6))
        assertFalse(nightPhonePinCanSubmit(7))
    }
}
