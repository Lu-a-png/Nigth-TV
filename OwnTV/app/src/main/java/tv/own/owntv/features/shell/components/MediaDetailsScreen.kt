package tv.own.owntv.features.shell.components

import tv.own.owntv.ui.theme.stageTone
import tv.own.owntv.ui.theme.LocalStagePalette
import androidx.compose.runtime.Immutable

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import tv.own.owntv.R
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.stageText
import tv.own.owntv.ui.theme.mpxSp
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.components.trapAllFocusExit
import tv.own.owntv.ui.theme.gradientWash

/**
 * Read-only, already-merged data for the [MediaDetailsScreen] window. The caller applies the
 * provider/TMDB merge and builds image.tmdb.org URLs, so this window is source-agnostic and reused for
 * movie / series / episode.
 */
@Immutable
data class MediaDetailsUi(
    val title: String,
    val subtitle: String? = null,       // e.g. "S2 · E5 · aired 2019-04-14"
    val backdropUrl: String? = null,    // 16:9 hero
    val logoUrl: String? = null,        // title-logo artwork; null means "draw the title as text"
    val posterUrl: String? = null,      // 2:3 poster (or 16:9 still for episodes)
    val metaLine: String = "",          // "2026 · ★ 7.6 · 2h 10m"
    val yearLine: String = "",          // phone header line 1: "1979 • ★ 3,9" (real data only)
    val durationLine: String = "",      // phone header line 2: "1h 37min · 12 anos" (real data only)
    val genres: List<String> = emptyList(),
    val plot: String? = null,
    val cast: List<tv.own.owntv.core.metadata.CastMember> = emptyList(),
)

/**
 * TMDB details as a Stage page in its own full-screen window: the backdrop edge to edge,
 * fading into the page, then the eyebrow (episode line), the title 64/800, the meta line, genres as
 * tags, the overview and the cast. Purely for reading: **Up/Down scroll, Back exits, nothing is
 * selectable** — the page owns focus and turns Up/Down into a scroll, so the D-pad cannot leak behind.
 *
 * With [sources] + [onPlaySource] (movie/episode details) a selectable source list joins the
 * page below the cast: Down scrolls as before, and at the bottom of the scroll Down steps
 * onto the first source; Up/Down then move between sources, OK plays the focused one, Up
 * from the first source returns to the page scroll, and Back still exits from anywhere.
 * Without sources the page is exactly the read-only one (Home, series).
 */
