package tv.own.owntv.core.sync

import android.util.Log
import tv.own.owntv.core.database.entity.SourceEntity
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
    /** Resolvedores baixáveis; null em testes antigos. */
    private val baixaveis: tv.own.owntv.core.resolvers.receita.ResolvedoresBaixaveis? = null,
    private val settings: tv.own.owntv.core.settings.SettingsRepository? = null,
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
        // Resolvedores baixáveis: linha `resolvedores:` da lista sobrescreve
        // o padrão de Ajustes para esta lista. Conferir baixa só o que
        // mudou e nunca derruba o sync — falhou, as receitas atuais valem.
        val servico = baixaveis
        if (servico != null) {
            runCatching {
                val padrao = settings?.currentEnderecoResolvedores().orEmpty()
                val endereco = tv.own.owntv.core.resolvers.receita
                    .resolverEnderecoResolvedores(indice.resolvedores, base, padrao)
                if (endereco != null) {
                    val origem = if (indice.resolvedores != null) "lista-${s.id}" else "padrao"
                    servico.atualizar(origem, endereco)
                }
            }.onFailure {
                Log.w(TAG, "resolvedores não conferidos no sync sourceId=${s.id}: ${it.message}")
            }
        }
        m3uSyncer.syncEntries(s, progress, stats) { onEntry ->
            if (s.syncLive) {
                baixarOpcional(base + "canais.txt", s) { Night1Parser.parse(it, onEntry) }
                baixarOpcional(base + "radios.txt", s) { Night1Parser.parse(it, onEntry) }
            }
            if (s.syncMovies) {
                for (letra in Night1Parser.LETRAS) {
                    baixarOpcional(base + "filmes-$letra.txt", s) { Night1Parser.parse(it, onEntry) }
                }
            }
            if (s.syncSeries) {
                for (letra in Night1Parser.LETRAS) {
                    baixarOpcional(base + "series-$letra.txt", s) { Night1Parser.parse(it, onEntry) }
                }
            }
            M3uHeader(urlTvg = indice.epg)
        }
    }

    /** 404 = arquivo opcional ausente, pula. Outro erro sobe (não importa parcial em silêncio). */
    private suspend fun baixarOpcional(
        url: String,
        s: SourceEntity,
        block: suspend (java.io.InputStream) -> Unit,
    ) {
        try {
            http.get(url, s.userAgent, SyncSupport.IgnoreByteProgress, maxAttempts = 2) { input -> block(input) }
        } catch (e: HttpClient.HttpStatusException) {
            if (e.code != 404) throw e
            Log.d(TAG, "Night1 opcional ausente (404): ${url.substringAfterLast('/')}")
        }
    }

    private companion object {
        const val TAG = SyncSupport.TAG
    }
}
