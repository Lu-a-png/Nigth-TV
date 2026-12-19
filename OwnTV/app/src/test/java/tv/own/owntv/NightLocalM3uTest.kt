package tv.own.owntv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.core.sync.isLocalPlaylistUrl
import tv.own.owntv.core.util.FriendlySyncFailure
import tv.own.owntv.core.util.classifySyncFailure
import tv.own.owntv.features.setup.looksLikeM3u

/** Local M3U import (0.3.25): file sniffing, local-address detection, offline error wording. */
class NightLocalM3uTest {

    @Test
    fun `EXTM3U header is accepted whatever the name`() {
        assertTrue(looksLikeM3u("#EXTM3U\n#EXTINF:-1,Canal\nhttp://x".toByteArray(), "lista.txt"))
        assertTrue(looksLikeM3u("\uFEFF#EXTM3U url-tvg=\"x\"".toByteArray(), "sem-extensao"))
    }

    @Test
    fun `m3u name with EXTINF entries is accepted`() {
        assertTrue(looksLikeM3u("#EXTINF:-1,Canal".toByteArray(), "canais.m3u"))
        assertTrue(looksLikeM3u("#EXTINF:-1,Canal".toByteArray(), "CANAIS.M3U8"))
    }

    @Test
    fun `other files are rejected`() {
        assertFalse(looksLikeM3u("{\"json\":true}".toByteArray(), "dados.json"))
        assertFalse(looksLikeM3u("texto qualquer".toByteArray(), "notas.txt"))
        assertFalse(looksLikeM3u(ByteArray(0), "vazio.m3u"))
    }

    @Test
    fun `local playlist addresses are recognised`() {
        assertTrue(isLocalPlaylistUrl("/storage/emulated/0/Download/lista.m3u"))
        assertTrue(isLocalPlaylistUrl("file:///storage/emulated/0/lista.m3u"))
        assertTrue(isLocalPlaylistUrl("content://com.android.externalstorage.documents/document/primary%3Alista.m3u"))
        assertFalse(isLocalPlaylistUrl("https://example.com/lista.m3u"))
        assertFalse(isLocalPlaylistUrl(null))
        assertFalse(isLocalPlaylistUrl(""))
    }

    @Test
    fun `missing local file is not reported as offline`() {
        assertEquals(
            FriendlySyncFailure.PlaylistFileUnavailable,
            classifySyncFailure("playlist_file_unavailable", online = false),
        )
        assertEquals(
            FriendlySyncFailure.PlaylistPathUnsupported,
            classifySyncFailure("playlist_path_unsupported", online = false),
        )
        assertEquals(FriendlySyncFailure.Offline, classifySyncFailure("timeout", online = false))
    }
}
