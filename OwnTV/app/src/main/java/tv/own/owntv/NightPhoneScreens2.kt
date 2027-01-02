package tv.own.owntv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel
import tv.own.owntv.core.content.SearchIntent
import tv.own.owntv.core.content.SearchKind
import tv.own.owntv.core.content.SearchResults
import tv.own.owntv.core.database.dao.ChannelSearchResult
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.database.entity.MovieEntity
import tv.own.owntv.core.database.entity.SeriesEntity
import tv.own.owntv.core.epg.displayLogoUrl
import tv.own.owntv.core.live.LiveKey
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.sports.WatchTier
import tv.own.owntv.features.downloads.recordingWhen
import tv.own.owntv.features.epg.EpgMessage
import tv.own.owntv.features.epg.EpgViewModel
import tv.own.owntv.features.home.timeLeftText
import tv.own.owntv.features.live.LiveViewModel
import tv.own.owntv.features.live.displayLabel
import tv.own.owntv.features.more.HistoryEntry
import tv.own.owntv.features.more.MoreCountsViewModel
import tv.own.owntv.features.search.SearchViewModel
import tv.own.owntv.features.shell.components.MediaDetailsUi
import tv.own.owntv.features.sports.ChannelSearch
import tv.own.owntv.features.sports.SportsViewModel
import tv.own.owntv.features.sports.clockText
import tv.own.owntv.features.sports.leagueName
import tv.own.owntv.features.sports.qualityTag
import tv.own.owntv.features.sports.scoreText
import tv.own.owntv.ui.components.ChannelLogoTile
import java.text.DateFormat
import java.util.Date

/**
 * Estilo celular portrait screens, items 3/4/5/9/10 (Search, match page, Guide, History,
 * movie/series details). Same dark-card/chip style as [NightPhoneLive] and friends; every
 * screen reuses the existing view model and callbacks of its TV counterpart, so kids/sealed
 * filtering, grouping, quarantine order and playback routing are the ones already in use.
 * Only composed behind [isNightPhonePortrait] — TV, landscape and other layouts never see them.
 */

private val P2Bg = Color(0xFF0A1424)
private val P2Card = Color(0xFF14263F)
private val P2Accent = Color(0xFF38BDF8)
private val P2Amber = Color(0xFFF59E0B)
private val P2Muted = Color(0xFF9FB3C8)
private val P2Danger = Color(0xFFF87171)

