package tv.own.owntv.core.sync

import android.util.Log
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.network.HttpClient
import tv.own.owntv.core.parser.M3uHeader
import tv.own.owntv.core.parser.Night1Parser

/**
 * Night1 import: a folder of .txt files at a base address (indice.txt,
 * canais.txt, radios.txt, filmes-{letra}.txt, series-{letra}.txt — filmes e
 * séries separados). Downloads only the sections the user left on, parses
 * each file with [Night1Parser] and feeds the shared M3U pipeline
 * ([M3uSyncer.syncEntries]), so grouping/favorites/pruning behave the same.
 *
 * A missing optional file (404 — e.g. no radios.txt, or a letter with no
 * titles) is skipped, never fatal. A missing indice.txt IS fatal: without it
 * the address is not a Night1 folder and importing nothing would prune the
 * previously imported rows of every type that "appeared" empty.
 */
internal class Night1Syncer(
    private val http: HttpClient,
    private val m3uSyncer: M3uSyncer,
) {
    suspend fun sync(s: SourceEntity, progress: SyncCounters, stats: SyncStatsCollector) {
        val base = Night1Parser.baseOf(s.url)
        val indice = Night1Parser.parseIndice(http.getText(base + "indice.txt", s.userAgent))
        // A folder that answers but is not Night1 must fail loudly, not import as an
        // empty success (which would also stamp lastSyncAt over a broken address).
        require(indice.formato.equals("night1", ignoreCase = true)) {
            "indice.txt sem formato night1 (sourceId=${s.id})"
        }
        Log.i(
            TAG,
            "Night1 indice sourceId=${s.id} formato=${indice.formato} versao=${indice.versao} " +
                "canais=${indice.canais} filmes=${indice.filmes} series=${indice.series}",
        )
        // A letter file that fails (404 or network) marks its type incomplete:
        // the prune for that type is skipped, so a transient failure can never
        // delete a whole letter of the catalog. The warning is logged per file.
        val incomplete = mutableSetOf<MediaType>()
        m3uSyncer.syncEntries(s, progress, stats, incompleteTypes = { incomplete }) { onEntry ->
            if (s.syncLive) {
                baixarOpcional(base + "canais.txt", s, MediaType.LIVE, incomplete) { Night1Parser.parse(it, onEntry) }
                baixarOpcional(base + "radios.txt", s, null, incomplete) { Night1Parser.parse(it, onEntry) }
            }
            if (s.syncMovies) {
                for (letra in Night1Parser.LETRAS) {
                    baixarOpcional(base + "filmes-$letra.txt", s, MediaType.MOVIE, incomplete) { Night1Parser.parse(it, onEntry) }
                }
            }
            if (s.syncSeries) {
                for (letra in Night1Parser.LETRAS) {
                    baixarOpcional(base + "series-$letra.txt", s, MediaType.SERIES, incomplete) { Night1Parser.parse(it, onEntry) }
                }
            }
            M3uHeader(urlTvg = indice.epg)
        }
        if (incomplete.isNotEmpty()) {
            Log.w(TAG, "Night1 sync parcial sourceId=${s.id} tipos sem prune=$incomplete")
        }
    }

    /**
     * Arquivo que falha (404 ou rede) não derruba o sync nem some em silêncio:
     * registra o aviso e marca o tipo como incompleto para o prune dele ser
     * pulado. [type] null = opcional de verdade (radios.txt), sem prune a proteger.
     */
    private suspend fun baixarOpcional(
        url: String,
        s: SourceEntity,
        type: MediaType?,
        incomplete: MutableSet<MediaType>,
        block: suspend (java.io.InputStream) -> Unit,
    ) {
        try {
            http.get(url, s.userAgent, SyncSupport.IgnoreByteProgress, maxAttempts = 2) { input -> block(input) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (type != null) incomplete += type
            Log.w(TAG, "Night1 arquivo falhou, prune do tipo pulado: ${url.substringAfterLast('/')} (${e.message})")
        }
    }

    private companion object {
        const val TAG = SyncSupport.TAG
    }
}