@Composable
fun MediaDetailsScreen(
    details: MediaDetailsUi,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    /** Estilo celular only: Watch / Seasons and episodes. Null keeps the page read-only. */
    onWatch: (() -> Unit)? = null,
    watchLabelRes: Int = R.string.night_phone_watch,
    isFavorite: Boolean? = null,
    onToggleFavorite: (() -> Unit)? = null,
    sourceLabel: String? = null,
    /** Playable sources in failover order; empty (or no [onPlaySource]) = no source list. */
    sources: List<VodSourceOption> = emptyList(),
    /** Play through source index (into [sources]). */
    onPlaySource: ((Int) -> Unit)? = null,
    /** Light-test the given source indices without playing; [onEach] reports live. */
    onTestSources: (suspend (List<Int>, (Int, VodSourceTestState) -> Unit) -> Unit)? = null,
    /** The remembered source failed: caller drops its seal. */
    onRememberedSourceFailed: ((Int) -> Unit)? = null,
    /** Saved resume point (phone details): position/duration in ms, 0 = none. */
    progressPositionMs: Long = 0,
    progressDurationMs: Long = 0,
    onWatchFromStart: (() -> Unit)? = null,
    /** Phone details loading skeleton / load error with retry. */
    loading: Boolean = false,
    loadError: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    // Estilo celular portrait: touch details with Watch/favourite/source; TV body untouched.
    if (tv.own.owntv.isNightPhonePortrait()) {
        tv.own.owntv.NightPhoneMediaDetails(
            details, onExit, onWatch, watchLabelRes, isFavorite, onToggleFavorite, sourceLabel,
            sources, onPlaySource, onTestSources, onRememberedSourceFailed,
            progressPositionMs, progressDurationMs, onWatchFromStart,
            loading, loadError, onRetry, modifier,
        )
        return
    }
    val scroll = rememberScrollState()
    val focus = remember { FocusRequester() }
    val firstSourceFocus = remember { FocusRequester() }
    // True while a source row holds focus: the page must not eat Up/Down then — focus
    // search moves between the rows (and the first row's Up hands focus back to the page).
    var focusedSource by remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val step = 260f
    val hasSources = sources.isNotEmpty() && onPlaySource != null
    var testStates by remember(sources) {
        androidx.compose.runtime.mutableStateOf<List<VodSourceTestState>>(emptyList())
    }
    var testing by remember(sources) { androidx.compose.runtime.mutableStateOf(false) }
    val onKey: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = onKey@{ e ->
        // Back is taken here: on the page's own focus node it would otherwise be spent as a focus exit,
        // which the trap cancels, and the window would never close. Closed on release.
        // It also bubbles up from a focused source row, so Back exits from there too.
        if (e.key == Key.Back) {
            if (e.type == KeyEventType.KeyUp) onExit()
            return@onKey true
        }
        if (focusedSource != null) return@onKey false
        if (e.type != KeyEventType.KeyDown) return@onKey false
        when (e.key) {
            Key.DirectionDown -> {
                // At (or within one step of) the bottom, Down steps onto the sources
                // instead of scrolling nowhere; focus brings the row into view.
                if (hasSources && scroll.maxValue != Int.MAX_VALUE &&
                    scroll.value >= scroll.maxValue - step
                ) {
                    runCatching { firstSourceFocus.requestFocus() }
                } else {
                    scope.launch { scroll.animateScrollBy(step) }
                }
                true
            }
            Key.DirectionUp -> { scope.launch { scroll.animateScrollBy(-step) }; true }
            else -> false
        }
    }
    val page = stageTone(Color(0xFF070B0E), LocalStagePalette.current.page)
    tv.own.owntv.ui.components.OwnTVPopup(onDismissRequest = onExit, stageLayout = true, stageScaled = false) {
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { focus.requestFocus() } }
        Box(modifier.fillMaxSize().background(page).trapAllFocusExit()) {
            if (!details.backdropUrl.isNullOrBlank()) {
                AsyncImage(
                    model = details.backdropUrl, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                )
            }
                        // A light picture still has to carry white text: a general dim, then the fade into the page.
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(page.copy(alpha = 0.35f)))
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).gradientWash(vertical = true, 0.2f to Color.Transparent, 0.8f to page))
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).gradientWash(vertical = false, 0f to page.copy(alpha = 0.85f), 0.6f to Color.Transparent))
            Column(
                Modifier.fillMaxSize().focusRequester(focus).onKeyEvent(onKey).focusable().verticalScroll(scroll)
                    .padding(start = 120.mpx, end = 120.mpx, top = 300.mpx, bottom = 80.mpx),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(36.mpx), verticalAlignment = Alignment.Bottom) {
                    if (!details.posterUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = details.posterUrl, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.width(220.mpx).aspectRatio(2f / 3f).clip(RoundedCornerShape(20.mpx)),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        if (!details.subtitle.isNullOrBlank()) {
                            Text(details.subtitle, style = stageText(18, 800, 0.08.em), color = stageAccent.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(details.title, style = stageText(64, 800, (-1.5).mpxSp), color = StageColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.mpx))
                        if (details.metaLine.isNotBlank()) {
                            Text(details.metaLine, style = stageText(22, 600), color = StageColors.ItemText, modifier = Modifier.padding(top = 12.mpx))
                        }
                        if (details.genres.isNotEmpty()) {
                            FlowRow(Modifier.padding(top = 16.mpx), horizontalArrangement = Arrangement.spacedBy(10.mpx), verticalArrangement = Arrangement.spacedBy(10.mpx)) {
                                details.genres.forEach { tv.own.owntv.ui.stage.StageTag(it) }
                            }
                        }
                    }
                }
                if (!details.plot.isNullOrBlank()) {
                    DetailsLabel(stringResource(R.string.content_media_overview))
                    Text(details.plot, style = stageText(21, 400).copy(lineHeight = (21 * 1.55f).mpxSp), color = StageColors.ItemText, modifier = Modifier.widthIn(max = 1300.mpx))
                }
                if (details.cast.isNotEmpty()) {
                    DetailsLabel(stringResource(R.string.content_media_cast))
                    CastGrid(details.cast)
                }
                if (hasSources) {
                    DetailsLabel(stringResource(R.string.night_vod_sources))
                    Text(
                        stringResource(R.string.night_vod_sources_hint_tv),
                        style = stageText(16, 600), color = StageColors.Dim,
                        modifier = Modifier.padding(bottom = 16.mpx),
                    )
                    if (onTestSources != null) {
                        tv.own.owntv.ui.stage.StageButton(
                            text = stringResource(
                                if (testing) R.string.night_vod_source_testing
                                else R.string.night_vod_sources_test,
                            ),
                            onClick = {
                                if (!testing) {
                                    testing = true
                                    testStates = sources.map { VodSourceTestState.TESTING }
                                    scope.launch {
                                        runCatching {
                                            onTestSources(sources.indices.toList()) { index, state ->
                                                testStates = testStates.toMutableList()
                                                    .also { if (index in it.indices) it[index] = state }
                                            }
                                        }.onFailure {
                                            testStates = sources.map { VodSourceTestState.FAILED }
                                        }
                                        testing = false
                                    }
                                }
                            },
                            height = 60.mpx,
                            textSize = 20,
                            modifier = Modifier.widthIn(min = 560.mpx).padding(bottom = 12.mpx),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(12.mpx)) {
                        sources.forEachIndexed { index, source ->
                            tv.own.owntv.ui.stage.StageButton(
                                text = vodSourceLabel(source) + when (testStates.getOrNull(index)) {
                                    VodSourceTestState.OK -> " · " + stringResource(R.string.night_vod_source_test_ok)
                                    VodSourceTestState.FAILED -> " · " + stringResource(R.string.night_vod_source_test_failed)
                                    VodSourceTestState.TESTING -> " · " + stringResource(R.string.night_vod_source_testing)
                                    else -> ""
                                },
                                onClick = { onPlaySource?.invoke(index) },
                                height = 60.mpx,
                                textSize = 20,
                                modifier = Modifier.widthIn(min = 560.mpx)
                                    .then(
                                        if (index == 0) Modifier.focusRequester(firstSourceFocus)
                                        else Modifier,
                                    )
                                    .onFocusChanged {
                                        // By index: losing focus to the next row must not
                                        // clear the state the next row just set.
                                        if (it.isFocused) focusedSource = index
                                        else if (focusedSource == index) focusedSource = null
                                    }
                                    .onPreviewKeyEvent { e ->
                                        // Up from the first source returns to the page scroll;
                                        // every other direction is plain focus search.
                                        if (index == 0 && e.key == Key.DirectionUp &&
                                            e.type == KeyEventType.KeyDown
                                        ) {
                                            focusedSource = null
                                            runCatching { focus.requestFocus() }
                                            true
                                        } else {
                                            false
                                        }
                                    },
                            )
                        }
                    }
                }
                Text(stringResource(R.string.content_media_press_back), style = stageText(16, 600), color = StageColors.Dim, modifier = Modifier.padding(top = 40.mpx))
            }
        }
    }
}