@Composable
private fun P2Title(text: String, iconRes: Int, accent: Color = P2Accent) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
        Image(painterResource(iconRes), null, Modifier.size(26.dp), colorFilter = ColorFilter.tint(accent))
        Spacer(Modifier.width(10.dp))
        androidx.tv.material3.Text(text, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun P2SearchField(query: String, onQuery: (String) -> Unit, placeholderRes: Int) {
    val keyboard = LocalSoftwareKeyboardController.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.10f)).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Image(painterResource(R.drawable.ic_night_search), null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(P2Muted))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                androidx.tv.material3.Text(stringResource(placeholderRes), color = P2Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                cursorBrush = SolidColor(P2Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.14f))
                    .clickable { onQuery("") }.padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                androidx.tv.material3.Text(stringResource(R.string.common_clear), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun P2Chip(
    label: String,
    selected: Boolean,
    accent: Color = P2Accent,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (selected) accent else Color.White.copy(alpha = 0.12f))
            .clickable(enabled = enabled) { onClick() }.padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        androidx.tv.material3.Text(
            label,
            color = if (selected) Color(0xFF08111F) else Color.White,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun P2Empty(text: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        androidx.tv.material3.Text(text, color = P2Muted, fontSize = 15.sp)
    }
}

@Composable
private fun P2WatchButton(label: String, accent: Color = P2Accent, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
            .background(if (enabled) accent else Color.White.copy(alpha = 0.14f))
            .clickable(enabled = enabled) { onClick() }.padding(vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            tv.own.owntv.ui.components.OwnTVIcon(
                tv.own.owntv.ui.components.OwnTVIcon.PLAY,
                if (enabled) Color(0xFF08111F) else P2Muted,
                Modifier.size(18.dp),
                filled = true,
            )
            Spacer(Modifier.width(8.dp))
            androidx.tv.material3.Text(
                label,
                color = if (enabled) Color(0xFF08111F) else P2Muted,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun P2Progress(fraction: Float, accent: Color = P2Accent) {
    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(99.dp)).background(Color.White.copy(alpha = 0.15f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(5.dp).background(accent))
    }
}

@Composable
private fun P2Poster(url: String?, iconRes: Int, width: Int = 46, height: Int = 64) {
    Box(
        Modifier.width(width.dp).height(height.dp).clip(RoundedCornerShape(10.dp)).background(P2Bg),
        contentAlignment = Alignment.Center,
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Image(painterResource(iconRes), null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(P2Muted))
        }
    }
}

@Composable
private fun P2ChannelLogo(channel: ChannelEntity, size: Int = 52) {
    ChannelLogoTile(logoUrl = channel.displayLogoUrl, modifier = Modifier.size(size.dp), fill = Color.Transparent) {
        Image(painterResource(R.drawable.ic_night_tv), null, Modifier.size(26.dp), colorFilter = ColorFilter.tint(P2Muted))
    }
}

private fun p2Time(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

/** The programme on at [now] and the next one after it, from one channel's guide row. Pure: unit-testable. */
internal fun nightPhoneNowNext(
    programmes: List<EpgProgrammeEntity>?,
    now: Long,
): Pair<EpgProgrammeEntity?, EpgProgrammeEntity?> {
    if (programmes.isNullOrEmpty()) return null to null
    val sorted = programmes.sortedBy { it.startMs }
    val current = sorted.firstOrNull { now in it.startMs until it.stopMs }
    val next = sorted.firstOrNull { it.startMs > now && it.startMs >= (current?.stopMs ?: now) }
        ?: sorted.firstOrNull { it.startMs > now }
    return current to next
}

/** How far through [startMs]..[stopMs] [now] is, 0..1; a zero/negative span reads as 0. Pure: unit-testable. */
internal fun nightPhoneProgress(startMs: Long, stopMs: Long, now: Long): Float {
    val span = stopMs - startMs
    if (span <= 0) return 0f
    return ((now - startMs).toFloat() / span).coerceIn(0f, 1f)
}

// ---------------------------------------------------------------------------------------------
// Item 3 — Search: fixed field, Tudo/Canais/Filmes/Séries tabs, grouped sources, recents.
// ---------------------------------------------------------------------------------------------

private enum class P2SearchTab { ALL, CHANNELS, MOVIES, SERIES }

private sealed interface P2SearchRow {
    val key: String
    data class Heading(val text: String, override val key: String) : P2SearchRow
    data class Group(val label: String, val count: Int, val iconRes: Int, override val key: String) : P2SearchRow
    data class Channel(val row: ChannelSearchResult, val indent: Boolean) : P2SearchRow {
        override val key = "c${row.channel.id}"
    }
    data class Programme(val channel: ChannelEntity, val programme: EpgProgrammeEntity) : P2SearchRow {
        override val key = "p${programme.id}-${channel.id}"
    }
    data class Movie(val movie: MovieEntity, val indent: Boolean) : P2SearchRow {
        override val key = "m${movie.id}"
    }
    data class Series(val series: SeriesEntity, val indent: Boolean) : P2SearchRow {
        override val key = "s${series.id}"
    }
}

/**
 * Phone search over the same [SearchViewModel] the TV screen uses: the reader behind it already
 * applies the kids filter, hidden/sealed categories and renames, and the grouping below is the
 * TV screen's own rule (same name = one expandable row, available sources before quarantined
 * ones, series only group when season+episode counts match). Tapping a result goes to it through
 * the shell callbacks, exactly like OK on the TV. No preview decoder is started here (weak RAM).
 */
@Composable
internal fun NightPhoneSearch(
    vm: SearchViewModel,
    liveVm: LiveViewModel,
    onGoToChannel: (ChannelEntity) -> Unit,
    onGoToMovie: (MovieEntity) -> Unit,
    onOpenSeries: (SeriesEntity) -> Unit,
    returnToHomeOnBack: Boolean,
    onReturnToHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val query by vm.query.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val curated by vm.curatedResults.collectAsStateWithLifecycle()
    val intent by vm.intent.collectAsStateWithLifecycle()
    val recent by vm.recentSearches.collectAsStateWithLifecycle()
    val kinds by vm.kinds.collectAsStateWithLifecycle()
    val marks by vm.playlistMarks.collectAsStateWithLifecycle()
    val categoryNames by vm.categoryNames.collectAsStateWithLifecycle()
    val seriesCounts by vm.seriesCounts.collectAsStateWithLifecycle()
    val nowPlaying by liveVm.nowPlaying.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(P2SearchTab.ALL) }
    var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }
    // A leftover multi-kind filter from the TV screen would silently hide kinds under "Tudo":
    // normalise it to the single tab the phone shows.
    LaunchedEffect(Unit) {
        tab = when (kinds) {
            setOf(SearchKind.LIVE) -> P2SearchTab.CHANNELS
            setOf(SearchKind.MOVIES) -> P2SearchTab.MOVIES
            setOf(SearchKind.SERIES) -> P2SearchTab.SERIES
            else -> P2SearchTab.ALL
        }
        if (tab == P2SearchTab.ALL && kinds.isNotEmpty()) vm.clearKinds()
    }
    fun pickTab(t: P2SearchTab) {
        tab = t
        when (t) {
            P2SearchTab.ALL -> vm.clearKinds()
            P2SearchTab.CHANNELS -> vm.showOnly(SearchKind.LIVE)
            P2SearchTab.MOVIES -> vm.showOnly(SearchKind.MOVIES)
            P2SearchTab.SERIES -> vm.showOnly(SearchKind.SERIES)
        }
    }

    val searching = query.trim().length >= 2
    val showingResults = searching || intent != null
    val shown = if (searching) results.only(kinds) else curated
    val sep = stringResource(R.string.night_phone_separator)

    BackHandler(enabled = returnToHomeOnBack || query.isNotBlank() || intent != null) {
        // Clear first, leave second: Back never throws the typed search away in one press.
        if (query.isNotBlank() || intent != null) {
            vm.setQuery("")
            vm.setIntent(null)
            pickTab(P2SearchTab.ALL)
        } else if (returnToHomeOnBack) {
            onReturnToHome()
        }
    }

    LaunchedEffect(shown.channels.map { it.channel.id }) {
        liveVm.ensureNowPlaying(shown.channels.map { it.channel })
    }

    val liveLabel = stringResource(R.string.common_nav_live_tv)
    val moviesLabel = stringResource(R.string.common_nav_movies)
    val seriesLabel = stringResource(R.string.common_nav_series)
    val onTvLabel = stringResource(R.string.search_on_tv)
    val rows = remember(shown, expanded, seriesCounts, liveLabel, moviesLabel, seriesLabel, onTvLabel) {
        buildList<P2SearchRow> {
            if (shown.channels.isNotEmpty()) {
                add(P2SearchRow.Heading(liveLabel + sep + shown.channels.size, "h-live"))
                val byId = shown.channels.associateBy { it.channel.id }
                NightSearchGroups.channelGroups(shown.channels.map { it.channel }).forEach { group ->
                    if (group.size == 1) {
                        add(P2SearchRow.Channel(byId.getValue(group[0].id), indent = false))
                    } else {
                        val gkey = "g-" + (NightChannelGroups.groupKey(group[0]) ?: group[0].id.toString())
                        add(P2SearchRow.Group(ProviderTags.parse(group[0].name).name, group.size, R.drawable.ic_night_tv, gkey))
                        if (gkey in expanded) {
                            // Available sources first, quarantined ones last — the TV order.
                            group.sortedBy { NightSourceHealth.isQuarantined(context, it.id) }
                                .forEach { add(P2SearchRow.Channel(byId.getValue(it.id), indent = true)) }
                        }
                    }
                }
            }
            if (shown.programmes.isNotEmpty()) {
                add(P2SearchRow.Heading(onTvLabel + sep + shown.programmes.size, "h-ontv"))
                shown.programmes.forEach { add(P2SearchRow.Programme(it.channel, it.programme)) }
            }
            if (shown.movies.isNotEmpty()) {
                add(P2SearchRow.Heading(moviesLabel + sep + shown.movies.size, "h-movies"))
                NightSearchGroups.movieGroups(shown.movies)
                    .forEach { group ->
                        if (group.size == 1) {
                            add(P2SearchRow.Movie(group[0], indent = false))
                        } else {
                            val gkey = "gm-" + group[0].id
                            add(P2SearchRow.Group(group[0].name, group.size, R.drawable.ic_night_movies, gkey))
                            if (gkey in expanded) group.forEach { add(P2SearchRow.Movie(it, indent = true)) }
                        }
                    }
            }
            if (shown.series.isNotEmpty()) {
                add(P2SearchRow.Heading(seriesLabel + sep + shown.series.size, "h-series"))
                NightSearchGroups.seriesGroups(shown.series, seriesCounts)
                    .forEach { group ->
                    if (group.size == 1) {
                        add(P2SearchRow.Series(group[0], indent = false))
                    } else {
                        val gkey = "gs-" + group[0].id
                        add(P2SearchRow.Group(group[0].name, group.size, R.drawable.ic_night_series, gkey))
                        if (gkey in expanded) group.forEach { add(P2SearchRow.Series(it, indent = true)) }
                    }
                }
            }
        }
    }

    fun go(row: P2SearchRow) {
        vm.lastFocusKey = row.key
        vm.rememberCurrentQuery()
        when (row) {
            is P2SearchRow.Channel -> onGoToChannel(row.row.channel)
            is P2SearchRow.Programme -> onGoToChannel(row.channel)
            is P2SearchRow.Movie -> onGoToMovie(row.movie)
            is P2SearchRow.Series -> onOpenSeries(row.series)
            else -> Unit
        }
    }

    Column(modifier.fillMaxSize().background(P2Bg)) {
        P2Title(stringResource(R.string.search_title), R.drawable.ic_night_search)
        P2SearchField(query, vm::setQuery, R.string.night_phone_search)
        if (searching) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { P2Chip(stringResource(R.string.night_phone_search_all), tab == P2SearchTab.ALL) { pickTab(P2SearchTab.ALL) } }
                item { P2Chip(liveLabel + sep + results.count(SearchKind.LIVE), tab == P2SearchTab.CHANNELS) { pickTab(P2SearchTab.CHANNELS) } }
                item { P2Chip(moviesLabel + sep + results.count(SearchKind.MOVIES), tab == P2SearchTab.MOVIES) { pickTab(P2SearchTab.MOVIES) } }
                item { P2Chip(seriesLabel + sep + results.count(SearchKind.SERIES), tab == P2SearchTab.SERIES) { pickTab(P2SearchTab.SERIES) } }
            }
        } else {
            Spacer(Modifier.height(12.dp))
        }

        when {
            !showingResults -> LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(SearchIntent.entries, key = { it.name }) { i ->
                            P2Chip(
                                stringResource(
                                    when (i) {
                                        SearchIntent.CONTINUE -> R.string.search_continue
                                        SearchIntent.UNWATCHED -> R.string.search_unwatched
                                        SearchIntent.CHANNELS -> R.string.search_channels
                                    },
                                ),
                                selected = false,
                            ) { vm.setIntent(i) }
                        }
                    }
                }
                if (recent.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
                            androidx.tv.material3.Text(
                                stringResource(R.string.search_recent),
                                color = P2Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            androidx.tv.material3.Text(
                                stringResource(R.string.search_clear_recent),
                                color = P2Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { vm.clearRecentSearches() }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                    items(recent, key = { it }) { term ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(P2Card)
                                .clickable { vm.setQuery(term) }.padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Image(painterResource(R.drawable.ic_night_clock), null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(P2Muted))
                            Spacer(Modifier.width(12.dp))
                            androidx.tv.material3.Text(term, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else {
                    item { P2Empty(stringResource(R.string.night_phone_search_hint)) }
                }
            }
            shown.isEmpty -> Column(Modifier.padding(24.dp)) {
                androidx.tv.material3.Text(
                    if (searching) stringResource(R.string.search_nothing_found, query.trim())
                    else stringResource(R.string.more_history_empty),
                    color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                )
                if (searching) {
                    Spacer(Modifier.height(8.dp))
                    androidx.tv.material3.Text(stringResource(R.string.search_nothing_found_body), color = P2Muted, fontSize = 14.sp)
                }
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(rows, key = { it.key }) { row ->
                    when (row) {
                        is P2SearchRow.Heading -> androidx.tv.material3.Text(
                            row.text.uppercase(java.util.Locale.getDefault()),
                            color = P2Muted, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                        )
                        is P2SearchRow.Group -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(P2Card)
                                .clickable {
                                    expanded = if (row.key in expanded) expanded - row.key else expanded + row.key
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Image(painterResource(row.iconRes), null, Modifier.size(26.dp), colorFilter = ColorFilter.tint(P2Accent))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                androidx.tv.material3.Text(row.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                androidx.tv.material3.Text(
                                    stringResource(
                                        if (row.key in expanded) R.string.night_phone_sources_collapse
                                        else R.string.night_phone_sources_expand,
                                        row.count,
                                    ),
                                    color = P2Muted, fontSize = 12.sp, maxLines = 1,
                                )
                            }
                            tv.own.owntv.ui.components.OwnTVIcon(
                                if (row.key in expanded) {
                                    tv.own.owntv.ui.components.OwnTVIcon.CHEVRON_UP
                                } else {
                                    tv.own.owntv.ui.components.OwnTVIcon.CHEVRON_DOWN
                                },
                                P2Accent, Modifier.size(20.dp),
                            )
                        }
                        is P2SearchRow.Channel -> {
                            val ch = row.row.channel
                            val state = NightSourceHealth.state(context, ch.id)
                            val stateLine = when (state) {
                                NightSourceHealth.State.QUARANTINED -> {
                                    val mins = ((NightSourceHealth.quarantinedUntil(context, ch.id) - System.currentTimeMillis()) / 60_000L)
                                        .coerceAtLeast(1L).toInt()
                                    stringResource(R.string.night_state_quarantined, mins)
                                }
                                NightSourceHealth.State.UNAVAILABLE -> stringResource(R.string.night_state_unavailable)
                                NightSourceHealth.State.UNSTABLE -> stringResource(R.string.night_state_unstable)
                                NightSourceHealth.State.AVAILABLE -> stringResource(R.string.night_state_available)
                                NightSourceHealth.State.UNTESTED -> null
                            }
                            P2ResultRow(
                                indent = row.indent,
                                title = ProviderTags.parse(ch.name).name,
                                line = listOfNotNull(
                                    row.row.categoryName?.takeIf { it.isNotBlank() }?.let { ProviderTags.parse(it).name },
                                    ch.number?.toString(),
                                    nowPlaying[ch.id],
                                    marks[ch.sourceId]?.text,
                                    stateLine,
                                ).joinToString(sep),
                                dimmed = state == NightSourceHealth.State.QUARANTINED,
                                onClick = { go(row) },
                            ) { P2ChannelLogo(ch) }
                        }
                        is P2SearchRow.Programme -> P2ResultRow(
                            indent = false,
                            title = row.programme.title,
                            line = ProviderTags.parse(row.channel.name).name + sep +
                                p2Time(row.programme.startMs) + "–" + p2Time(row.programme.stopMs),
                            dimmed = false,
                            onClick = { go(row) },
                        ) { P2ChannelLogo(row.channel) }
                        is P2SearchRow.Movie -> P2ResultRow(
                            indent = row.indent,
                            title = row.movie.name,
                            line = listOfNotNull(
                                row.movie.year?.toString(),
                                row.movie.categoryId?.let { categoryNames[it] }?.let { ProviderTags.parse(it).name },
                                marks[row.movie.sourceId]?.text,
                            ).joinToString(sep),
                            dimmed = false,
                            onClick = { go(row) },
                        ) { P2Poster(row.movie.posterUrl, R.drawable.ic_night_movies) }
                        is P2SearchRow.Series -> P2ResultRow(
                            indent = row.indent,
                            title = row.series.name,
                            line = listOfNotNull(
                                row.series.year?.toString(),
                                row.series.categoryId?.let { categoryNames[it] }?.let { ProviderTags.parse(it).name },
                                marks[row.series.sourceId]?.text,
                            ).joinToString(sep),
                            dimmed = false,
                            onClick = { go(row) },
                        ) { P2Poster(row.series.posterUrl, R.drawable.ic_night_series) }
                    }
                }
            }
        }
    }
}

@Composable
private fun P2ResultRow(
    indent: Boolean,
    title: String,
    line: String,
    dimmed: Boolean,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .padding(start = if (indent) 20.dp else 0.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (dimmed) P2Card.copy(alpha = 0.55f) else P2Card)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        leading()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            androidx.tv.material3.Text(
                title,
                color = if (dimmed) P2Muted else Color.White,
                fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (line.isNotBlank()) {
                androidx.tv.material3.Text(line, color = P2Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Item 4 — Match page: live card, Watch, tappable broadcasting channels.
// ---------------------------------------------------------------------------------------------

/**
 * Phone match page over the same [SportsViewModel.matchPage] state: Find channels stays an
 * explicit tap (never an automatic search), Watch plays the first shown channel and every
 * channel row plays through the same playedFrom/onPlayChannel path as the TV page, so the zap
 * list and the remembered pick behave identically. Spoiler-free hides the score until tapped.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NightPhoneMatch(
    vm: SportsViewModel,
    liveVm: LiveViewModel,
    onPlayChannel: (ChannelEntity, List<ChannelEntity>) -> Unit,
    onOpenFilters: () -> Unit,
    onAddPlaylist: () -> Unit,
    onBack: () -> Unit,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    // Same Back contract as the TV page: stop the preview, return to the hub; off while the
    // fullscreen player owns Back.
    BackHandler(enabled = active) { liveVm.stopPreview(); onBack() }
    val page by vm.matchPage.collectAsStateWithLifecycle()
    var revealed by rememberSaveable(page?.match?.key) { mutableStateOf(false) }
    val sep = stringResource(R.string.night_phone_separator)

    Column(modifier.fillMaxSize().background(P2Bg)) {
        P2Title(stringResource(R.string.night_phone_sports), R.drawable.ic_night_ball, P2Amber)
        val state = page
        if (state == null) {
            // The TV page renders nothing while loading; on the phone say so instead of a blank.
            P2Empty(stringResource(R.string.night_phone_loading))
            return@Column
        }
        val m = state.match
        val hidden = state.config.spoilerFree && !revealed
        val shown = state.list.shown
        val zap = shown.map { it.channel }
        fun play(option: tv.own.owntv.core.sports.WatchOption) {
            vm.playedFrom(m, shown, option.channel)
            onPlayChannel(option.channel, zap)
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(P2Card)
                        .clickable(enabled = hidden) { revealed = true }
                        .padding(16.dp),
                ) {
                    androidx.tv.material3.Text(
                        listOfNotNull(
                            leagueName(m).takeIf { it.isNotBlank() },
                            if (m.isLive) stringResource(R.string.night_phone_live_badge) + sep + clockText(m)
                            else p2Time(m.startMs),
                        ).joinToString(sep),
                        color = P2Amber, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    val home = m.home
                    val away = m.away
                    if (home != null && away != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.tv.material3.Text(
                                home.team.name, color = Color.White, fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            androidx.tv.material3.Text(
                                if (hidden) "– : –"
                                else scoreText(m.sport, home.score) + " – " + scoreText(m.sport, away.score),
                                color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                                maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp),
                            )
                            androidx.tv.material3.Text(
                                away.team.name, color = Color.White, fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        androidx.tv.material3.Text(
                            m.title, color = Color.White, fontSize = 19.sp,
                            fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val sub = listOfNotNull(
                        m.statusText.takeIf { it.isNotBlank() && !hidden },
                        m.venue?.takeIf { it.isNotBlank() },
                        m.broadcasts.map { it.name }.filter { it.isNotBlank() }
                            .takeIf { it.isNotEmpty() }?.joinToString(", "),
                    ).joinToString(sep)
                    if (sub.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        androidx.tv.material3.Text(sub, color = P2Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (hidden) {
                        Spacer(Modifier.height(6.dp))
                        androidx.tv.material3.Text(
                            stringResource(R.string.sports_spoiler_free_description_mobile),
                            color = P2Amber, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            when {
                !state.hasPlaylist -> item {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(P2Card).padding(16.dp),
                    ) {
                        androidx.tv.material3.Text(
                            stringResource(R.string.sports_no_playlist_title),
                            color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        androidx.tv.material3.Text(stringResource(R.string.sports_no_playlist_body), color = P2Muted, fontSize = 13.sp)
                        Spacer(Modifier.height(12.dp))
                        P2WatchButton(stringResource(R.string.sports_add_playlist), P2Amber) { onAddPlaylist() }
                    }
                }
                state.search is ChannelSearch.Closed -> item {
                    val window = (state.search as ChannelSearch.Closed).window
                    P2Empty(
                        if (window is tv.own.owntv.core.sports.WatchWindow.TooEarly) {
                            stringResource(
                                R.string.sports_find_channels_from,
                                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                    .format(Date(window.opensAt)),
                            )
                        } else {
                            stringResource(R.string.sports_find_channels_ended)
                        },
                    )
                }
                state.search !is ChannelSearch.Found -> item {
                    val busy = state.search == ChannelSearch.Searching || state.search == ChannelSearch.Checking
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(P2Card).padding(16.dp),
                    ) {
                        androidx.tv.material3.Text(
                            stringResource(R.string.sports_watch_live),
                            color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        androidx.tv.material3.Text(
                            stringResource(R.string.sports_find_channels_description),
                            color = P2Muted, fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(12.dp))
                        P2WatchButton(
                            stringResource(if (busy) R.string.sports_finding_channels else R.string.sports_find_channels),
                            P2Amber,
                            enabled = !busy,
                        ) { vm.findChannels() }
                    }
                }
                state.list.total == 0 -> item {
                    Column(Modifier.padding(horizontal = 4.dp)) {
                        androidx.tv.material3.Text(
                            stringResource(R.string.sports_watch_live),
                            color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        androidx.tv.material3.Text(stringResource(R.string.sports_not_on_channels), color = P2Muted, fontSize = 14.sp)
                    }
                }
                else -> {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.tv.material3.Text(
                                pluralStringResource(R.plurals.sports_watch_live_count, state.list.total, state.list.total),
                                color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            P2Chip(stringResource(R.string.sports_filter_title), selected = false, accent = P2Amber) {
                                onOpenFilters()
                            }
                        }
                    }
                    if (shown.isEmpty()) {
                        // Every found channel is filtered out: say so and keep Filters reachable,
                        // instead of an empty list that looks like "not on your channels".
                        item {
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(P2Card).padding(16.dp),
                            ) {
                                androidx.tv.material3.Text(
                                    pluralStringResource(R.plurals.sports_hidden, state.list.hidden, state.list.hidden),
                                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.height(12.dp))
                                P2WatchButton(stringResource(R.string.sports_filter_title), P2Amber) { onOpenFilters() }
                            }
                        }
                    } else {
                        item {
                            P2WatchButton(stringResource(R.string.night_phone_watch), P2Amber) { play(shown.first()) }
                        }
                        items(shown, key = { it.channel.id }) { option ->
                            val reason = when (option.tier) {
                                WatchTier.GUIDE -> option.guideTitle?.let { stringResource(R.string.sports_reason_guide, it) }
                                    ?: stringResource(R.string.sports_confirmed)
                                WatchTier.EVENT -> stringResource(R.string.sports_reason_event)
                                WatchTier.REMEMBERED -> stringResource(R.string.sports_reason_pick, leagueName(m))
                                else -> stringResource(R.string.sports_reason_likely, leagueName(m))
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(P2Card)
                                    .combinedClickable(
                                        onClick = { play(option) },
                                        onLongClick = { vm.rememberChannel(m, option.channel) },
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                P2ChannelLogo(option.channel)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    androidx.tv.material3.Text(
                                        ProviderTags.parse(option.channel.name).name,
                                        color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    androidx.tv.material3.Text(
                                        listOfNotNull(qualityTag(option.facets.qualityRank), reason).joinToString(sep),
                                        color = P2Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                tv.own.owntv.ui.components.OwnTVIcon(
                                    tv.own.owntv.ui.components.OwnTVIcon.PLAY, P2Amber, Modifier.size(22.dp), filled = true,
                                )
                            }
                        }
                        if (state.list.hidden > 0) {
                            item {
                                androidx.tv.material3.Text(
                                    pluralStringResource(R.plurals.sports_hidden, state.list.hidden, state.list.hidden),
                                    color = P2Muted, fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                )
                            }
                        }
                        item {
                            androidx.tv.material3.Text(
                                stringResource(R.string.night_phone_remember_hint),
                                color = P2Muted, fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Item 5 — Guide/EPG: category chips, now + progress + next, tap watches.
// ---------------------------------------------------------------------------------------------

/**
 * Phone guide over the same [EpgViewModel]: category chips are Live TV's rail (sealed categories
 * stay out, exactly as the TV guide filters them), each visible row reads its own programmes
 * through the view model's capped row cache (weak RAM: nothing loads the whole window), and a
 * tap watches through the shell callback with the visible list as the zap context. Catch-up
 * "play from start" keeps the internal/external/ask routing of the TV guide.
 */
@Composable
internal fun NightPhoneGuide(
    onPlayChannel: (channel: ChannelEntity, channels: List<ChannelEntity>, key: LiveKey) -> Unit,
    onPlayCatchup: (channel: ChannelEntity, programme: EpgProgrammeEntity) -> Unit,
    onAddEpg: () -> Unit,
    liveMode: Boolean,
    onListView: () -> Unit,
    restoreFocus: Boolean,
    onRestored: () -> Unit,
    modifier: Modifier = Modifier,
    vm: EpgViewModel = koinViewModel(),
    liveVm: LiveViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val categoryFilter by vm.categoryFilter.collectAsStateWithLifecycle()
    val catchupPlayer by vm.catchupPlayer.collectAsStateWithLifecycle()
    val review by vm.review.collectAsStateWithLifecycle()
    val matching by vm.matching.collectAsStateWithLifecycle()
    val cacheRevision by vm.cacheRevision.collectAsStateWithLifecycle()
    val liveSelected by liveVm.selectedKey.collectAsStateWithLifecycle()
    val railItems = liveVm.railItems.collectAsStateWithLifecycle().value
        .let { all -> remember(all) { all.filterNot { it.sealed } } }
    val categoryKey: LiveKey? = if (liveMode) liveSelected.takeUnless { it == LiveKey.All } else categoryFilter
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var askPlayerFor by remember { mutableStateOf<Pair<ChannelEntity, EpgProgrammeEntity>?>(null) }

    LaunchedEffect(liveMode, liveSelected) { if (liveMode) vm.placeCategoryFilter(liveSelected) }
    LaunchedEffect(Unit) {
        if (!liveMode && !restoreFocus) {
            vm.placeOpeningCategory({ liveVm.guideOpeningKey() }, { liveVm.completeRail() })
        }
        vm.load()
        if (restoreFocus) onRestored()
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            now = System.currentTimeMillis()
        }
    }
    BackHandler(enabled = query.isNotBlank()) { vm.setQuery("") }

    fun watch(channel: ChannelEntity) {
        vm.noteChannelTuned(channel)
        onPlayChannel(channel, state.channels, categoryKey ?: LiveKey.All)
    }
    fun playFromStart(channel: ChannelEntity, programme: EpgProgrammeEntity) {
        when (catchupPlayer) {
            SettingsRepository.CatchupPlayer.ASK -> askPlayerFor = channel to programme
            SettingsRepository.CatchupPlayer.INTERNAL -> { vm.noteChannelTuned(channel); onPlayCatchup(channel, programme) }
            SettingsRepository.CatchupPlayer.EXTERNAL -> { vm.noteChannelTuned(channel); vm.playCatchupExternal(channel, programme) }
        }
    }

    Box(modifier.fillMaxSize().background(P2Bg)) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    P2Title(stringResource(R.string.content_epg_title), R.drawable.ic_night_list)
                }
                if (liveMode) {
                    P2Chip(stringResource(R.string.night_phone_list_view), selected = false) { onListView() }
                    Spacer(Modifier.width(16.dp))
                }
            }
            P2SearchField(query, vm::setQuery, R.string.night_phone_search_channel)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(railItems, key = { it.key.toString() }) { item ->
                    P2Chip(item.displayLabel(), item.key == (categoryKey ?: LiveKey.All)) {
                        if (liveMode) {
                            liveVm.select(item.key)
                            vm.placeCategoryFilter(item.key)
                        } else {
                            vm.selectCategoryFilter(item.key.takeUnless { it == LiveKey.All })
                        }
                    }
                }
            }
            when {
                state.loading && state.channels.isEmpty() -> P2Empty(stringResource(R.string.night_phone_loading))
                !state.hasEpgSources && state.channels.isEmpty() -> Column(Modifier.padding(24.dp)) {
                    androidx.tv.material3.Text(
                        stringResource(R.string.content_epg_empty),
                        color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                    androidx.tv.material3.Text(stringResource(R.string.content_epg_add_description), color = P2Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(14.dp))
                    P2WatchButton(stringResource(R.string.content_epg_add)) { onAddEpg() }
                }
                state.channels.isEmpty() && state.message == EpgMessage.MismatchedIds -> Column(Modifier.padding(24.dp)) {
                    androidx.tv.material3.Text(
                        stringResource(R.string.content_epg_no_guide),
                        color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                    androidx.tv.material3.Text(stringResource(R.string.content_epg_mismatched_ids), color = P2Muted, fontSize = 14.sp)
                    Spacer(Modifier.height(14.dp))
                    P2WatchButton(
                        stringResource(
                            if (matching) R.string.content_epg_matching else R.string.content_epg_match_button,
                        ),
                        enabled = !matching,
                    ) { vm.autoMatchEpg() }
                }
                state.channels.isEmpty() -> P2Empty(
                    when (val message = state.message) {
                        EpgMessage.CreateProfile -> stringResource(R.string.content_epg_create_profile)
                        EpgMessage.AddPlaylist -> stringResource(R.string.content_epg_add_playlist)
                        is EpgMessage.NoChannelsForQuery -> stringResource(R.string.content_epg_no_channels_query, message.query)
                        else -> stringResource(R.string.content_epg_no_guide)
                    },
                )
                else -> LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(state.channels, key = { it.id }) { channel ->
                        P2GuideRow(
                            channel = channel,
                            vm = vm,
                            now = now,
                            windowStart = state.windowStart,
                            cacheRevision = cacheRevision,
                            onWatch = { watch(channel) },
                            onPlayFromStart = { programme -> playFromStart(channel, programme) },
                        )
                    }
                }
            }
        }

        askPlayerFor?.let { (channel, programme) ->
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
                    .clickable { askPlayerFor = null },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 32.dp).clip(RoundedCornerShape(20.dp))
                        .background(P2Card).clickable(enabled = false) {}.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    androidx.tv.material3.Text(
                        stringResource(R.string.settings_catchup_player),
                        color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    )
                    P2WatchButton(stringResource(R.string.content_epg_own_player)) {
                        askPlayerFor = null
                        vm.noteChannelTuned(channel)
                        onPlayCatchup(channel, programme)
                    }
                    P2WatchButton(stringResource(R.string.content_epg_external_player)) {
                        askPlayerFor = null
                        vm.noteChannelTuned(channel)
                        vm.playCatchupExternal(channel, programme)
                    }
                    P2WatchButton(stringResource(R.string.common_cancel), enabled = true) { askPlayerFor = null }
                }
            }
        }

        // Auto-match review: low-confidence suggestions wait here for accept/skip, as on the TV;
        // without this they would sit pending with nothing on screen saying so.
        if (review.isNotEmpty()) {
            BackHandler { vm.clearReview() }
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
                    .clickable { vm.clearReview() },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp)
                        .clip(RoundedCornerShape(20.dp)).background(P2Card)
                        .clickable(enabled = false) {}.padding(20.dp),
                ) {
                    androidx.tv.material3.Text(
                        pluralStringResource(R.plurals.content_epg_review_count, review.size, review.size),
                        color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    androidx.tv.material3.Text(
                        stringResource(R.string.content_epg_review_description),
                        color = P2Muted, fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        items(review, key = { it.channel.id }) { suggestion ->
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(P2Bg).padding(12.dp),
                            ) {
                                androidx.tv.material3.Text(
                                    ProviderTags.parse(suggestion.channel.name).name,
                                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                androidx.tv.material3.Text(
                                    suggestion.epgName ?: suggestion.epgChannelId,
                                    color = P2Muted, fontSize = 13.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    P2Chip(stringResource(R.string.content_epg_accept), selected = true) {
                                        vm.acceptSuggestion(suggestion)
                                    }
                                    P2Chip(stringResource(R.string.content_epg_skip), selected = false) {
                                        vm.dismissSuggestion(suggestion)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        P2Chip(stringResource(R.string.content_epg_accept_all), selected = true) {
                            vm.acceptAllSuggestions()
                        }
                        P2Chip(stringResource(R.string.content_epg_skip_all), selected = false) {
                            vm.clearReview()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun P2GuideRow(
    channel: ChannelEntity,
    vm: EpgViewModel,
    now: Long,
    windowStart: Long,
    cacheRevision: Int,
    onWatch: () -> Unit,
    onPlayFromStart: (EpgProgrammeEntity) -> Unit,
) {
    val programmes by produceState(
        initialValue = vm.cachedProgrammes(channel),
        channel.id, windowStart, cacheRevision,
    ) {
        value = vm.programmesFor(channel)
    }
    // A catch-up row that stays on screen asks for its past days; one flung past does not.
    if (channel.catchup) {
        LaunchedEffect(channel.id) {
            delay(600L)
            vm.requestArchiveGuide(channel)
        }
    }
    val (current, next) = nightPhoneNowNext(programmes, now)
    val sep = stringResource(R.string.night_phone_separator)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(P2Card)
            .clickable { onWatch() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            P2ChannelLogo(channel)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                androidx.tv.material3.Text(
                    listOfNotNull(channel.number?.toString(), ProviderTags.parse(channel.name).name).joinToString(sep),
                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                androidx.tv.material3.Text(
                    current?.let {
                        stringResource(R.string.content_epg_now_short) + sep + it.title + sep + p2Time(it.stopMs)
                    } ?: stringResource(R.string.content_epg_no_programme),
                    color = P2Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            tv.own.owntv.ui.components.OwnTVIcon(
                tv.own.owntv.ui.components.OwnTVIcon.PLAY, P2Accent, Modifier.size(22.dp), filled = true,
            )
        }
        if (current != null) {
            Spacer(Modifier.height(8.dp))
            P2Progress(nightPhoneProgress(current.startMs, current.stopMs, now))
        }
        if (next != null) {
            Spacer(Modifier.height(6.dp))
            androidx.tv.material3.Text(
                stringResource(R.string.night_phone_next) + next.title + sep + p2Time(next.startMs),
                color = P2Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (current != null && vm.canCatchup(channel, current, now)) {
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier.clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.12f))
                    .clickable { onPlayFromStart(current) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                androidx.tv.material3.Text(
                    stringResource(R.string.content_play_from_start),
                    color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Item 9 — History: Canais/Filmes/Séries tabs, tappable list (More › History is the only route).
// ---------------------------------------------------------------------------------------------

/**
 * Phone history over the same [MoreCountsViewModel.historyLists] the TV page reads (sealed
 * categories already excluded there). Opens on the most recently watched type, tap resumes
 * through the same callbacks, long-press removes one entry and the clear button keeps the TV
 * scope+confirm flow — nothing is deleted by a stray tap.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NightPhoneHistory(
    vm: MoreCountsViewModel,
    onClearHistory: (MediaType?) -> Unit,
    onPlayChannel: (Long) -> Unit,
    onPlayMovie: (Long, Long) -> Unit,
    onPlayEpisode: (seriesId: Long, episodeId: Long, positionMs: Long) -> Unit,
    onOpenSeries: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val counts by vm.history.collectAsStateWithLifecycle()
    val lists by vm.historyLists.collectAsStateWithLifecycle()
    val latest = listOfNotNull(
        lists.live.firstOrNull()?.let { MediaType.LIVE to it.watchedAt },
        lists.movies.firstOrNull()?.let { MediaType.MOVIE to it.watchedAt },
        lists.series.firstOrNull()?.let { MediaType.SERIES to it.watchedAt },
    ).maxByOrNull { it.second }?.first ?: MediaType.MOVIE
    var tab by rememberSaveable { mutableStateOf<MediaType?>(null) }
    val type = tab ?: latest
    val rows = when (type) {
        MediaType.LIVE -> lists.live
        MediaType.MOVIE -> lists.movies
        else -> lists.series
    }
    var confirmRemove by remember { mutableStateOf<HistoryEntry?>(null) }
    var clearOpen by remember { mutableStateOf(false) }
    val sep = stringResource(R.string.night_phone_separator)

    fun play(entry: HistoryEntry) {
        when (entry.type) {
            MediaType.LIVE -> onPlayChannel(entry.id)
            MediaType.MOVIE -> onPlayMovie(entry.id, entry.positionMs)
            else -> entry.episode?.let { onPlayEpisode(entry.id, it.id, entry.positionMs) }
                ?: onOpenSeries(entry.id)
        }
    }

    Box(modifier.fillMaxSize().background(P2Bg)) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    P2Title(stringResource(R.string.content_category_history), R.drawable.ic_night_clock)
                }
                if (counts.total > 0) {
                    P2Chip(stringResource(R.string.settings_clear_history), selected = false) {
                        clearOpen = true
                    }
                    Spacer(Modifier.width(16.dp))
                }
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    P2Chip(stringResource(R.string.night_phone_fav_channels, counts.live), type == MediaType.LIVE) {
                        tab = MediaType.LIVE
                    }
                }
                item {
                    P2Chip(stringResource(R.string.night_phone_movies_count, counts.movies), type == MediaType.MOVIE) {
                        tab = MediaType.MOVIE
                    }
                }
                item {
                    P2Chip(stringResource(R.string.night_phone_series_count, counts.series), type == MediaType.SERIES) {
                        tab = MediaType.SERIES
                    }
                }
            }
            if (rows.isNotEmpty()) {
                androidx.tv.material3.Text(
                    stringResource(R.string.night_phone_history_hint),
                    color = P2Muted, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            if (rows.isEmpty()) {
                P2Empty(stringResource(R.string.more_history_empty))
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(rows, key = { it.type.name + it.id }) { entry ->
                        val left = when {
                            entry.durationMs > 0 && entry.positionMs > 0 ->
                                timeLeftText(((entry.durationMs - entry.positionMs).coerceAtLeast(0L) + 59_999L) / 60_000L)
                            entry.positionMs > 0 -> (entry.positionMs / 60_000L).let { minutes ->
                                stringResource(
                                    R.string.content_watched_duration,
                                    String.format(
                                        androidx.compose.ui.platform.LocalConfiguration.current.locales[0],
                                        "%d:%02d", minutes / 60, minutes % 60,
                                    ),
                                )
                            }
                            else -> null
                        }
                        val line = when (entry.type) {
                            MediaType.LIVE -> listOf(
                                stringResource(R.string.common_nav_live_tv),
                                recordingWhen(entry.watchedAt),
                            )
                            MediaType.MOVIE -> listOfNotNull(
                                stringResource(R.string.search_movie),
                                entry.year?.toString(),
                                recordingWhen(entry.watchedAt),
                                left,
                            )
                            else -> listOfNotNull(
                                entry.episode?.let { episode ->
                                    stringResource(R.string.content_season_episode, episode.seasonNumber, episode.episodeNumber) +
                                        (episode.name.takeIf { it.isNotBlank() }?.let { " $it" } ?: "")
                                },
                                recordingWhen(entry.watchedAt),
                                left,
                            )
                        }.joinToString(sep)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(P2Card)
                                .combinedClickable(
                                    onClick = { play(entry) },
                                    onLongClick = { confirmRemove = entry },
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            when {
                                entry.channel != null -> P2ChannelLogo(entry.channel)
                                else -> P2Poster(
                                    entry.art,
                                    if (entry.type == MediaType.MOVIE) R.drawable.ic_night_movies
                                    else R.drawable.ic_night_series,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                androidx.tv.material3.Text(
                                    if (entry.type == MediaType.LIVE) ProviderTags.parse(entry.title).name else entry.title,
                                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                                androidx.tv.material3.Text(
                                    line, color = P2Muted, fontSize = 12.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (entry.durationMs > 0 && entry.positionMs > 0) {
                                    Spacer(Modifier.height(8.dp))
                                    P2Progress(entry.positionMs.toFloat() / entry.durationMs)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            tv.own.owntv.ui.components.OwnTVIcon(
                                tv.own.owntv.ui.components.OwnTVIcon.PLAY, P2Accent, Modifier.size(22.dp), filled = true,
                            )
                        }
                    }
                }
            }
        }

        confirmRemove?.let { entry ->
            P2ConfirmOverlay(
                title = stringResource(R.string.night_phone_history_remove_title, entry.title),
                confirmLabel = stringResource(R.string.night_phone_fav_remove),
                onConfirm = { vm.removeHistory(entry); confirmRemove = null },
                onDismiss = { confirmRemove = null },
            )
        }
        if (clearOpen) {
            P2ClearHistoryOverlay(
                onClear = { chosen -> onClearHistory(chosen); clearOpen = false },
                onDismiss = { clearOpen = false },
            )
        }
    }
}

@Composable
private fun P2ConfirmOverlay(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onDismiss() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 32.dp).clip(RoundedCornerShape(20.dp))
                .background(P2Card).clickable(enabled = false) {}.padding(20.dp),
        ) {
            androidx.tv.material3.Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable { onDismiss() }.padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.tv.material3.Text(stringResource(R.string.common_cancel), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(999.dp)).background(P2Accent)
                        .clickable { onConfirm() }.padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.tv.material3.Text(confirmLabel, color = Color(0xFF08111F), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** The TV clear-history flow in phone form: pick a scope, then confirm it cannot be undone. */
@Composable
private fun P2ClearHistoryOverlay(
    onClear: (MediaType?) -> Unit,
    onDismiss: () -> Unit,
) {
    var pending by remember { mutableStateOf<Pair<MediaType?, Int>?>(null) }
    BackHandler { if (pending != null) pending = null else onDismiss() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
            .clickable { if (pending != null) pending = null else onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 32.dp).clip(RoundedCornerShape(20.dp))
                .background(P2Card).clickable(enabled = false) {}.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val chosen = pending
            if (chosen == null) {
                androidx.tv.material3.Text(
                    stringResource(R.string.settings_clear_history),
                    color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                )
                androidx.tv.material3.Text(stringResource(R.string.settings_choose_history), color = P2Muted, fontSize = 13.sp)
                listOf(
                    MediaType.LIVE to R.string.common_nav_live_tv,
                    MediaType.MOVIE to R.string.common_nav_movies,
                    MediaType.SERIES to R.string.common_nav_series,
                ).forEach { (type, labelRes) ->
                    P2WatchButton(stringResource(labelRes)) { pending = type to labelRes }
                }
                P2WatchButton(stringResource(R.string.settings_all_history)) {
                    pending = null to R.string.settings_all_history
                }
                P2WatchButton(stringResource(R.string.common_cancel)) { onDismiss() }
            } else {
                androidx.tv.material3.Text(
                    stringResource(R.string.settings_clear_history_confirm, stringResource(chosen.second)),
                    color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                )
                androidx.tv.material3.Text(stringResource(R.string.settings_cannot_undo), color = P2Muted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable { pending = null }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.tv.material3.Text(stringResource(R.string.common_cancel), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(999.dp)).background(P2Danger)
                            .clickable { onClear(chosen.first) }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.tv.material3.Text(
                            stringResource(R.string.settings_yes_clear),
                            color = Color(0xFF08111F), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Item 10 — Movie/series details: poster, year/genre/runtime, Watch, favourite, source.
// ---------------------------------------------------------------------------------------------

/**
 * Phone form of the read-only TV details page, with the actions the phone needs on the same
 * screen: Watch (or Seasons and episodes for a series), favourite toggle and the source mark.
 * [details] is the same merged provider/TMDB payload the TV page shows; every action is a
 * callback the caller already owns, and a null action simply hides its button (episode details
 * from the TV flow keep working read-only).
 */
@Composable
internal fun NightPhoneMediaDetails(
    details: MediaDetailsUi,
    onExit: () -> Unit,
    onWatch: (() -> Unit)?,
    watchLabelRes: Int,
    isFavorite: Boolean?,
    onToggleFavorite: (() -> Unit)?,
    sourceLabel: String?,
    sources: List<tv.own.owntv.features.shell.components.VodSourceOption> = emptyList(),
    onPlaySource: ((Int) -> Unit)? = null,
    onTestSources: (suspend (List<Int>, (Int, tv.own.owntv.features.shell.components.VodSourceTestState) -> Unit) -> Unit)? = null,
    onRememberedSourceFailed: ((Int) -> Unit)? = null,
    progressPositionMs: Long = 0,
    progressDurationMs: Long = 0,
    onWatchFromStart: (() -> Unit)? = null,
    loading: Boolean = false,
    loadError: Boolean = false,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    BackHandler { onExit() }
    // Especificação do dono (2026-12-20): cores locais desta tela, backdrop 210dp,
    // pôster sobreposto, Continuar com progresso real, Fontes com abas/teste/selo,
    // sinopse 4 linhas, elenco só com dados. Áudio não declarado cai em "Outras".
    var sinopseAberta by rememberSaveable(details.title) { mutableStateOf(false) }
    val tituloLimpo = remember(details.title) {
        details.title.replace(Regex("""\s*\[\d+]\s*$"""), "").trim()
            .ifBlank { details.title }
    }
    val dubladas = remember(sources) {
        sources.withIndex().filter {
            tv.own.owntv.features.shell.components.VodSourceAudio.DUBBED in
                tv.own.owntv.features.shell.components.vodSourceLabelParts(it.value).audio
        }
    }
    val legendadas = remember(sources) {
        sources.withIndex().filter {
            val audio = tv.own.owntv.features.shell.components.vodSourceLabelParts(it.value).audio
            tv.own.owntv.features.shell.components.VodSourceAudio.SUBTITLED in audio &&
                tv.own.owntv.features.shell.components.VodSourceAudio.DUBBED !in audio
        }
    }
    val outras = remember(sources) {
        sources.withIndex().filter {
            tv.own.owntv.features.shell.components.vodSourceLabelParts(it.value).audio.isEmpty()
        }
    }
    var aba by rememberSaveable(details.title) {
        mutableStateOf(
            when {
                dubladas.isNotEmpty() -> 0
                legendadas.isNotEmpty() -> 1
                else -> 2
            },
        )
    }
    var testStates by remember(sources) {
        mutableStateOf<Map<Int, tv.own.owntv.features.shell.components.VodSourceTestState>>(emptyMap())
    }
    var testing by remember(sources) { mutableStateOf(false) }
    val testScope = rememberCoroutineScope()
    var testJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { testJob?.cancel() }
    }
    val daAba = when (aba) {
        0 -> dubladas
        1 -> legendadas
        else -> outras
    }
    val hasProgress = progressPositionMs > 0 && progressDurationMs > 0 &&
        progressPositionMs < progressDurationMs
    val watchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) {
        if (!loading && !loadError) runCatching { watchFocus.requestFocus() }
    }
    Box(modifier.fillMaxSize().background(DetailBg)) {
        when {
            loading -> NightPhoneDetailsSkeleton()
            loadError -> NightPhoneDetailsError(onRetry = onRetry, onExit = onExit)
            else -> Column(
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    // Espaço pra barra inferior flutuante não cobrir o fim.
                    .padding(bottom = 110.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(210.dp)) {
                    val hero = details.backdropUrl?.takeIf { it.isNotBlank() }
                    if (hero != null) {
                        AsyncImage(
                            model = hero, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        Modifier.fillMaxSize().background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                0.35f to Color.Transparent,
                                1f to DetailBg,
                            ),
                        ),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        .offset(y = (-72).dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        Modifier.width(112.dp).height(168.dp)
                            .clip(RoundedCornerShape(14.dp)).background(DetailSurface),
                        contentAlignment = Alignment.Center,
                    ) {
                        val poster = details.posterUrl?.takeIf { it.isNotBlank() }
                        if (poster != null) {
                            AsyncImage(
                                model = poster, contentDescription = null,
                                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Image(
                                painterResource(R.drawable.ic_night_movies), null,
                                Modifier.size(28.dp), colorFilter = ColorFilter.tint(DetailMuted),
                            )
                        }
                    }
                    Column(Modifier.weight(1f).padding(top = 76.dp)) {
                        if (!details.subtitle.isNullOrBlank()) {
                            androidx.tv.material3.Text(
                                details.subtitle, color = DetailAccent, fontSize = 12.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        androidx.tv.material3.Text(
                            tituloLimpo, color = DetailText, fontSize = 24.sp,
                            fontWeight = FontWeight.Bold, maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val yearLine = details.yearLine.ifBlank { details.metaLine }
                        if (yearLine.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            androidx.tv.material3.Text(
                                yearLine, color = DetailMuted, fontSize = 14.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (details.durationLine.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            androidx.tv.material3.Text(
                                details.durationLine, color = DetailMuted, fontSize = 14.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (details.genres.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            androidx.compose.foundation.layout.FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                details.genres.distinct().take(3).forEach { genre ->
                                    Box(
                                        Modifier.clip(RoundedCornerShape(999.dp))
                                            .background(DetailSurface)
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        androidx.tv.material3.Text(
                                            genre, color = DetailText, fontSize = 13.sp, maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                        if (!sourceLabel.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            androidx.tv.material3.Text(
                                stringResource(R.string.night_phone_source, sourceLabel),
                                color = DetailMuted, fontSize = 13.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Column(Modifier.offset(y = (-56).dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onWatch != null) {
                            Box(
                                Modifier.weight(1f).height(52.dp)
                                    .clip(RoundedCornerShape(999.dp)).background(DetailAccent)
                                    .focusRequester(watchFocus)
                                    .clickable { onWatch() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    tv.own.owntv.ui.components.OwnTVIcon(
                                        tv.own.owntv.ui.components.OwnTVIcon.PLAY,
                                        DetailOnAccent, Modifier.size(18.dp), filled = true,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    androidx.tv.material3.Text(
                                        stringResource(
                                            if (hasProgress) R.string.night_phone_continue_tab
                                            else watchLabelRes,
                                        ),
                                        color = DetailOnAccent, fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold, maxLines = 1,
                                    )
                                }
                            }
                        }
                        if (isFavorite != null && onToggleFavorite != null) {
                            val favLabel = stringResource(R.string.night_phone_favorite)
                            Box(
                                Modifier.size(52.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(if (isFavorite) DetailAccent.copy(alpha = 0.22f) else DetailSurface)
                                    .clickable(onClickLabel = favLabel) { onToggleFavorite() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painterResource(R.drawable.ic_night_heart), favLabel,
                                    Modifier.size(22.dp),
                                    colorFilter = ColorFilter.tint(
                                        if (isFavorite) DetailAccent else DetailText,
                                    ),
                                )
                            }
                        }
                    }
                    if (hasProgress) {
                        Spacer(Modifier.height(12.dp))
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            Box(
                                Modifier.fillMaxWidth().height(4.dp)
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(Color.White.copy(alpha = 0.18f)),
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(
                                        (progressPositionMs.toFloat() / progressDurationMs)
                                            .coerceIn(0f, 1f),
                                    ).height(4.dp).background(DetailAccent),
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                androidx.tv.material3.Text(
                                    stringResource(
                                        R.string.night_phone_progress_of,
                                        detailTimeText(progressPositionMs),
                                        detailTimeText(progressDurationMs),
                                    ),
                                    color = DetailMuted, fontSize = 13.sp,
                                )
                                if (onWatchFromStart != null) {
                                    androidx.tv.material3.Text(
                                        stringResource(R.string.night_phone_watch_from_start),
                                        color = DetailAccent, fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clickable { onWatchFromStart() }
                                            .padding(vertical = 10.dp, horizontal = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (onPlaySource != null) {
                        Spacer(Modifier.height(22.dp))
                        Column(
                            Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                androidx.tv.material3.Text(
                                    stringResource(R.string.night_vod_sources),
                                    color = DetailText, fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (onTestSources != null && daAba.isNotEmpty()) {
                                    Box(
                                        Modifier.height(36.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .border(1.dp, DetailAccent, RoundedCornerShape(999.dp))
                                            .clickable(enabled = !testing) {
                                                testing = true
                                                val indices = daAba.map { it.index }
                                                testStates = testStates + indices.associateWith {
                                                    tv.own.owntv.features.shell.components.VodSourceTestState.TESTING
                                                }
                                                testJob = testScope.launch {
                                                    runCatching {
                                                        onTestSources(indices) { index, state ->
                                                            testStates = testStates + (index to state)
                                                            if (state ==
                                                                tv.own.owntv.features.shell.components.VodSourceTestState.FAILED &&
                                                                sources.getOrNull(index)?.remembered == true
                                                            ) {
                                                                onRememberedSourceFailed?.invoke(index)
                                                            }
                                                        }
                                                    }
                                                    testing = false
                                                }
                                            }
                                            .padding(horizontal = 16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        androidx.tv.material3.Text(
                                            stringResource(
                                                if (testing) R.string.night_vod_source_testing
                                                else R.string.night_vod_sources_test,
                                            ),
                                            color = DetailAccent, fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold, maxLines = 1,
                                        )
                                    }
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                                    .background(DetailSurface).padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                val abas = listOf(
                                    0 to (R.string.night_vod_source_dubbed to dubladas.size),
                                    1 to (R.string.night_vod_source_subtitled to legendadas.size),
                                    2 to (R.string.night_vod_sources_others to outras.size),
                                )
                                abas.forEach { (indice, rotulo) ->
                                    val selecionada = aba == indice
                                    Box(
                                        Modifier.weight(1f).heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(if (selecionada) DetailAccent else Color.Transparent)
                                            .clickable { aba = indice },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        androidx.tv.material3.Text(
                                            stringResource(
                                                R.string.night_vod_sources_tab,
                                                stringResource(rotulo.first), rotulo.second,
                                            ),
                                            color = if (selecionada) DetailOnAccent else DetailText,
                                            fontSize = 14.sp,
                                            fontWeight = if (selecionada) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                            if (daAba.isEmpty()) {
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                        .background(DetailSurface).padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    androidx.tv.material3.Text(
                                        stringResource(R.string.night_phone_no_sources),
                                        color = DetailMuted, fontSize = 14.sp,
                                    )
                                    if (onRetry != null) {
                                        androidx.tv.material3.Text(
                                            stringResource(R.string.night_phone_try_again),
                                            color = DetailAccent, fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.clickable { onRetry() }
                                                .padding(vertical = 10.dp),
                                        )
                                    }
                                }
                            }
                            daAba.forEachIndexed { posicao, fonte ->
                                val worked = fonte.value.remembered &&
                                    testStates[fonte.index] !=
                                    tv.own.owntv.features.shell.components.VodSourceTestState.FAILED
                                val recomendada = posicao == 0
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(DetailSurface)
                                        .then(
                                            if (worked || recomendada) {
                                                Modifier.border(1.dp, DetailAccent, RoundedCornerShape(16.dp))
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .clickable { onPlaySource(fonte.index) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    val badgeColor = vodSourceBadgeColor(fonte.value.streamUrl)
                                    Box(
                                        Modifier.size(40.dp)
                                            .clip(androidx.compose.foundation.shape.CircleShape)
                                            .background(badgeColor.copy(alpha = 0.14f))
                                            .border(1.5.dp, badgeColor, androidx.compose.foundation.shape.CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        VodSourceIcon(fonte.value.streamUrl, badgeColor, Modifier.size(24.dp))
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    val dubbedLabel = stringResource(R.string.night_vod_source_dubbed)
                                    val subtitledLabel = stringResource(R.string.night_vod_source_subtitled)
                                    Column(Modifier.weight(1f)) {
                                        androidx.tv.material3.Text(
                                            stringResource(R.string.night_vod_source_numbered, posicao + 1) +
                                                " · " + tv.own.owntv.features.shell.components
                                                .vodSourceOrigin(fonte.value.streamUrl) +
                                                tv.own.owntv.features.shell.components
                                                .vodSourceLabelParts(fonte.value).audio
                                                .joinToString("") { audio ->
                                                    " · " + when (audio) {
                                                        tv.own.owntv.features.shell.components.VodSourceAudio.DUBBED -> dubbedLabel
                                                        tv.own.owntv.features.shell.components.VodSourceAudio.SUBTITLED -> subtitledLabel
                                                    }
                                                },
                                            color = DetailText, fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold, maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (worked || recomendada) {
                                            Spacer(Modifier.height(4.dp))
                                            Box(
                                                Modifier.clip(RoundedCornerShape(999.dp))
                                                    .background(DetailAccent)
                                                    .padding(horizontal = 10.dp, vertical = 3.dp),
                                            ) {
                                                androidx.tv.material3.Text(
                                                    stringResource(
                                                        if (worked) R.string.night_vod_source_worked
                                                        else R.string.night_vod_source_recommended,
                                                    ),
                                                    color = DetailOnAccent, fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold, maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                    val state = testStates[fonte.index]
                                    if (state != null &&
                                        state != tv.own.owntv.features.shell.components.VodSourceTestState.UNTESTED
                                    ) {
                                        Spacer(Modifier.width(8.dp))
                                        val (labelRes, fg, bg) = when (state) {
                                            tv.own.owntv.features.shell.components.VodSourceTestState.OK ->
                                                Triple(R.string.night_vod_source_test_ok, DetailOk, DetailOkBg)
                                            tv.own.owntv.features.shell.components.VodSourceTestState.FAILED ->
                                                Triple(R.string.night_vod_source_test_failed, DetailFail, DetailFailBg)
                                            else ->
                                                Triple(R.string.night_vod_source_testing, DetailTesting, DetailTestingBg)
                                        }
                                        Box(
                                            Modifier.clip(RoundedCornerShape(999.dp))
                                                .background(bg)
                                                .padding(horizontal = 12.dp, vertical = 5.dp),
                                        ) {
                                            androidx.tv.material3.Text(
                                                stringResource(labelRes), color = fg,
                                                fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (!details.plot.isNullOrBlank()) {
                        Spacer(Modifier.height(22.dp))
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            androidx.tv.material3.Text(
                                stringResource(R.string.night_phone_synopsis),
                                color = DetailText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(8.dp))
                            androidx.tv.material3.Text(
                                details.plot, color = DetailText.copy(alpha = 0.88f),
                                fontSize = 15.sp,
                                maxLines = if (sinopseAberta) Int.MAX_VALUE else 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            androidx.tv.material3.Text(
                                stringResource(
                                    if (sinopseAberta) R.string.night_phone_read_less
                                    else R.string.night_phone_read_more,
                                ),
                                color = DetailAccent, fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { sinopseAberta = !sinopseAberta }
                                    .padding(vertical = 12.dp),
                            )
                        }
                    }
                    if (details.cast.isNotEmpty()) {
                        Spacer(Modifier.height(18.dp))
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            androidx.tv.material3.Text(
                                stringResource(R.string.content_media_cast),
                                color = DetailText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                details.cast.take(4).forEach { member ->
                                    Column(
                                        Modifier.width(72.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        val photo = tv.own.owntv.core.metadata.MetadataImages
                                            .profile(member.profilePath)
                                        Box(
                                            Modifier.size(56.dp)
                                                .clip(androidx.compose.foundation.shape.CircleShape)
                                                .background(DetailSurface),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (photo != null) {
                                                AsyncImage(
                                                    model = photo, contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            } else {
                                                androidx.tv.material3.Text(
                                                    member.name.split(' ')
                                                        .mapNotNull { it.firstOrNull() }
                                                        .take(2).joinToString("").uppercase(),
                                                    color = DetailMuted, fontSize = 16.sp,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        androidx.tv.material3.Text(
                                            member.name, color = DetailMuted, fontSize = 12.sp,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val closeLabel = stringResource(R.string.night_phone_close)
        Box(
            Modifier.align(Alignment.TopEnd).padding(16.dp).size(44.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(onClickLabel = closeLabel) { onExit() },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.ic_night_close), closeLabel, Modifier.size(22.dp),
                colorFilter = ColorFilter.tint(DetailText),
            )
        }
    }
}

private val DetailBg = Color(0xFF0B1426)
private val DetailText = Color(0xFFF2F6FC)
private val DetailMuted = Color(0xFF9FB0C8)
private val DetailSurface = Color(0xFF14213A)
private val DetailAccent = Color(0xFF38BDF8)
private val DetailOnAccent = Color(0xFF04213A)
private val DetailOk = Color(0xFF4ADE80)
private val DetailOkBg = Color(0xFF14532D)
private val DetailFail = Color(0xFFF87171)
private val DetailFailBg = Color(0xFF450A0A)
private val DetailTesting = Color(0xFFFBBF24)
private val DetailTestingBg = Color(0xFF451A03)

/** "40:12" / "1:37:00" from real saved progress — never invented. */
private fun detailTimeText(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

@Composable
private fun NightPhoneDetailsSkeleton() {
    val context = LocalContext.current
    val reduceMotion = remember {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
        ) == 0f
    }
    val alpha = if (reduceMotion) {
        0.55f
    } else {
        val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "skeleton")
        val animated by transition.animateFloat(
            initialValue = 0.35f, targetValue = 0.75f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(900),
                androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "skeletonAlpha",
        )
        animated
    }
    val bone = DetailSurface.copy(alpha = alpha)
    Column(
        Modifier.fillMaxSize().padding(bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(210.dp).background(bone))
        Row(
            Modifier.padding(horizontal = 16.dp).offset(y = (-72).dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier.width(112.dp).height(168.dp)
                    .clip(RoundedCornerShape(14.dp)).background(bone),
            )
            Column(
                Modifier.weight(1f).padding(top = 84.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.fillMaxWidth(0.85f).height(22.dp).clip(RoundedCornerShape(8.dp)).background(bone))
                Box(Modifier.fillMaxWidth(0.5f).height(16.dp).clip(RoundedCornerShape(8.dp)).background(bone))
                Box(Modifier.fillMaxWidth(0.95f).height(16.dp).clip(RoundedCornerShape(8.dp)).background(bone))
            }
        }
        Column(
            Modifier.offset(y = (-56).dp).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier.weight(1f).height(52.dp)
                        .clip(RoundedCornerShape(999.dp)).background(bone),
                )
                Box(
                    Modifier.size(52.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape).background(bone),
                )
            }
            Box(Modifier.fillMaxWidth(0.35f).height(18.dp).clip(RoundedCornerShape(8.dp)).background(bone))
            repeat(3) {
                Box(
                    Modifier.fillMaxWidth().height(56.dp)
                        .clip(RoundedCornerShape(16.dp)).background(bone),
                )
            }
            Box(Modifier.fillMaxWidth(0.3f).height(18.dp).clip(RoundedCornerShape(8.dp)).background(bone))
            repeat(3) {
                Box(
                    Modifier.fillMaxWidth(if (it == 2) 0.7f else 1f).height(14.dp)
                        .clip(RoundedCornerShape(7.dp)).background(bone),
                )
            }
        }
    }
}

@Composable
private fun NightPhoneDetailsError(onRetry: (() -> Unit)?, onExit: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(96.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(DetailSurface),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.ic_night_movies), null, Modifier.size(40.dp),
                colorFilter = ColorFilter.tint(DetailMuted),
            )
        }
        Spacer(Modifier.height(24.dp))
        androidx.tv.material3.Text(
            stringResource(R.string.night_phone_details_error_title),
            color = DetailText, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        androidx.tv.material3.Text(
            stringResource(R.string.night_phone_details_error_body),
            color = DetailMuted, fontSize = 15.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        if (onRetry != null) {
            Box(
                Modifier.fillMaxWidth().height(52.dp)
                    .clip(RoundedCornerShape(999.dp)).background(DetailAccent)
                    .clickable { onRetry() },
                contentAlignment = Alignment.Center,
            ) {
                androidx.tv.material3.Text(
                    stringResource(R.string.night_phone_try_again),
                    color = DetailOnAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(12.dp))
        }
        Box(
            Modifier.fillMaxWidth().height(52.dp)
                .clip(RoundedCornerShape(999.dp)).background(DetailSurface)
                .clickable { onExit() },
            contentAlignment = Alignment.Center,
        ) {
            androidx.tv.material3.Text(
                stringResource(R.string.night_phone_back),
                color = DetailText, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}


private fun vodSourceBadgeColor(streamUrl: String): Color =
    when (streamUrl.substringBefore("://", "").lowercase()) {
        "mega" -> Color(0xFF38BDF8)
        "gold" -> Color(0xFFFACC15)
        "peliculaplay" -> Color(0xFFA78BFA)
        "tvplay" -> Color(0xFF34D399)
        "tvvio" -> Color(0xFF22D3EE)
        "ntctv" -> Color(0xFFF59E0B)
        "guirepo" -> Color(0xFF60A5FA)
        "iracema" -> Color(0xFFF472B6)
        "pobreflix" -> Color(0xFFFB923C)
        "seriesflix" -> Color(0xFF818CF8)
        "filmeflix" -> Color(0xFF2DD4BF)
        "megafilmeshd1" -> Color(0xFFEF4444)
        "kingcine" -> Color(0xFFFBBF24)
        "fenix" -> Color(0xFFF97316)
        "tokudrive" -> Color(0xFFA78BFA)
        "retina" -> Color(0xFF38BDF8)
        "nika" -> Color(0xFFF9A8D4)
        "kydra" -> Color(0xFF4ADE80)
        "embedmovies" -> Color(0xFF60A5FA)
        "multicanais" -> Color(0xFFFB7185)
        "kairou" -> Color(0xFF2DD4BF)
        "rivo" -> Color(0xFFFACC15)
        "anitube" -> Color(0xFF7DD3FC)
        "enif", "fantomas" -> Color(0xFFFDE68A)
        "alpheratz" -> Color(0xFFFBBF24)
        else -> Color(0xFF9FB0C8)
    }


@Composable
private fun VodSourceIcon(streamUrl: String, color: Color, modifier: Modifier = Modifier) {
    val scheme = streamUrl.substringBefore("://", "").lowercase()
    Canvas(modifier) {
        val u = size.minDimension / 36f
        fun p(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x * u, y * u)
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
            width = 2.2f * u,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
            join = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
        fun line(vararg pts: Pair<Float, Float>, close: Boolean = false) {
            val path = androidx.compose.ui.graphics.Path()
            pts.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x * u, y * u) else path.lineTo(x * u, y * u) }
            if (close) path.close()
            drawPath(path, color, style = stroke)
        }
        when (scheme) {
            "mega" -> { line(8f to 28f, 14f to 14f, 20f to 22f, 26f to 8f)
                listOf(8f to 28f, 14f to 14f, 20f to 22f, 26f to 8f).forEach { drawCircle(color, 2f * u, p(it.first, it.second)) } }
            "gold" -> line(18f to 6f, 21f to 15f, 30f to 15f, 23f to 21f, 25f to 30f, 18f to 24f, 11f to 30f, 13f to 21f, 6f to 15f, 15f to 15f, close = true)
            "peliculaplay" -> line(18f to 5f, 20f to 16f, 31f to 18f, 20f to 20f, 18f to 31f, 16f to 20f, 5f to 18f, 16f to 16f, close = true)
            "tvplay" -> { line(6f to 26f, 18f to 8f, 30f to 26f); line(12f to 20f, 24f to 20f) }
            "tvvio" -> { line(12f to 6f, 12f to 24f); line(24f to 6f, 24f to 24f); line(12f to 12f, 24f to 12f); line(9f to 30f, 27f to 30f) }
            "ntctv" -> { val path = androidx.compose.ui.graphics.Path()
                path.moveTo(18f * u, 30f * u)
                path.cubicTo(8f * u, 22f * u, 8f * u, 10f * u, 18f * u, 6f * u)
                path.cubicTo(28f * u, 10f * u, 28f * u, 22f * u, 18f * u, 30f * u)
                drawPath(path, color, style = stroke) }
            "guirepo" -> { line(18f to 4f, 18f to 32f); line(6f to 18f, 30f to 18f); line(14f to 10f, 18f to 4f, 22f to 10f) }
            "iracema" -> { line(8f to 8f, 28f to 28f); line(28f to 8f, 8f to 28f) }
            "pobreflix" -> line(8f to 28f, 8f to 16f, 18f to 8f, 28f to 16f, 28f to 28f)
            "seriesflix" -> line(6f to 18f, 18f to 6f, 30f to 18f, 18f to 30f, close = true)
            "filmeflix" -> { line(18f to 30f, 18f to 14f)
                val path = androidx.compose.ui.graphics.Path()
                path.moveTo(18f * u, 14f * u); path.cubicTo(12f * u, 14f * u, 9f * u, 10f * u, 9f * u, 5f * u)
                path.cubicTo(14f * u, 5f * u, 18f * u, 8f * u, 18f * u, 14f * u)
                path.cubicTo(18f * u, 8f * u, 22f * u, 5f * u, 27f * u, 5f * u)
                path.cubicTo(27f * u, 10f * u, 24f * u, 14f * u, 18f * u, 14f * u)
                drawPath(path, color, style = stroke) }
            "megafilmeshd1" -> { val path = androidx.compose.ui.graphics.Path()
                path.moveTo(18f * u, 4f * u)
                path.cubicTo(22f * u, 12f * u, 28f * u, 15f * u, 26f * u, 23f * u)
                path.cubicTo(24f * u, 29f * u, 12f * u, 29f * u, 10f * u, 23f * u)
                path.cubicTo(8f * u, 15f * u, 14f * u, 12f * u, 18f * u, 4f * u)
                drawPath(path, color, style = stroke) }
            "kingcine" -> { line(8f to 24f, 14f to 12f, 20f to 20f, 26f to 10f)
                listOf(8f to 24f, 14f to 12f, 20f to 20f, 26f to 10f).forEach { drawCircle(color, 2.2f * u, p(it.first, it.second)) }
                line(8f to 30f, 26f to 30f) }
            "fenix" -> { val path = androidx.compose.ui.graphics.Path()
                path.moveTo(18f * u, 32f * u)
                path.cubicTo(10f * u, 24f * u, 12f * u, 14f * u, 18f * u, 4f * u)
                path.cubicTo(24f * u, 14f * u, 26f * u, 24f * u, 18f * u, 32f * u)
                drawPath(path, color, style = stroke)
                drawCircle(color, 3f * u, p(18f, 22f), style = stroke) }
            "tokudrive" -> { line(18f to 5f, 28f to 13f, 24f to 28f, 12f to 28f, 8f to 13f, close = true)
                drawCircle(color, 3.5f * u, p(18f, 18f), style = stroke) }
            "retina" -> { drawCircle(color, 11f * u, p(18f, 18f), style = stroke)
                drawCircle(color, 4.5f * u, p(18f, 18f))
                drawCircle(color, 1.6f * u, p(21f, 14f)) }
            "nika" -> { line(18f to 6f, 18f to 30f); line(8f to 12f, 28f to 24f); line(28f to 12f, 8f to 24f)
                drawCircle(color, 3f * u, p(18f, 18f), style = stroke) }
            "kydra" -> { line(6f to 22f, 14f to 10f, 20f to 18f, 30f to 8f)
                line(14f to 10f, 14f to 26f); line(20f to 18f, 20f to 30f) }
            "embedmovies" -> { drawCircle(color, 4f * u, p(18f, 18f))
                drawArc(color, -60f, 120f, false, p(8f, 8f), androidx.compose.ui.geometry.Size(20f * u, 20f * u), style = stroke)
                drawArc(color, 120f, 120f, false, p(8f, 8f), androidx.compose.ui.geometry.Size(20f * u, 20f * u), style = stroke) }
            "multicanais" -> { line(10f to 28f, 10f to 12f, 18f to 20f, 26f to 12f, 26f to 28f)
                drawCircle(color, 2.4f * u, p(18f, 8f)) }
            "kairou" -> { line(8f to 26f, 18f to 8f, 28f to 26f, close = true)
                drawCircle(color, 3f * u, p(18f, 20f)) }
            "rivo" -> { line(18f to 6f, 18f to 30f); line(8f to 14f, 28f to 14f)
                drawCircle(color, 2.6f * u, p(18f, 6f)) }
            "anitube" -> { drawCircle(color, 5f * u, p(18f, 18f))
                line(18f to 4f, 18f to 9f); line(18f to 27f, 18f to 32f)
                line(4f to 18f, 9f to 18f); line(27f to 18f, 32f to 18f)
                drawCircle(color, 1.8f * u, p(28f, 8f)) }
            "alpheratz" -> { // Alpheratz: Quadrado de Pegaso, quatro estrelas ligadas
                line(10f to 9f, 26f to 7f, 28f to 25f, 12f to 27f, close = true)
                listOf(10f to 9f, 26f to 7f, 28f to 25f, 12f to 27f)
                    .forEach { drawCircle(color, 2.6f * u, p(it.first, it.second)) }
            }
            "enif", "fantomas" -> { // Enif: focinho do Pegaso, estrela na ponta
                line(10f to 28f, 14f to 14f, 24f to 8f)
                line(14f to 14f, 26f to 18f)
                drawCircle(color, 2.6f * u, p(26f, 8f))
                drawCircle(color, 1.8f * u, p(14f, 14f))
                drawCircle(color, 1.8f * u, p(10f, 28f))
            }
            "http", "https", "" -> { // Direto: globo com seta
                drawCircle(color, 12f * u, p(18f, 18f), style = stroke)
                line(6f to 18f, 30f to 18f)
                drawArc(color, -90f, 180f, false, p(12f, 6f), androidx.compose.ui.geometry.Size(12f * u, 24f * u), style = stroke)
                drawArc(color, 90f, 180f, false, p(12f, 6f), androidx.compose.ui.geometry.Size(12f * u, 24f * u), style = stroke)
                line(23f to 11f, 31f to 4f); line(26f to 4f, 31f to 4f, 31f to 9f)
            }
            else -> // Astro novo de receita baixada: estrela genérica até ganhar desenho próprio
                line(18f to 5f, 21f to 15f, 31f to 15f, 23f to 21f, 26f to 31f, 18f to 25f, 10f to 31f, 13f to 21f, 5f to 15f, 15f to 15f, close = true)
        }
    }
}
