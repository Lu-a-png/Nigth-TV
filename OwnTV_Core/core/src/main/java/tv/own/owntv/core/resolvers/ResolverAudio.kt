package tv.own.owntv.core.resolvers

import java.util.concurrent.ConcurrentHashMap

/**
 * Áudio separado que um resolvedor cunhou junto da URL de vídeo (Enif:
 * só há formato adaptativo vídeo mudo + áudio à parte). Mesmo desenho
 * de [ResolverHeaders]: canal lateral em memória, chaveado pela URL
 * guardada E pela URL resolvida, porque o player só recebe uma URL e
 * os caminhos de retry/troca de motor só conhecem a resolvida.
 * URL assinada nunca vai para lista/log/disco — some com o processo.
 */
object ResolverAudio {
    private val byUrl = ConcurrentHashMap<String, String>()
    fun put(url: String, audioUrl: String) { byUrl[url.lowercase()] = audioUrl }
    fun get(url: String): String? = byUrl[url.lowercase()]
    fun clear(url: String) { byUrl.remove(url.lowercase()) }
}