/** A section label on the details page ("OVERVIEW", "CAST"): 15/800 caps, dim. */
@Composable
private fun DetailsLabel(text: String) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Text(text.uppercase(locale), style = stageText(15, 800, 0.13.em), color = StageColors.Dim, modifier = Modifier.padding(top = 44.mpx, bottom = 14.mpx))
}

/**
 * Cast as photo + name cards that wrap onto as many lines as needed.
 *
 * Non-focusable by design: the page is scroll-only with no inner focus targets (it owns focus and turns
 * Up/Down into a scroll), so a focusable row would break its D-pad model. Wrapping instead of scrolling
 * sideways keeps every credited actor reachable with the same Up/Down that scrolls the rest.
 *
 * The photos come straight from TMDB's image CDN, which needs no API key and does not touch the metadata
 * service, so showing them costs nothing against anyone's allowance.
 */
@Composable
private fun CastGrid(cast: List<tv.own.owntv.core.metadata.CastMember>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(28.mpx), verticalArrangement = Arrangement.spacedBy(24.mpx)) {
        cast.forEach { member ->
            Column(Modifier.width(132.mpx), horizontalAlignment = Alignment.CenterHorizontally) {
                val photo = tv.own.owntv.core.metadata.MetadataImages.profile(member.profilePath)
                Box(
                    Modifier.size(112.mpx).clip(RoundedCornerShape(56.mpx)).background(StageColors.Ink.copy(alpha = 0.06f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (photo != null) {
                        AsyncImage(model = photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        // Plenty of credited actors have no TMDB photo; initials read better than a gap.
                        Text(
                            member.name.split(' ').mapNotNull { it.firstOrNull() }.take(2).joinToString("").uppercase(),
                            style = stageText(26, 800), color = StageColors.Muted,
                        )
                    }
                }
                Text(
                    member.name, style = stageText(16, 600), color = StageColors.ItemText,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 10.mpx),
                )
            }
        }
    }
}

