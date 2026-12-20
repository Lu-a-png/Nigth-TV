package tv.own.owntv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ColorFilter
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.MovieEntity
import tv.own.owntv.core.database.entity.SeriesEntity
import tv.own.owntv.core.epg.displayLogoUrl
import tv.own.owntv.core.live.LiveKey
import tv.own.owntv.core.live.ProviderTags
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.sports.model.Match
import tv.own.owntv.features.categorylock.CategoryLockViewModel
import tv.own.owntv.features.live.LiveRailItem
import tv.own.owntv.features.live.LiveViewModel
import tv.own.owntv.features.live.displayLabel
import tv.own.owntv.features.movies.MovieViewModel
import tv.own.owntv.features.series.SeriesViewModel
import tv.own.owntv.features.sports.ChipFilter
import tv.own.owntv.features.sports.HubChip
import tv.own.owntv.features.sports.SportsViewModel
import tv.own.owntv.features.sports.isToday
import tv.own.owntv.ui.components.ChannelLogoTile
import java.text.DateFormat
import java.util.Date

/** Phone portrait only: narrow and taller than wide. TV and landscape keep the stage layouts. */
@Composable
internal fun isNightPhonePortrait(): Boolean {
    val config = LocalConfiguration.current
    val context = androidx.compose.ui.platform.LocalContext.current
    // Only the Estilo celular layout gets the phone screens; Foco IPTV, Minimalista,
    // Lateral and TV/landscape keep the current internal screens untouched.
    return config.screenWidthDp < 600 && config.screenHeightDp > config.screenWidthDp &&
        NightPrefs.read(context).layout == NightPrefs.Layout.PHONE
}

private val PhoneBg = Color(0xFF0A1424)
private val PhoneCard = Color(0xFF14263F)
private val PhoneAccent = Color(0xFF38BDF8)
private val PhoneAmber = Color(0xFFF59E0B)
private val PhoneMuted = Color(0xFF9FB3C8)

@Composable
private fun PhoneTitle(text: String, iconRes: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
        Image(painterResource(iconRes), null, Modifier.size(26.dp), colorFilter = ColorFilter.tint(PhoneAccent))
        Spacer(Modifier.width(10.dp))
        androidx.tv.material3.Text(text, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PhoneSearch(query: String, onQuery: (String) -> Unit, placeholderRes: Int) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.10f)).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Image(painterResource(R.drawable.ic_night_search), null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(PhoneMuted))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                androidx.tv.material3.Text(stringResource(placeholderRes), color = PhoneMuted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                cursorBrush = SolidColor(PhoneAccent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PhoneChip(label: String, selected: Boolean, accent: Color = PhoneAccent, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (selected) accent else Color.White.copy(alpha = 0.12f))
            .clickable { onClick() }.padding(horizontal = 14.dp, vertical = 9.dp),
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
private fun PhoneTab(label: String, selected: Boolean, accent: Color = PhoneAccent, onClick: () -> Unit) {
    Column(Modifier.clickable { onClick() }.padding(horizontal = 4.dp, vertical = 6.dp)) {
        androidx.tv.material3.Text(
            label,
            color = if (selected) accent else PhoneMuted,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.height(5.dp))
        Box(Modifier.height(2.dp).fillMaxWidth().background(if (selected) accent else Color.Transparent))
    }
}

@Composable
private fun PhoneEmpty(textRes: Int) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        androidx.tv.material3.Text(stringResource(textRes), color = PhoneMuted, fontSize = 15.sp)
    }
}

