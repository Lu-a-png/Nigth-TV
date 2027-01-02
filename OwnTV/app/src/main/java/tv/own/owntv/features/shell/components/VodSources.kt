package tv.own.owntv.features.shell.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource
import tv.own.owntv.R

/**
 * One playable source of a movie/episode as the details page shows it: the representative
 * first, then its reserve sources in failover order. [streamUrl] is carried only to derive
 * declared audio from a `mega://` parameter — it is never rendered, so no URL or token
 * reaches the screen, and no technical container name (HLS/MP4/…) is shown either.
 * [declaredLabel] is what the list itself declared for this source ("720p", "dub",
 * "HD · leg"), or null when it said nothing. Only the declared audio is ever shown —
 * no container type, no quality, no numbering. [isReserve] marks a source that came
 * from another playlist's twin of the same title, not from the title's own block.
 */
@Immutable
data class VodSourceOption(
    val declaredLabel: String?,
    val streamUrl: String,
    val manifestType: String? = null,
    val isReserve: Boolean = false,
    /** This is the source that last played successfully for this title/episode. */
    val remembered: Boolean = false,
)

enum class VodSourceTestState { UNTESTED, TESTING, OK, FAILED }

/**
 * Short origin name for a stored source URL: the resolver scheme when there is
 * one (Mega, Peliculaplay, TVPlay…), else the direct host. Never the full URL,
 * so no token or panel path reaches the screen.
 */
fun vodSourceOrigin(streamUrl: String): String {
    val scheme = streamUrl.substringBefore("://", "").lowercase()
    return when (scheme) {
        "mega" -> "Órion"
        "gold" -> "Vega"
        "peliculaplay" -> "Sirius"
        "tvplay" -> "Altair"
        "tvvio" -> "Lyra"
        "ntctv" -> "Antares"
        "guirepo" -> "Polaris"
        "iracema" -> "Rigel"
        "pobreflix" -> "Capela"
        "seriesflix" -> "Deneb"
        "filmeflix" -> "Spica"
        "megafilmeshd1" -> "Fênix"
        "kingcine" -> "Castor"
        "fenix" -> "Pólux"
        "tokudrive" -> "Acrux"
        "retina" -> "Aldebarã"
        "nika" -> "Mimosa"
        "kydra" -> "Hadar"
        "embedmovies" -> "Régulo"
        "multicanais" -> "Bellatrix"
        "kairou" -> "Procyon"
        "rivo" -> "Arcturus"
        "anitube" -> "Canopus"
        "enif" -> "Enif"
        "alpheratz" -> "Alpheratz"
        // Rascunho antigo: youtube e Enif, dailymotion e Alpheratz.
        "fantomas" -> if (streamUrl.contains("://youtube/", true)) "Enif" else "Alpheratz"
        "http", "https" -> "Direto"
        "" -> "Direto"
        // Esquema novo de receita baixada mostra o astro dela; sem
        // receita, não entrega nome nenhum (nunca o esquema cru).
        else -> tv.own.owntv.core.resolvers.receita.AstrosReceitas.astro(scheme)
            ?: "Fonte"
    }
}

/** [rememberedUrl] first, the rest in their original order; unknown/absent = unchanged. */
fun <T> vodRememberedFirst(sources: List<T>, rememberedUrl: String?, urlOf: (T) -> String): List<T> {
    if (rememberedUrl.isNullOrBlank()) return sources
    val index = sources.indexOfFirst { urlOf(it) == rememberedUrl }
    if (index <= 0) return sources
    return listOf(sources[index]) + sources.filterIndexed { i, _ -> i != index }
}

/**
 * Verdict of one light source test: the scheme resolved (or was already a
 * playable URL) and the endpoint answered 2xx/3xx/405, or a ranged GET proved
 * bytes. Anything else — resolve failure, 4xx/5xx, no answer — is FAILED.
 * Pure so the fake-resolver flow is unit-testable without network.
 */
fun vodSourceTestVerdict(resolvedUrl: String?, httpCode: Int?): VodSourceTestState = when {
    resolvedUrl.isNullOrBlank() -> VodSourceTestState.FAILED
    httpCode == null -> VodSourceTestState.FAILED
    httpCode in 200..399 || httpCode == 405 -> VodSourceTestState.OK
    else -> VodSourceTestState.FAILED
}

/** One source test with an injected resolver/probe (the real ones in the VMs, fakes in tests). */
suspend fun vodTestSource(
    storedUrl: String,
    resolve: suspend (String) -> String?,
    probe: suspend (String) -> Int?,
): VodSourceTestState {
    val resolved = runCatching { resolve(storedUrl) }.getOrNull()
        ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        ?: return VodSourceTestState.FAILED
    val code = runCatching { probe(resolved) }.getOrNull()
    return vodSourceTestVerdict(resolved, code)
}

