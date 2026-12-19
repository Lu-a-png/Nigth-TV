package tv.own.owntv.features.shell.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource
import tv.own.owntv.R

/**
 * One playable source of a movie/episode as the details page shows it: the representative
 * first, then its reserve sources in failover order. [streamUrl] is carried only to derive
 * the generic kind (HLS/MP4/…) — it is never rendered, so no URL or token reaches the screen.
 * [declaredLabel] is what the list itself declared for this source ("720p", "dub",
 * "HD · leg"), or null when it said nothing; audio/quality are shown only when declared.
 */
@Immutable
data class VodSourceOption(
    val declaredLabel: String?,
    val streamUrl: String,
    val manifestType: String? = null,
)

enum class VodSourceAudio { DUBBED, SUBTITLED }

/** Generic origin of a source, from its scheme/container only. Null kind = not shown. */
enum class VodSourceKind { HLS, DASH, MP4, MKV, WEBM, AVI, MOV, TS, ON_DEVICE }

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

/** `mega://<id>?audio=dub|leg` → "dub"/"leg"; any other URL/audio → null. */
private fun megaAudioLabel(url: String): String? {
    if (!url.startsWith("mega://", ignoreCase = true)) return null
    val query = url.substringAfter('?', "")
    return query.split('&').firstNotNullOfOrNull { pair ->
        val (key, value) = pair.split('=', limit = 2).let { it[0] to it.getOrNull(1) }
        value?.lowercase()?.takeIf { key.equals("audio", ignoreCase = true) && (it == "dub" || it == "leg") }
    }
}

/**
 * Generic kind of [option]: a declared manifest wins, then the container extension, then
 * the `/m3u8/` path segment some hosts use instead of an extension. `mega://` resolves on
 * the device itself. Anything unrecognized (extensionless Xtream/Stalker/Jellyfin) is null
 * and simply not shown — never guessed.
 */
fun vodSourceKind(option: VodSourceOption): VodSourceKind? {
    if (option.streamUrl.startsWith("mega://", ignoreCase = true)) return VodSourceKind.ON_DEVICE
    when (option.manifestType?.trim()?.lowercase()) {
        "hls" -> return VodSourceKind.HLS
        "mpd" -> return VodSourceKind.DASH
    }
    val path = option.streamUrl.substringBefore('?').substringBefore('#').lowercase()
    if ("/m3u8/" in path) return VodSourceKind.HLS
    return when (path.substringAfterLast('.', "")) {
        "m3u8" -> VodSourceKind.HLS
        "mpd" -> VodSourceKind.DASH
        "mp4", "m4v" -> VodSourceKind.MP4
        "mkv" -> VodSourceKind.MKV
        "webm" -> VodSourceKind.WEBM
        "avi" -> VodSourceKind.AVI
        "mov" -> VodSourceKind.MOV
        "ts", "m2ts" -> VodSourceKind.TS
        else -> null
    }
}

/**
 * Failover order after the user picks source [chosenIndex] of [count]: the sources after
 * it first, then wrap to the ones before it — every other source stays reachable, in the
 * list's own order, and the picked one is never retried.
 */
fun vodFailoverOrderAfter(count: Int, chosenIndex: Int): List<Int> {
    if (count <= 1 || chosenIndex !in 0 until count) return emptyList()
    return (chosenIndex + 1 until count) + (0 until chosenIndex)
}

/** "Fonte 1", "Fonte 2", … — the source's position in the failover order. */
@Composable
fun vodSourceTitle(index: Int): String = stringResource(R.string.night_vod_source_number, index + 1)

/**
 * The readable detail line of a source ("Dublado · 720p · MP4"), or null when nothing is
 * known about it beyond its number. Only declared audio/quality appear.
 */
@Composable
fun vodSourceDetail(option: VodSourceOption): String? {
    val parts = vodSourceLabelParts(option)
    val texts = buildList {
        parts.audio.forEach { audio ->
            add(
                stringResource(
                    when (audio) {
                        VodSourceAudio.DUBBED -> R.string.night_vod_source_dubbed
                        VodSourceAudio.SUBTITLED -> R.string.night_vod_source_subtitled
                    },
                ),
            )
        }
        parts.quality?.let { quality ->
            add(
                when (quality) {
                    "4k" -> stringResource(R.string.night_vod_quality_4k)
                    "uhd" -> stringResource(R.string.night_vod_quality_uhd)
                    "fhd" -> stringResource(R.string.night_vod_quality_fhd)
                    "hd" -> stringResource(R.string.night_vod_quality_hd)
                    "sd" -> stringResource(R.string.night_vod_quality_sd)
                    else -> quality // "720p" and friends: a number, same in every locale
                },
            )
        }
        vodSourceKind(option)?.let { kind ->
            add(
                stringResource(
                    when (kind) {
                        VodSourceKind.HLS -> R.string.night_vod_source_kind_hls
                        VodSourceKind.DASH -> R.string.night_vod_source_kind_dash
                        VodSourceKind.MP4 -> R.string.night_vod_source_kind_mp4
                        VodSourceKind.MKV -> R.string.night_vod_source_kind_mkv
                        VodSourceKind.WEBM -> R.string.night_vod_source_kind_webm
                        VodSourceKind.AVI -> R.string.night_vod_source_kind_avi
                        VodSourceKind.MOV -> R.string.night_vod_source_kind_mov
                        VodSourceKind.TS -> R.string.night_vod_source_kind_ts
                        VodSourceKind.ON_DEVICE -> R.string.night_vod_source_on_device
                    },
                ),
            )
        }
    }
    return texts.takeIf { it.isNotEmpty() }
        ?.joinToString(stringResource(R.string.content_metadata_separator))
}