private fun timeText(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

/** Live TV, example 1: search, category chips, preview on top with EPG, tappable channel list. */
/** Process-wide: the phone Live screen is disposed on section switches, losing saveable state. */
private var phoneLiveEnteredOnce = false

@Composable
internal fun NightPhoneLive(
    vm: LiveViewModel,
    lockVm: CategoryLockViewModel,
    onFullscreen: () -> Unit,
    previewEnabled: Boolean,
    lockedKey: LiveKey?,
    modifier: Modifier = Modifier,
) {
    val railItems by vm.railItems.collectAsStateWithLifecycle()
    val selectedKey by vm.selectedKey.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val previewChannel by vm.previewChannel.collectAsStateWithLifecycle()
    val nowNext by vm.nowNext.collectAsStateWithLifecycle()
    val nowPlaying by vm.nowPlaying.collectAsStateWithLifecycle()
    val livePreviewSetting by vm.livePreviewEnabled.collectAsStateWithLifecycle()
    val externalPlayerOn by vm.externalPlayerOn.collectAsStateWithLifecycle()
    val channels = vm.channels.collectAsLazyPagingItems()
    val effectivePreview = previewEnabled && livePreviewSetting
    var chosen by remember { mutableStateOf<ChannelEntity?>(null) }
    val firstChannel = channels.itemSnapshotList.items.firstOrNull { it != null }
    val shown = chosen ?: previewChannel ?: firstChannel
    // Phone entry starts on the full list, not a restored TV category (which could hold one
    // grouped channel); tapping a chip after that is the user's choice and stays — including
    // coming back from fullscreen, which must land on the category the channel came from.
    LaunchedEffect(Unit) {
        if (!phoneLiveEnteredOnce) {
            phoneLiveEnteredOnce = true
            if (lockedKey == null && selectedKey != LiveKey.All) vm.select(LiveKey.All)
        }
    }
    LaunchedEffect(firstChannel?.id) {
        if (chosen == null && previewChannel == null) firstChannel?.let { vm.onChannelFocused(it) }
    }

    LaunchedEffect(channels.itemSnapshotList.items.size) {
        vm.ensureNowPlaying(channels.itemSnapshotList.items.filterNotNull())
    }
    LaunchedEffect(shown?.id, effectivePreview) {
        val ch = shown ?: return@LaunchedEffect
        if (!effectivePreview) return@LaunchedEffect
        delay(400)
        vm.playPreview(ch)
    }

    Column(modifier.fillMaxSize().background(PhoneBg)) {
        PhoneTitle(stringResource(R.string.night_phone_live), R.drawable.ic_night_tv)
        PhoneSearch(searchQuery, vm::setSearchQuery, R.string.night_phone_search_channel)
        if (lockedKey == null) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(railItems, key = { it.key.toString() }) { item ->
                    PhoneChip(item.displayLabel(), item.key == selectedKey) {
                        vm.select(item.key)
                        if (item.sealed) lockVm.open(MediaType.LIVE, item.key)
                    }
                }
            }
        } else {
            Spacer(Modifier.height(12.dp))
        }

        // Preview: video when allowed, logo + EPG when preview is off (weak RAM included).
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(16.dp)).background(Color.Black)
                .clickable(enabled = shown != null) {
                    shown?.let { ch ->
                        vm.watchFullscreen(ch, channels.itemSnapshotList.items.filterNotNull())
                        if (!externalPlayerOn) onFullscreen()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (shown != null) {
                ChannelLogoTile(logoUrl = shown.displayLogoUrl, modifier = Modifier.size(120.dp), fill = Color.Transparent) {
                    Image(painterResource(R.drawable.ic_night_tv), null, Modifier.size(48.dp), colorFilter = ColorFilter.tint(PhoneMuted))
                }
                if (effectivePreview) {
                    tv.own.owntv.player.ExoPreviewSurface(engine = vm.previewEngine, modifier = Modifier.fillMaxSize())
                }
            } else {
                Image(painterResource(R.drawable.ic_night_tv), null, Modifier.size(48.dp), colorFilter = ColorFilter.tint(PhoneMuted))
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            androidx.tv.material3.Text(
                shown?.let { ProviderTags.parse(it.name).name } ?: stringResource(R.string.night_phone_live),
                color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val now = nowNext?.now
            val next = nowNext?.next
            val sep = stringResource(R.string.night_phone_separator)
            val epgLine = listOfNotNull(
                now?.let { it.title + sep + timeText(it.stopMs) },
                next?.let { stringResource(R.string.night_phone_next) + it.title },
            ).joinToString(sep)
            if (epgLine.isNotBlank()) {
                androidx.tv.material3.Text(epgLine, color = PhoneMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }

        if (channels.itemCount == 0) {
            PhoneEmpty(R.string.night_phone_no_channels)
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(count = channels.itemCount, key = channels.itemKey { it.id }) { index ->
                    val channel = channels[index] ?: return@items
                    val isShown = shown?.id == channel.id
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(if (isShown) PhoneAccent.copy(alpha = 0.22f) else PhoneCard)
                            .clickable {
                                chosen = channel
                                vm.onChannelFocused(channel)
                                vm.watchFullscreen(channel, channels.itemSnapshotList.items.filterNotNull())
                                if (!externalPlayerOn) onFullscreen()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        ChannelLogoTile(logoUrl = channel.displayLogoUrl, modifier = Modifier.size(52.dp), fill = Color.Transparent) {
                            Image(painterResource(R.drawable.ic_night_tv), null, Modifier.size(26.dp), colorFilter = ColorFilter.tint(PhoneMuted))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            androidx.tv.material3.Text(
                                ProviderTags.parse(channel.name).name,
                                color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            nowPlaying[channel.id]?.let {
                                androidx.tv.material3.Text(it, color = PhoneMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Image(painterResource(R.drawable.ic_night_series), null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(PhoneAccent))
                    }
                }
            }
        }
    }
}

/** Sports, example 1: Hoje/Meus times chips, match cards, live first with Watch. */
@Composable
internal fun NightPhoneSports(
    vm: SportsViewModel,
    onOpenMatch: (Match) -> Unit,
    onPlayChannel: (ChannelEntity, List<ChannelEntity>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val state by vm.hub.collectAsStateWithLifecycle()
    val chips by vm.chips.collectAsStateWithLifecycle()
    val leagues by vm.leagues.collectAsStateWithLifecycle()
    val filter = remember(state.config, chips, leagues) { ChipFilter(state.config, chips, leagues) }
    val myTeams = HubChip.MyTeams in chips
    val today = state.board.today.values.flatten().distinctBy { it.key }
        .filter { it.isLive || isToday(it.startMs) }
        .filter { if (myTeams) filter.isMine(it) else true }
    val live = today.filter { it.isLive }.sortedBy { it.startMs }
    val upcoming = today.filter { !it.isLive }.sortedBy { it.startMs }
    val ordered = live + upcoming
    val sep = stringResource(R.string.night_phone_separator)

    Column(modifier.fillMaxSize().background(PhoneBg)) {
        PhoneTitle(stringResource(R.string.night_phone_sports), R.drawable.ic_night_ball)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                PhoneChip(stringResource(R.string.night_phone_today), !myTeams, PhoneAmber) {
                    vm.setChips(chips - HubChip.MyTeams, leagues)
                }
            }
            item {
                PhoneChip(stringResource(R.string.night_phone_my_teams), myTeams, PhoneAmber) {
                    vm.setChips(chips + HubChip.MyTeams, leagues)
                }
            }
        }
        when {
            state.config.followedLeagues().isEmpty() -> Column(Modifier.padding(24.dp)) {
                androidx.tv.material3.Text(stringResource(R.string.sports_empty_nothing_followed), color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                androidx.tv.material3.Text(stringResource(R.string.sports_empty_choose_in), color = PhoneMuted, fontSize = 15.sp)
            }
            ordered.isEmpty() -> PhoneEmpty(R.string.sports_empty_nothing)
            else -> LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(ordered, key = { it.key }) { match ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PhoneCard)
                            .clickable { onOpenMatch(match) }.padding(14.dp),
                    ) {
                        val channel = match.broadcasts.firstOrNull()?.name
                        androidx.tv.material3.Text(
                            listOfNotNull(
                                if (match.isLive) stringResource(R.string.night_phone_live_badge) else timeText(match.startMs),
                                channel,
                            ).joinToString(sep),
                            color = PhoneAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        androidx.tv.material3.Text(match.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val sub = listOfNotNull(match.leagueName.takeIf { it.isNotBlank() }, match.statusText.takeIf { it.isNotBlank() }).joinToString(sep)
                        if (sub.isNotBlank()) {
                            androidx.tv.material3.Text(sub, color = PhoneMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (match.isLive) {
                            Spacer(Modifier.height(10.dp))
                            Box(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)).background(PhoneAmber)
                                    .clickable {
                                        scope.launch {
                                            val options = vm.channelsFound(match)
                                            val first = options.firstOrNull()
                                            if (first != null) onPlayChannel(first.channel, options.map { it.channel })
                                            else onOpenMatch(match)
                                        }
                                    }.padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                androidx.tv.material3.Text(stringResource(R.string.night_phone_watch), color = Color(0xFF111111), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Movies, example 3: title + search, text tabs, large posters in 2 columns. */
@Composable
internal fun NightPhoneMovies(
    vm: MovieViewModel,
    lockVm: CategoryLockViewModel,
    onPlay: (MovieEntity) -> Unit,
    lockedKey: LiveKey?,
    modifier: Modifier = Modifier,
) {
    val railItems by vm.railItems.collectAsStateWithLifecycle()
    val selectedKey by vm.selectedKey.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val cachedPosters by vm.cachedPosters.collectAsStateWithLifecycle()
    val movies = vm.movies.collectAsLazyPagingItems()

    Column(modifier.fillMaxSize().background(PhoneBg)) {
        PhoneTitle(stringResource(R.string.night_phone_movies), R.drawable.ic_night_movies)
        PhoneSearch(searchQuery, vm::setSearchQuery, R.string.night_phone_search_movie)
        if (lockedKey == null) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(railItems, key = { it.key.toString() }) { item ->
                    PhoneTab(item.displayLabel(R.string.content_category_all_movies), item.key == selectedKey) {
                        vm.select(item.key)
                        if (item.sealed) lockVm.open(MediaType.MOVIE, item.key)
                    }
                }
            }
        } else {
            Spacer(Modifier.height(12.dp))
        }
        if (movies.itemCount == 0) {
            PhoneEmpty(R.string.night_phone_no_movies)
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(count = movies.itemCount, key = movies.itemKey { it.id }) { index ->
                    val movie = movies[index] ?: return@items
                    Column(Modifier.clickable { vm.onMovieFocused(movie); onPlay(movie) }) {
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp)).background(PhoneCard),
                            contentAlignment = Alignment.Center,
                        ) {
                            val poster = movie.posterUrl?.takeIf { it.isNotBlank() } ?: cachedPosters[movie.id]
                            if (poster != null) {
                                AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Image(painterResource(R.drawable.ic_night_movies), null, Modifier.size(44.dp), colorFilter = ColorFilter.tint(PhoneMuted))
                            }
                        }
                        Spacer(Modifier.height(7.dp))
                        androidx.tv.material3.Text(movie.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        movie.year?.let {
                            androidx.tv.material3.Text(it.toString(), color = PhoneMuted, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** Series, example 3: title + search, Continuar/Todas/Favoritas tabs, list with progress. */
@Composable
internal fun NightPhoneSeries(
    vm: SeriesViewModel,
    lockVm: CategoryLockViewModel,
    lockedKey: LiveKey?,
    modifier: Modifier = Modifier,
) {
    val railItems by vm.railItems.collectAsStateWithLifecycle()
    val selectedKey by vm.selectedKey.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val seriesProgress by vm.seriesProgress.collectAsStateWithLifecycle()
    val cachedPosters by vm.cachedPosters.collectAsStateWithLifecycle()
    val series = vm.series.collectAsLazyPagingItems()
    val accent = Color(0xFFA5B4FC)
    // Continuar = History rail entry, Favoritas = Favorites, Todas = All; categories stay reachable
    // after those three so nothing the TV rail offers disappears on the phone.
    val tabs = remember(railItems) {
        val head = listOf(LiveKey.History, LiveKey.All, LiveKey.Favorites)
            .mapNotNull { key -> railItems.firstOrNull { it.key == key } }
        head + railItems.filter { it.key !in head.map { h -> h.key } }
    }

    Column(modifier.fillMaxSize().background(PhoneBg)) {
        PhoneTitle(stringResource(R.string.night_phone_series), R.drawable.ic_night_series)
        PhoneSearch(searchQuery, vm::setSearchQuery, R.string.night_phone_search_series)
        if (lockedKey == null) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(tabs, key = { it.key.toString() }) { item ->
                    val label = when (item.key) {
                        LiveKey.History -> stringResource(R.string.night_phone_continue_tab)
                        LiveKey.All -> stringResource(R.string.night_phone_all_tab)
                        LiveKey.Favorites -> stringResource(R.string.night_phone_favorites_tab)
                        else -> item.displayLabel(R.string.content_category_all_series)
                    }
                    PhoneTab(label, item.key == selectedKey, accent) {
                        vm.select(item.key)
                        if (item.sealed) lockVm.open(MediaType.SERIES, item.key)
                    }
                }
            }
        } else {
            Spacer(Modifier.height(12.dp))
        }
        if (series.itemCount == 0) {
            PhoneEmpty(R.string.night_phone_no_series)
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(count = series.itemCount, key = series.itemKey { it.id }) { index ->
                    val show = series[index] ?: return@items
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .clickable { vm.openSeries(show) }.padding(vertical = 10.dp, horizontal = 8.dp),
                    ) {
                        Box(
                            Modifier.width(52.dp).height(72.dp).clip(RoundedCornerShape(10.dp)).background(PhoneCard),
                            contentAlignment = Alignment.Center,
                        ) {
                            val poster = show.posterUrl?.takeIf { it.isNotBlank() } ?: cachedPosters[show.id]
                            if (poster != null) {
                                AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Image(painterResource(R.drawable.ic_night_series), null, Modifier.size(26.dp), colorFilter = ColorFilter.tint(PhoneMuted))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            androidx.tv.material3.Text(show.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val progress = seriesProgress[show.id]
                            val sub = show.year?.toString()
                            if (sub != null) {
                                androidx.tv.material3.Text(sub, color = PhoneMuted, fontSize = 12.sp, maxLines = 1)
                            }
                            if (progress != null && progress > 0f) {
                                Spacer(Modifier.height(8.dp))
                                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(99.dp)).background(Color.White.copy(alpha = 0.15f))) {
                                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(5.dp).background(accent))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Episodes in portrait: season chips + tappable episode list. A tap plays (autoplay queue
 * as before); long-press — or the ⓘ on the row — opens the episode details: synopsis
 * (episode's, else the show's) and the selectable source list.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NightPhoneEpisodes(
    series: SeriesEntity,
    vm: SeriesViewModel,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val episodes by vm.episodes.collectAsStateWithLifecycle()
    val selectedSeason by vm.selectedSeason.collectAsStateWithLifecycle()
    val loading by vm.episodesLoading.collectAsStateWithLifecycle()
    val episodeProgress by vm.episodeProgress.collectAsStateWithLifecycle()
    val seasons = remember(episodes) { episodes.map { it.seasonNumber }.distinct().sorted() }
    val seasonEpisodes = episodes.filter { it.seasonNumber == selectedSeason }.sortedBy { it.episodeNumber }
    val accent = Color(0xFFA5B4FC)
    val sep = stringResource(R.string.night_phone_separator)
    var detailsEpisode by remember {
        mutableStateOf<tv.own.owntv.core.database.entity.EpisodeEntity?>(null)
    }
    val episodeMeta by vm.selectedEpisodeMeta.collectAsStateWithLifecycle()
    val seriesMeta by vm.selectedSeriesMeta.collectAsStateWithLifecycle()
    val metadataMode by vm.metadataMode.collectAsStateWithLifecycle()
    val phoneMarks by vm.playlistMarks.collectAsStateWithLifecycle()
    // Opening the details resolves the episode's (and show's) TMDB synopsis/artwork.
    LaunchedEffect(detailsEpisode?.id) {
        detailsEpisode?.let { ep ->
            vm.onSeriesFocused(series)
            vm.onEpisodeFocused(ep)
        }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Play from the details (Watch or a picked source), resuming where the episode was
    // left when a position is saved and the episode was not finished.
    val playFromDetails: (
        tv.own.owntv.core.database.entity.EpisodeEntity,
        Pair<List<tv.own.owntv.core.database.entity.EpisodeEntity>, Int>?,
    ) -> Unit = { ep, source ->
        detailsEpisode = null
        scope.launch {
            val saved = vm.savedPositionMs(ep)
            val durationMs = (ep.durationSecs ?: 0) * 1000L
            val pos = if (saved > 0 && (durationMs <= 0 || saved < durationMs * 95 / 100)) saved else 0
            if (source == null) {
                vm.playEpisodeQueue(series, seasonEpisodes, ep, pos)
            } else {
                vm.playEpisodeFromSource(series, seasonEpisodes, ep, source.first, source.second, pos)
            }
            onFullscreen()
        }
    }

    Box(modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(PhoneBg)) {
        PhoneTitle(series.name, R.drawable.ic_night_series)
        if (seasons.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(seasons, key = { it }) { season ->
                    PhoneChip(stringResource(R.string.night_phone_season, season), season == selectedSeason, accent) {
                        vm.selectSeason(season)
                    }
                }
            }
        }
        when {
            loading && episodes.isEmpty() -> PhoneEmpty(R.string.night_phone_loading)
            seasonEpisodes.isEmpty() -> PhoneEmpty(R.string.night_phone_no_episodes)
            else -> LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(seasonEpisodes, key = { it.id }) { episode ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PhoneCard)
                            .combinedClickable(
                                onClick = {
                                    vm.playEpisodeQueue(series, seasonEpisodes, episode)
                                    onFullscreen()
                                },
                                onLongClick = { detailsEpisode = episode },
                            )
                            .padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 6.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            androidx.tv.material3.Text(
                                stringResource(R.string.night_phone_episode, episode.seasonNumber, episode.episodeNumber) + sep + episode.name,
                                color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            episode.plot?.takeIf { it.isNotBlank() }?.let {
                                Spacer(Modifier.height(4.dp))
                                androidx.tv.material3.Text(it, color = PhoneMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            val progress = episodeProgress[episode.id]?.takeIf { it.durationMs > 0 }?.let { it.positionMs.toFloat() / it.durationMs }
                            if (progress != null && progress > 0f) {
                                Spacer(Modifier.height(8.dp))
                                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(99.dp)).background(Color.White.copy(alpha = 0.15f))) {
                                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(5.dp).background(accent))
                                }
                            }
                        }
                        // Details + sources, without taking the tap-to-play away.
                        Box(
                            Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape)
                                .clickable { detailsEpisode = episode },
                            contentAlignment = Alignment.Center,
                        ) {
                            tv.own.owntv.ui.components.OwnTVIcon(
                                tv.own.owntv.ui.components.OwnTVIcon.INFO, PhoneMuted, Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    // Episode details over the list: synopsis (episode's, else the show's — provider/TMDB
    // precedence as everywhere), Watch, and the selectable sources. Back returns here.
    detailsEpisode?.let { ep ->
        val epCache = episodeMeta?.takeIf { it.episodeId == ep.id }?.cache
        val showCache = seriesMeta?.takeIf { it.seriesId == series.id }?.cache
        val tmdbWins = metadataMode.tmdbWins
        val episodePlot = if (tmdbWins) epCache?.overview ?: ep.plot
            else ep.plot?.takeIf { it.isNotBlank() } ?: epCache?.overview
        val showPlot = if (tmdbWins) showCache?.overview ?: series.plot
            else series.plot?.takeIf { it.isNotBlank() } ?: showCache?.overview
        val still = tv.own.owntv.core.metadata.MetadataImages.backdrop(
            epCache?.backdropPath ?: epCache?.posterPath,
        ) ?: ep.imageUrl?.takeIf { it.isNotBlank() }
            ?: tv.own.owntv.core.metadata.MetadataImages.backdrop(showCache?.backdropPath)
            ?: series.backdropUrl?.takeIf { it.isNotBlank() }
        val episodeSources = remember(ep.id, ep.streamUrl, ep.alternateSources) { vm.episodeSources(ep) }
        tv.own.owntv.features.shell.components.MediaDetailsScreen(
            details = tv.own.owntv.features.shell.components.MediaDetailsUi(
                title = ep.name.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.player_episode_number, ep.episodeNumber),
                subtitle = stringResource(R.string.night_phone_episode, ep.seasonNumber, ep.episodeNumber) +
                    sep + series.name,
                backdropUrl = still,
                posterUrl = series.posterUrl?.takeIf { it.isNotBlank() }
                    ?: tv.own.owntv.core.metadata.MetadataImages.poster(showCache?.posterPath),
                genres = phoneJsonStringList(showCache?.genresJson),
                plot = episodePlot?.takeIf { it.isNotBlank() } ?: showPlot,
                cast = tv.own.owntv.core.metadata.MetadataCast.parse(showCache?.castJson),
            ),
            onExit = { detailsEpisode = null },
            modifier = Modifier.fillMaxSize(),
            onWatch = { playFromDetails(ep, null) },
            sourceLabel = phoneMarks[series.sourceId]?.text,
            sources = episodeSources.map {
                tv.own.owntv.features.shell.components.VodSourceOption(
                    it.sourceLabel, it.streamUrl, it.manifestType,
                    remembered = it.streamUrl == vm.rememberedSourceUrl(ep),
                )
            },
            onPlaySource = { index -> playFromDetails(ep, episodeSources to index) },
            onTestSources = { indices, onEach -> vm.testEpisodeSources(series, indices.mapNotNull { episodeSources.getOrNull(it) }) { i, state -> indices.getOrNull(i)?.let { onEach(it, state) } } },
            onRememberedSourceFailed = { index ->
                episodeSources.getOrNull(index)?.let { vm.forgetRememberedSource(ep, it.streamUrl) }
            },
            progressPositionMs = episodeProgress[ep.id]?.positionMs ?: 0,
            progressDurationMs = episodeProgress[ep.id]?.durationMs?.takeIf { it > 0 }
                ?: ((ep.durationSecs ?: 0) * 1000L),
        )
    }
    }
}

/** Stored JSON array of strings (TMDB genres) back to a list; empty on null/blank/bad JSON. */
private fun phoneJsonStringList(json: String?): List<String> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = org.json.JSONArray(json)
        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }.getOrDefault(emptyList())
}

private enum class PhoneFavTab { CHANNELS, MOVIES, SERIES }

/**
 * Favoritos, example 1: own phone screen (never Settings) — heart title, Canais/Filmes/Séries
 * chips, tappable list reusing More's favourite lists and removal. Long press asks before
 * removing, like the TV favourites menu. Sealed-category items stay hidden (same source).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NightPhoneFavorites(
    onPlayChannel: (Long) -> Unit,
    onPlayMovie: (Long) -> Unit,
    onOpenSeries: (Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    vm: tv.own.owntv.features.more.MoreCountsViewModel = org.koin.androidx.compose.koinViewModel(),
) {
    val lists by vm.favouriteLists.collectAsStateWithLifecycle()
    val counts by vm.favorites.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(PhoneFavTab.CHANNELS) }
    var confirmRemove by remember { mutableStateOf<Triple<MediaType, Long, String>?>(null) }
    BackHandler { onBack() }

    Column(modifier.fillMaxSize().background(PhoneBg)) {
        PhoneTitle(stringResource(R.string.night_phone_favorites), R.drawable.ic_night_heart)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { PhoneChip(stringResource(R.string.night_phone_fav_channels, counts.live), tab == PhoneFavTab.CHANNELS) { tab = PhoneFavTab.CHANNELS } }
            item { PhoneChip(stringResource(R.string.night_phone_movies_count, counts.movies), tab == PhoneFavTab.MOVIES) { tab = PhoneFavTab.MOVIES } }
            item { PhoneChip(stringResource(R.string.night_phone_series_count, counts.series), tab == PhoneFavTab.SERIES) { tab = PhoneFavTab.SERIES } }
        }
        when (tab) {
            PhoneFavTab.CHANNELS -> if (lists.live.isEmpty()) {
                PhoneEmpty(R.string.night_phone_fav_empty_channels)
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(lists.live, key = { it.id }) { channel ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PhoneCard)
                                .combinedClickable(
                                    onClick = { onPlayChannel(channel.id) },
                                    onLongClick = { confirmRemove = Triple(MediaType.LIVE, channel.id, ProviderTags.parse(channel.name).name) },
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            ChannelLogoTile(logoUrl = channel.displayLogoUrl, modifier = Modifier.size(52.dp), fill = Color.Transparent) {
                                Image(painterResource(R.drawable.ic_night_tv), null, Modifier.size(26.dp), colorFilter = ColorFilter.tint(PhoneMuted))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                androidx.tv.material3.Text(
                                    ProviderTags.parse(channel.name).name,
                                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                lists.onNow[channel.id]?.now?.title?.let {
                                    androidx.tv.material3.Text(it, color = PhoneMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            tv.own.owntv.ui.components.OwnTVIcon(
                                tv.own.owntv.ui.components.OwnTVIcon.PLAY, PhoneAccent, Modifier.size(22.dp), filled = true,
                            )
                        }
                    }
                }
            }
            PhoneFavTab.MOVIES -> if (lists.movies.isEmpty()) {
                PhoneEmpty(R.string.night_phone_fav_empty_movies)
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(lists.movies, key = { it.id }) { movie ->
                        PhoneFavVodRow(
                            name = movie.name, year = movie.year, poster = movie.posterUrl,
                            iconRes = R.drawable.ic_night_movies,
                            onClick = { onPlayMovie(movie.id) },
                            onLongClick = { confirmRemove = Triple(MediaType.MOVIE, movie.id, movie.name) },
                        )
                    }
                }
            }
            PhoneFavTab.SERIES -> if (lists.series.isEmpty()) {
                PhoneEmpty(R.string.night_phone_fav_empty_series)
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(lists.series, key = { it.id }) { show ->
                        PhoneFavVodRow(
                            name = show.name, year = show.year, poster = show.posterUrl,
                            iconRes = R.drawable.ic_night_series,
                            onClick = { onOpenSeries(show.id) },
                            onLongClick = { confirmRemove = Triple(MediaType.SERIES, show.id, show.name) },
                        )
                    }
                }
            }
        }
    }

    confirmRemove?.let { (type, id, name) ->
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable { confirmRemove = null },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp).clip(RoundedCornerShape(20.dp))
                    .background(PhoneCard).clickable(enabled = false) {}.padding(20.dp),
            ) {
                androidx.tv.material3.Text(
                    stringResource(R.string.night_phone_fav_remove_title, name),
                    color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable { confirmRemove = null }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.tv.material3.Text(stringResource(R.string.common_cancel), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(999.dp)).background(PhoneAccent)
                            .clickable { vm.removeFavourite(type, id); confirmRemove = null }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.tv.material3.Text(
                            stringResource(R.string.night_phone_fav_remove),
                            color = Color(0xFF08111F), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhoneFavVodRow(
    name: String,
    year: Int?,
    poster: String?,
    iconRes: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PhoneCard)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box(
            Modifier.width(46.dp).height(64.dp).clip(RoundedCornerShape(10.dp)).background(PhoneBg),
            contentAlignment = Alignment.Center,
        ) {
            if (!poster.isNullOrBlank()) {
                AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Image(painterResource(iconRes), null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(PhoneMuted))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            androidx.tv.material3.Text(
                name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            year?.let {
                androidx.tv.material3.Text(it.toString(), color = PhoneMuted, fontSize = 12.sp, maxLines = 1)
            }
        }
        tv.own.owntv.ui.components.OwnTVIcon(
            tv.own.owntv.ui.components.OwnTVIcon.PLAY, PhoneAccent, Modifier.size(22.dp), filled = true,
        )
    }
}