enum class VodSourceAudio { DUBBED, SUBTITLED }

data class VodSourceLabelParts(
    val audio: List<VodSourceAudio> = emptyList(),
    val quality: String? = null,
)

/**
 * Audio/quality a source DECLARES, parsed from its label. Nothing is invented: a label
 * without an audio token yields no audio, and likewise for quality. A `mega://` URL's own
 * `audio=dub|leg` counts as declared too — rows synced before labels existed carry the
 * audio only there.
 */
fun vodSourceLabelParts(option: VodSourceOption): VodSourceLabelParts {
    val label = option.declaredLabel?.takeIf { it.isNotBlank() }
        ?: megaAudioLabel(option.streamUrl)
        ?: return VodSourceLabelParts()
    val audio = buildList {
        if (DUB_REGEX.containsMatchIn(label)) add(VodSourceAudio.DUBBED)
        if (LEG_REGEX.containsMatchIn(label)) add(VodSourceAudio.SUBTITLED)
    }
    // Normalized token ("720p", "hd", "4k"); the display text is a string resource.
    val quality = QUALITY_REGEX.find(label)?.value?.let { raw ->
        when (val token = raw.lowercase().replace(Regex("\\s+"), " ")) {
            "full hd" -> "fhd"
            else -> token
        }
    }
    return VodSourceLabelParts(audio, quality)
}

private val DUB_REGEX = Regex("(?i)\\b(dub|dublado|dublada)\\b")
private val LEG_REGEX = Regex("(?i)\\b(leg|legendado|legendada)\\b")
private val QUALITY_REGEX = Regex(
    "(?i)\\b(2160p|1440p|1080p|720p|576p|480p|360p|240p|4k|uhd|fhd|full\\s+hd|hd|sd)\\b",
)

/** `mega://<id>?audio=dub|leg` → "dub"/"leg"; any other URL/audio → null.
 *  gold:// and pobreflix://|seriesflix:// declare audio in the same parameter. */
private fun megaAudioLabel(url: String): String? {
    val audioSchemes = listOf("mega://", "gold://", "pobreflix://", "seriesflix://")
    if (audioSchemes.none { url.startsWith(it, ignoreCase = true) }) return null
    val query = url.substringAfter('?', "")
    return query.split('&').firstNotNullOfOrNull { pair ->
        val (key, value) = pair.split('=', limit = 2).let { it[0] to it.getOrNull(1) }
        value?.lowercase()?.takeIf { key.equals("audio", ignoreCase = true) && (it == "dub" || it == "leg") }
    }
}

/**
 * Failover order after the user picks source [chosenIndex] of [count]: the sources after
 * it first, then wrap to the ones before it — every other source stays reachable, in the
 * list's own order, and the picked one is never retried.
 */
/**
 * Sources automatic failover may walk through in one play, the picked one included.
 * Candidates were unbounded (every twin in every playlist), and each dead one costs a
 * resolve + an open verdict, so a title with many dead reserves spun for many minutes
 * before the honest error. Four bounds that walk; the full list stays pickable by hand
 * on the details page / in the player, and a manual pick starts a fresh walk.
 */
const val MAX_AUTO_FAILOVER_SOURCES = 4

/** True while automatic failover may still take another reserve: [reservesTaken] so far. */
fun vodAutoFailoverAllowed(reservesTaken: Int): Boolean =
    reservesTaken < MAX_AUTO_FAILOVER_SOURCES - 1

fun vodFailoverOrderAfter(count: Int, chosenIndex: Int): List<Int> {
    if (count <= 1 || chosenIndex !in 0 until count) return emptyList()
    return (chosenIndex + 1 until count) + (0 until chosenIndex)
}

/**
 * The one line a source is known by, in the player and on the details page alike:
 * just its audio — "Dublado", "Legendado" — with reserves marked "Reserva | Dublado".
 * Audio the list never declared (and a mega:// parameter cannot supply) is not
 * invented: the row reads "Principal", or plain "Reserva" for a reserve.
 */
@Composable
fun vodSourceLabel(option: VodSourceOption): String {
    val audio = vodSourceLabelParts(option).audio.map { audio ->
        stringResource(
            when (audio) {
                VodSourceAudio.DUBBED -> R.string.night_vod_source_dubbed
                VodSourceAudio.SUBTITLED -> R.string.night_vod_source_subtitled
            },
        )
    }
    val separator = stringResource(R.string.night_vod_source_separator)
    val parts = buildList {
        if (option.isReserve) add(stringResource(R.string.night_vod_source_reserve))
        add(vodSourceOrigin(option.streamUrl))
        addAll(audio)
        if (option.remembered) add(stringResource(R.string.night_vod_source_worked))
    }
    return parts.joinToString(separator)
}
