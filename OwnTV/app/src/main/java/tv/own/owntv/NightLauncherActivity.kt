package tv.own.owntv

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import java.io.File
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

private val Night = Color(0xFF050A14)

/**
 * Night TV home. Reached three ways: a plain app-icon launch (MainActivity
 * redirects here), the device Home button when Night TV is the chosen home
 * app, and from player Settings. Layout and background come from
 * [NightPrefs]; Foco IPTV over the wolf background is the default.
 */
class NightLauncherActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // TV keeps landscape; phones rotate freely and get the portrait layout.
        requestedOrientation = if (isTelevision(this)) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        setContent {
            MaterialTheme {
                NightLauncher(
                    openPlayer = { section -> openPlayerSection(section) },
                    openChannel = { channel -> openPlayerChannel(channel) },
                    openSystemSettings = {
                        runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                            .onFailure {
                                android.widget.Toast.makeText(
                                    this, R.string.night_open_failed, android.widget.Toast.LENGTH_LONG,
                                ).show()
                            }
                    },
                    openWifi = {
                        runCatching { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                            .onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    },
                )
            }
        }
    }
}

/**
 * Opens the player through the launcher activity that is enabled right now.
 * MainActivity by name crashes when another icon colour is applied (that
 * component is disabled), which closed the app on every IPTV tile.
 */
private fun android.app.Activity.openPlayerSection(section: String?) {
    runCatching {
        startActivity(Intent().apply {
            component = tv.own.owntv.core.brand.AppIconSwitcher.launchComponent(this@openPlayerSection)
            putExtra(NightPrefs.EXTRA_OPEN_PLAYER, true)
            if (section != null) putExtra(NightPrefs.EXTRA_OPEN_SECTION, section)
        })
    }.onFailure {
        android.widget.Toast.makeText(this, R.string.night_open_failed, android.widget.Toast.LENGTH_LONG).show()
    }
}

private fun android.app.Activity.openPlayerChannel(channel: tv.own.owntv.core.database.entity.ChannelEntity) {
    runCatching {
        startActivity(Intent(Intent.ACTION_VIEW).apply {
            component = tv.own.owntv.core.brand.AppIconSwitcher.launchComponent(this@openPlayerChannel)
            data = tv.own.owntv.core.launcher.LauncherDeepLink.Live(
                sourceId = channel.sourceId, itemId = channel.id,
            ).toUri()
            putExtra(NightPrefs.EXTRA_OPEN_PLAYER, true)
        })
    }.onFailure {
        android.widget.Toast.makeText(this, R.string.night_open_failed, android.widget.Toast.LENGTH_LONG).show()
    }
}

private data class InstalledApp(val label: String, val packageName: String, val icon: android.graphics.drawable.Drawable?)

@Composable
private fun NightLauncher(
    openPlayer: (String?) -> Unit,
    openChannel: (tv.own.owntv.core.database.entity.ChannelEntity) -> Unit,
    openSystemSettings: () -> Unit,
    openWifi: () -> Unit,
) {
    val context = LocalContext.current
    var state by remember { mutableStateOf(NightPrefs.read(context)) }
    var now by remember { mutableStateOf(Date()) }
    var apps by remember { mutableStateOf(emptyList<InstalledApp>()) }
    var memory by remember { mutableStateOf(context.getString(R.string.night_unavailable)) }
    var temperature by remember { mutableStateOf(readTemperature(context)) }
    var cpu by remember { mutableStateOf(context.getString(R.string.night_percent_unavailable)) }
    var showAppLibrary by remember { mutableStateOf(false) }
    var showFavoritePicker by remember { mutableStateOf(false) }
    var showPersonalize by remember { mutableStateOf(false) }
    var crashReport by remember {
        mutableStateOf(
            runCatching {
                val f = java.io.File(java.io.File(context.filesDir, "diagnostics"), "last_crash.txt")
                if (f.exists() && System.currentTimeMillis() - f.lastModified() < 15 * 60 * 1000) {
                    f.readText().take(1500)
                } else null
            }.getOrNull(),
        )
    }
    val prefs = remember { context.getSharedPreferences("night_launcher", Context.MODE_PRIVATE) }
    var favoritePackages by remember {
        mutableStateOf(prefs.getStringSet("favorite_packages", emptySet())?.toList() ?: emptyList())
    }
    val favorites = apps.filter { it.packageName in favoritePackages }
    var channels by remember {
        mutableStateOf(emptyList<tv.own.owntv.core.database.entity.ChannelEntity>())
    }
    var coverage by remember { mutableStateOf(Triple(true, true, true)) }
    var recentMovies by remember {
        mutableStateOf(emptyList<tv.own.owntv.core.database.entity.MovieEntity>())
    }
    var recentSeries by remember {
        mutableStateOf(emptyList<tv.own.owntv.core.database.entity.SeriesEntity>())
    }
    // Reload playlists/channels every time the launcher comes back to front:
    // a playlist added inside the player must show here without restarting.
    var resumeTick by remember { mutableStateOf(0) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(resumeTick) {
        coverage = runCatching {
            val settings: tv.own.owntv.core.settings.SettingsRepository = org.koin.core.context.GlobalContext.get().get()
            val sourceDao: tv.own.owntv.core.database.dao.SourceDao = org.koin.core.context.GlobalContext.get().get()
            val profileId = settings.activeProfileIdNow()
            val sources = (if (profileId < 0) emptyList() else sourceDao.observeForProfile(profileId).first())
                .ifEmpty { sourceDao.observeAll().first() }
            // Several playlists work together: a section is covered when ANY
            // playlist provides it (one for channels, another for movies...).
            Triple(
                sources.any { it.syncLive },
                sources.any { it.syncMovies },
                sources.any { it.syncSeries },
            )
        }.getOrDefault(Triple(true, true, true))
        channels = runCatching {
            val settings: tv.own.owntv.core.settings.SettingsRepository = org.koin.core.context.GlobalContext.get().get()
            val dao: tv.own.owntv.core.database.dao.ChannelDao = org.koin.core.context.GlobalContext.get().get()
            val profileId = settings.activeProfileIdNow()
            val favs = if (profileId < 0) emptyList() else dao.favoritesListAlpha(profileId).first()
            val recent = if (profileId < 0) emptyList() else dao.recentlyWatched(profileId, 24).first()
            val picked = NightChannelGroups.dedupe(favs + recent).take(24)
            picked.ifEmpty {
                // Just added a playlist: show its first channels, not an empty row.
                val sourceDao: tv.own.owntv.core.database.dao.SourceDao =
                    org.koin.core.context.GlobalContext.get().get()
                val ids = sourceDao.observeAll().first().filter { it.syncLive }.map { it.id }
                if (ids.isEmpty()) emptyList()
                else NightChannelGroups.dedupe(dao.allForSources(ids, 60)).take(24)
            }
        }.getOrDefault(emptyList())
    }

    LaunchedEffect(resumeTick) {
        // Phone launcher recent rows: newest by release year, one card per title+year.
        recentMovies = runCatching {
            val sourceDao: tv.own.owntv.core.database.dao.SourceDao =
                org.koin.core.context.GlobalContext.get().get()
            val dao: tv.own.owntv.core.database.dao.MovieDao =
                org.koin.core.context.GlobalContext.get().get()
            val ids = sourceDao.observeAll().first().filter { it.syncMovies }.map { it.id }
            if (ids.isEmpty()) emptyList()
            else dao.snapshotRecent(ids, 80)
                .sortedByDescending { !it.posterUrl.isNullOrBlank() }
                .distinctBy { it.nameKey to (it.year ?: it.parsedYear) }.take(12)
        }.getOrDefault(emptyList())
        recentSeries = runCatching {
            val sourceDao: tv.own.owntv.core.database.dao.SourceDao =
                org.koin.core.context.GlobalContext.get().get()
            val dao: tv.own.owntv.core.database.dao.SeriesDao =
                org.koin.core.context.GlobalContext.get().get()
            val ids = sourceDao.observeAll().first().filter { it.syncSeries }.map { it.id }
            if (ids.isEmpty()) emptyList()
            else dao.snapshotRecent(ids, 80)
                .sortedByDescending { !it.posterUrl.isNullOrBlank() }
                .distinctBy { it.nameKey to (it.year ?: it.parsedYear) }.take(12)
        }.getOrDefault(emptyList())
    }

    LaunchedEffect(Unit) {
        apps = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { installedApps(context) }
    }
    // Night TV: update card on the launcher itself, not hidden in player settings.
    val updateManager = remember {
        runCatching { org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.update.UpdateManager>() }.getOrNull()
    }
    val updateState by (updateManager?.state ?: kotlinx.coroutines.flow.MutableStateFlow<tv.own.owntv.core.update.UpdateManager.State>(tv.own.owntv.core.update.UpdateManager.State.Idle))
        .collectAsState()
    var updateDismissed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val settings = runCatching { org.koin.core.context.GlobalContext.get().get<tv.own.owntv.core.settings.SettingsRepository>() }.getOrNull()
        if (settings?.updateCheckOnStart?.first() != false) updateManager?.check()
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            if (state.showMetrics) {
                memory = readMemory(context)
                temperature = readTemperature(context)
                cpu = readCpuUsage(context)
            }
            delay(if (isLowRamDevice(context)) 10_000 else 3_000)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
        NightBackground(state)
        val phonePortrait = maxHeight > maxWidth && maxWidth < 600.dp
        if (phonePortrait && state.layout == NightPrefs.Layout.PHONE) {
            PhoneLauncher(
                now = now, channels = channels, coverage = coverage,
                recentMovies = recentMovies, recentSeries = recentSeries,
                openPlayer = openPlayer, openChannel = openChannel,
                onPersonalize = { showPersonalize = true },
                onWifi = openWifi, onSystemSettings = openSystemSettings,
            )
        } else when (state.layout) {
            NightPrefs.Layout.SIDE_RAIL -> Row(Modifier.fillMaxSize()) {
                SideRail(
                    onLive = { openPlayer("live") },
                    onSports = { openPlayer("sports") },
                    onMovies = { openPlayer("movies") },
                    onSeries = { openPlayer("series") },
                    onApps = { showAppLibrary = true },
                    onPersonalize = { showPersonalize = true },
                    onDns = { openPlayer("dns") },
                    onSettings = { openPlayer("settings") },
                )
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                        .padding(horizontal = 36.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Header(now, state.showMetrics, memory, cpu, temperature, showLogo = false)
                    ActionRow(
                        onPersonalize = { showPersonalize = true },
                        onDns = { openPlayer("dns") },
                        onWifi = openWifi,
                        onPlayerSettings = { openPlayer("settings") },
                        onSystemSettings = openSystemSettings,
                        onOptimize = {
                            runCatching { coil3.SingletonImageLoader.get(context).memoryCache?.clear() }
                            memory = readMemory(context)
                            Toast.makeText(context, R.string.night_optimized, Toast.LENGTH_LONG).show()
                        },
                    )
                    ChannelsRow(channels, openChannel, openPlayer)
                    FavoritesRow(favorites, openPlayer, { showAppLibrary = true }, { showFavoritePicker = true })
                    AppsRow(apps)
                }
            }
            NightPrefs.Layout.MINIMAL -> Column(
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 48.dp, vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Spacer(Modifier.height(4.dp))
                Image(
                    painterResource(R.drawable.night_logo), contentDescription = null,
                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)),
                )
                Text(
                    DateFormat.getTimeFormat(context).format(now),
                    color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    DateFormat.getMediumDateFormat(context).format(now),
                    color = NightMuted, fontSize = 18.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FavoriteTile(stringResource(R.string.night_live_tv), stringResource(R.string.night_last_channel), onClick = { openPlayer("live") }, accent = NightCyan)
                    FavoriteTile(stringResource(R.string.night_sports), stringResource(R.string.night_sports_subtitle), onClick = { openPlayer("sports") }, accent = Color(0xFFF59E0B))
                    FavoriteTile(stringResource(R.string.night_movies), stringResource(R.string.night_continue), onClick = { openPlayer("movies") }, accent = Color(0xFF38BDF8))
                    FavoriteTile(stringResource(R.string.night_series), stringResource(R.string.night_continue), onClick = { openPlayer("series") }, accent = Color(0xFF818CF8))
                    FavoriteTile(stringResource(R.string.night_all_apps), stringResource(R.string.night_app_library), onClick = { showAppLibrary = true }, accent = Color(0xFFFBBF24))
                    FavoriteTile(stringResource(R.string.night_personalize), stringResource(R.string.night_background), onClick = { showPersonalize = true }, accent = Color(0xFF34D399))
                }
                ChannelsRow(channels, openChannel, openPlayer)
                ActionRow(
                    onPersonalize = { showPersonalize = true },
                    onDns = { openPlayer("dns") },
                    onWifi = openWifi,
                    onPlayerSettings = { openPlayer("settings") },
                    onSystemSettings = openSystemSettings,
                    onOptimize = {
                        runCatching { coil3.SingletonImageLoader.get(context).memoryCache?.clear() }
                        memory = readMemory(context)
                        Toast.makeText(context, R.string.night_optimized, Toast.LENGTH_LONG).show()
                    },
                )
            }
            else -> Column(
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 42.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Header(now, state.showMetrics, memory, cpu, temperature)
                ActionRow(
                    onPersonalize = { showPersonalize = true },
                    onDns = { openPlayer("dns") },
                    onWifi = openWifi,
                    onPlayerSettings = { openPlayer("settings") },
                    onSystemSettings = openSystemSettings,
                    onOptimize = {
                        runCatching { coil3.SingletonImageLoader.get(context).memoryCache?.clear() }
                        memory = readMemory(context)
                        Toast.makeText(context, R.string.night_optimized, Toast.LENGTH_LONG).show()
                    },
                )
                run {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        HeroTile(
                            stringResource(R.string.night_live_tv),
                            stringResource(if (coverage.first) R.string.night_channels_subtitle else R.string.night_add_channels_list),
                            onClick = { openPlayer(if (coverage.first) "live" else "sources") },
                            accent = NightCyan, modifier = Modifier.weight(1.4f),
                        )
                        HeroTile(
                            stringResource(R.string.night_sports),
                            stringResource(if (coverage.first) R.string.night_sports_subtitle else R.string.night_add_channels_list),
                            onClick = { openPlayer(if (coverage.first) "sports" else "sources") },
                            accent = Color(0xFFF59E0B), modifier = Modifier.weight(1f),
                        )
                        HeroTile(
                            stringResource(R.string.night_movies),
                            stringResource(if (coverage.second) R.string.night_movies_subtitle else R.string.night_add_movies_list),
                            onClick = { openPlayer(if (coverage.second) "movies" else "sources") },
                            accent = Color(0xFF38BDF8), modifier = Modifier.weight(1f),
                        )
                        HeroTile(
                            stringResource(R.string.night_series),
                            stringResource(if (coverage.third) R.string.night_series_subtitle else R.string.night_add_series_list),
                            onClick = { openPlayer(if (coverage.third) "series" else "sources") },
                            accent = Color(0xFF818CF8), modifier = Modifier.weight(1f),
                        )
                        HeroTile(
                            stringResource(R.string.night_add_playlist), stringResource(R.string.night_m3u_xtream),
                            onClick = { openPlayer("sources") }, accent = Color(0xFF34D399), modifier = Modifier.weight(1f),
                        )
                    }
                    ChannelsRow(channels, openChannel, openPlayer)
                    FavoritesRow(favorites, openPlayer, { showAppLibrary = true }, { showFavoritePicker = true })
                    AppsRow(apps)
                }
            }
        }

        val availableUpdate = updateState as? tv.own.owntv.core.update.UpdateManager.State.Available
        val downloadingUpdate = updateState as? tv.own.owntv.core.update.UpdateManager.State.Downloading
        if (!updateDismissed && (availableUpdate != null || downloadingUpdate != null)) {
            Column(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)
                    .background(Color(0xE6101B2D), RoundedCornerShape(20.dp)).padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    if (downloadingUpdate != null) stringResource(R.string.night_update_downloading, downloadingUpdate.percent)
                    else stringResource(R.string.night_update_available, availableUpdate!!.info.version),
                    color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                )
                if (availableUpdate != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        NightChip(stringResource(R.string.night_update_now), selected = true) { updateManager?.downloadAndInstall() }
                        NightChip(stringResource(R.string.night_update_later), selected = false) { updateDismissed = true }
                    }
                }
            }
        }

        if (crashReport != null) {
            Dialog(onDismissRequest = { crashReport = null }) {
                Column(
                    Modifier.fillMaxWidth().background(Color(0xFF101B2D), RoundedCornerShape(20.dp)).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.night_crash_title), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.night_crash_hint), color = NightMuted, fontSize = 13.sp)
                    Text(crashReport.orEmpty(), color = Color(0xFFBFE3FF), fontSize = 11.sp)
                    NightChip(stringResource(R.string.night_close), selected = true) {
                        runCatching {
                            java.io.File(java.io.File(context.filesDir, "diagnostics"), "last_crash.txt").delete()
                        }
                        crashReport = null
                    }
                }
            }
        }
        if (showAppLibrary) AppLibraryDialog(
            apps = apps,
            title = stringResource(R.string.night_all_apps),
            onDismiss = { showAppLibrary = false },
            onOpen = { pkg -> showAppLibrary = false; launchPackage(context, pkg) },
        )
        if (showFavoritePicker) AppLibraryDialog(
            apps = apps,
            title = stringResource(R.string.night_pick_app),
            onDismiss = { showFavoritePicker = false },
            onOpen = { pkg ->
                favoritePackages = (favoritePackages + pkg).distinct()
                prefs.edit().putStringSet("favorite_packages", favoritePackages.toSet()).apply()
                showFavoritePicker = false
            },
        )
        if (showPersonalize) {
            Dialog(
                onDismissRequest = { showPersonalize = false },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Column(
                    Modifier.fillMaxWidth(if (phonePortrait) 0.96f else 0.86f)
                        .fillMaxHeight(if (phonePortrait) 0.96f else 0.92f)
                        .background(Color(0xF20A1424), RoundedCornerShape(24.dp))
                        .border(BorderStroke(1.dp, Color(0x5538BDF8)), RoundedCornerShape(24.dp)),
                ) {
                    NightPersonalizationPanel(
                        modifier = Modifier.weight(1f),
                        onStateChanged = { state = it },
                        compact = phonePortrait,
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(if (phonePortrait) 12.dp else 20.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        NightChip(stringResource(R.string.night_close), selected = true) { showPersonalize = false }
                    }
                }
            }
        }
    }
}

@Composable
private fun NightBackground(state: NightPrefs.State) {
    val context = LocalContext.current
    // The Light RAM profile skips the blur pass entirely.
    val blurModifier = if (state.blurDp > 0 && state.ramProfile != NightPrefs.RamProfile.LIGHT && !isLowRamDevice(context)) {
        Modifier.blur(state.blurDp.dp)
    } else {
        Modifier
    }
    when (state.backgroundMode) {
        NightPrefs.BackgroundMode.WOLF -> Image(
            painterResource(R.drawable.night_background), contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().then(blurModifier),
        )
        NightPrefs.BackgroundMode.CUSTOM -> {
            val model: Any = if (state.customBackgroundPath.startsWith("content://")) {
                Uri.parse(state.customBackgroundPath)
            } else {
                File(state.customBackgroundPath)
            }
            AsyncImage(
                model = model, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(blurModifier),
            )
        }
        NightPrefs.BackgroundMode.GRADIENT -> Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF0D254C), Color(0xFF071124), Night)),
            ),
        )
        NightPrefs.BackgroundMode.BLACK -> Box(Modifier.fillMaxSize().background(Color.Black))
    }
    if (state.backgroundMode == NightPrefs.BackgroundMode.WOLF ||
        state.backgroundMode == NightPrefs.BackgroundMode.CUSTOM
    ) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        Color.Black.copy(alpha = state.dimPercent / 100f * 0.7f),
                        Color.Black.copy(alpha = state.dimPercent / 100f),
                    ),
                ),
            ),
        )
    }
}

@Composable
private fun Header(now: Date, showMetrics: Boolean, memory: String, cpu: String, temperature: String, showLogo: Boolean = true) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (showLogo) {
            Image(
                painterResource(R.drawable.night_logo), contentDescription = null,
                modifier = Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)),
            )
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(greeting(context, now), color = NightCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    DateFormat.getTimeFormat(context).format(now),
                    color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    DateFormat.getMediumDateFormat(context).format(now),
                    color = Color.White.copy(alpha = 0.88f), fontSize = 15.sp,
                    maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 6.dp),
                )
            }
        }
        if (showMetrics) {
            MetricPill(stringResource(R.string.night_ram), memory)
            Spacer(Modifier.width(10.dp))
            MetricPill(stringResource(R.string.night_cpu), cpu)
            Spacer(Modifier.width(10.dp))
            MetricPill(stringResource(R.string.night_temperature), temperature)
        }
    }
}

@Composable
private fun ActionRow(
    onPersonalize: () -> Unit,
    onDns: () -> Unit,
    onWifi: () -> Unit,
    onPlayerSettings: () -> Unit,
    onSystemSettings: () -> Unit,
    onOptimize: () -> Unit,
) {
    val context = LocalContext.current
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ActionTile(stringResource(R.string.night_personalize), onClick = onPersonalize) }
        item { ActionTile(stringResource(R.string.night_dns), onClick = onDns) }
        item { ActionTile(stringResource(R.string.night_wifi), onClick = onWifi) }
        item { ActionTile(stringResource(R.string.night_optimize), onClick = onOptimize) }
        item { ActionTile(stringResource(R.string.night_store), onClick = { openStore(context) }) }
        item { ActionTile(stringResource(R.string.night_player_settings), onClick = onPlayerSettings) }
        item { ActionTile(stringResource(R.string.night_system_settings), onClick = onSystemSettings) }
    }
}

@Composable
private fun FavoritesRow(
    favorites: List<InstalledApp>,
    openPlayer: (String?) -> Unit,
    onAllApps: () -> Unit,
    onAddFavorite: () -> Unit,
) {
    val context = LocalContext.current
    var showIptvMenu by remember { mutableStateOf(false) }
    if (showIptvMenu) {
        Dialog(onDismissRequest = { showIptvMenu = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(
                Modifier.background(Color(0xFF101B2D), RoundedCornerShape(20.dp)).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(stringResource(R.string.night_iptv), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    FavoriteTile(stringResource(R.string.night_live_tv), stringResource(R.string.night_channels_subtitle),
                        onClick = { showIptvMenu = false; openPlayer("live") }, accent = NightCyan, compact = true)
                    FavoriteTile(stringResource(R.string.night_movies), stringResource(R.string.night_movies_subtitle),
                        onClick = { showIptvMenu = false; openPlayer("movies") }, accent = Color(0xFF38BDF8), compact = true)
                    FavoriteTile(stringResource(R.string.night_series), stringResource(R.string.night_series_subtitle),
                        onClick = { showIptvMenu = false; openPlayer("series") }, accent = Color(0xFF818CF8), compact = true)
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(R.string.night_favorites), NightCyan)
            Spacer(Modifier.width(16.dp))
            Text(stringResource(R.string.night_remote_hint), color = NightMuted, fontSize = 13.sp)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                FavoriteTile(
                    stringResource(R.string.night_iptv), stringResource(R.string.night_live_movies_series),
                    onClick = { showIptvMenu = true }, accent = NightCyan,
                )
            }
            item {
                FavoriteTile(
                    stringResource(R.string.night_all_apps), stringResource(R.string.night_app_library),
                    onClick = onAllApps, accent = Color(0xFF38BDF8),
                )
            }
            item {
                FavoriteTile(
                    stringResource(R.string.night_add_favorite), stringResource(R.string.night_pick_app),
                    onClick = onAddFavorite, accent = Color(0xFF38BDF8),
                )
            }
            items(favorites, key = { "favorite-${it.packageName}" }) { app ->
                AppTile(app, accent = NightCyan) { launchPackage(context, app.packageName) }
            }
        }
    }
}

@Composable
private fun ChannelsRow(
    channels: List<tv.own.owntv.core.database.entity.ChannelEntity>,
    openChannel: (tv.own.owntv.core.database.entity.ChannelEntity) -> Unit,
    openPlayer: (String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.night_channels), NightCyan)
        if (channels.isEmpty()) {
            FavoriteTile(
                stringResource(R.string.night_no_channels), stringResource(R.string.night_no_channels_hint),
                onClick = { openPlayer("live") }, accent = NightCyan,
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(channels, key = { "channel-${it.id}" }) { channel ->
                    FocusTile(onClick = { openChannel(channel) }, modifier = Modifier.width(214.dp).height(120.dp)) {
                        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            if (!channel.logoUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = channel.logoUrl, contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.height(44.dp).fillMaxWidth(),
                                )
                            } else {
                                Text(stringResource(R.string.night_card_symbol), color = NightCyan, fontSize = 23.sp)
                            }
                            Text(
                                channel.name, color = Color.White, fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppsRow(apps: List<InstalledApp>) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(R.string.night_apps), Color(0xFFFBBF24))
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.night_installed_apps), color = NightMuted, fontSize = 13.sp)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(apps.take(24), key = { it.packageName }) { app ->
                AppTile(app, accent = Color(0xFFFBBF24), compact = true) { launchPackage(context, app.packageName) }
            }
        }
    }
}

@Composable
private fun SideRail(
    onLive: () -> Unit,
    onSports: () -> Unit,
    onMovies: () -> Unit,
    onSeries: () -> Unit,
    onApps: () -> Unit,
    onPersonalize: () -> Unit,
    onDns: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(
        Modifier.width(168.dp).fillMaxHeight()
            .background(Color(0xB30A1424))
            .verticalScroll(rememberScrollState())
            .padding(vertical = 20.dp, horizontal = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Image(
            painterResource(R.drawable.night_logo), contentDescription = null,
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)),
        )
        RailButton(stringResource(R.string.night_live_tv), onLive)
        RailButton(stringResource(R.string.night_sports), onSports)
        RailButton(stringResource(R.string.night_movies), onMovies)
        RailButton(stringResource(R.string.night_series), onSeries)
        RailButton(stringResource(R.string.night_all_apps), onApps)
    }
}

@Composable
private fun RailButton(label: String, onClick: () -> Unit) {
    FocusTile(onClick = onClick, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun AppLibraryDialog(apps: List<InstalledApp>, title: String, onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().background(Color(0xFF101B2D), RoundedCornerShape(20.dp)).padding(24.dp),
        ) {
            Text(title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            Spacer(Modifier.height(14.dp))
            LazyColumn(Modifier.height(440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(apps, key = { it.packageName }) { app ->
                    Row(
                        Modifier.fillMaxWidth().height(52.dp)
                            .background(NightPanel, RoundedCornerShape(10.dp))
                            .clickable { onOpen(app.packageName) }.focusable()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(app.label, color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.night_back_to_close), color = NightMuted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SectionTitle(title: String, color: Color) {
    Text(
        title, color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.background(NightPanel, RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun MetricPill(label: String, value: String) {
    Column(
        Modifier.background(NightPanel, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = NightMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Text(value, color = NightCyan, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ActionTile(label: String, onClick: () -> Unit) {
    FocusTile(onClick = onClick, modifier = Modifier.width(150.dp).height(54.dp)) {
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HeroTile(title: String, subtitle: String, onClick: () -> Unit, accent: Color, modifier: Modifier = Modifier) {
    FocusTile(onClick = onClick, modifier = modifier.height(150.dp)) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text("▶", color = accent, fontSize = 30.sp)
            Column {
                Text(title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = NightMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun FavoriteTile(title: String, subtitle: String, onClick: () -> Unit, accent: Color, compact: Boolean = false) {
    FocusTile(onClick = onClick, modifier = Modifier.width(if (compact) 180.dp else 214.dp).height(if (compact) 96.dp else 120.dp)) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.night_card_symbol), color = accent, fontSize = if (compact) 18.sp else 23.sp)
            Column {
                Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = NightMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun AppTile(app: InstalledApp, accent: Color, compact: Boolean = false, onClick: () -> Unit) {
    FocusTile(onClick = onClick, modifier = Modifier.width(if (compact) 180.dp else 214.dp).height(if (compact) 96.dp else 120.dp)) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            if (app.icon != null) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx -> android.widget.ImageView(ctx).apply { setImageDrawable(app.icon) } },
                    modifier = Modifier.size(if (compact) 36.dp else 48.dp),
                )
            } else {
                Text(stringResource(R.string.night_card_symbol), color = accent, fontSize = if (compact) 18.sp else 23.sp)
            }
            Text(
                app.label, color = Color.White, fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FocusTile(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "focus scale")
    Box(
        modifier.scale(scale)
            .background(NightPanel, RoundedCornerShape(14.dp))
            .border(
                BorderStroke(if (focused) 2.dp else 1.dp, if (focused) NightCyan else Color(0x3338BDF8)),
                RoundedCornerShape(14.dp),
            )
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

private fun greeting(context: Context, date: Date): String {
    val hour = java.util.Calendar.getInstance().apply { time = date }.get(java.util.Calendar.HOUR_OF_DAY)
    return when (hour) {
        in 5..11 -> context.getString(R.string.night_greeting_morning)
        in 12..17 -> context.getString(R.string.night_greeting_afternoon)
        else -> context.getString(R.string.night_greeting_evening)
    }
}

@Suppress("DEPRECATION")
private fun installedApps(context: Context): List<InstalledApp> = runCatching {
    context.packageManager.getInstalledApplications(0)
        .filter { it.packageName != context.packageName && context.packageManager.getLaunchIntentForPackage(it.packageName) != null }
        .map { InstalledApp(context.packageManager.getApplicationLabel(it).toString(), it.packageName, runCatching { context.packageManager.getApplicationIcon(it) }.getOrNull()) }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
}.getOrDefault(emptyList())

private fun readMemory(context: Context): String = runCatching {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
    val usedMb = (info.totalMem - info.availMem) / (1024 * 1024)
    val totalMb = info.totalMem / (1024 * 1024)
    context.getString(R.string.night_memory_format, usedMb / 1024f, totalMb / 1024f)
}.getOrDefault(context.getString(R.string.night_unavailable))

private var previousCpuSample: Pair<Long, Long>? = null

private fun readCpuUsage(context: Context): String = runCatching {
    val cpuMs = android.os.Process.getElapsedCpuTime()
    val wallMs = android.os.SystemClock.elapsedRealtime()
    val previous = previousCpuSample
    previousCpuSample = cpuMs to wallMs
    if (previous == null || wallMs <= previous.second) {
        context.getString(R.string.night_percent_unavailable)
    } else {
        val pct = ((cpuMs - previous.first) * 100 / (wallMs - previous.second)).toInt()
        context.getString(R.string.night_percent_format, pct.coerceIn(0, 100))
    }
}.getOrDefault(context.getString(R.string.night_percent_unavailable))

private fun readTemperature(context: Context): String = runCatching {
    val file = File("/sys/class/thermal/thermal_zone0/temp")
    val raw = file.readText().trim().toFloat()
    val celsius = if (raw > 1000) raw / 1000f else raw
    context.getString(R.string.night_celsius_format, celsius.toInt())
}.getOrDefault(context.getString(R.string.night_celsius_unavailable))

private fun openStore(context: Context) {
    val market = context.packageManager.getLaunchIntentForPackage("com.android.vending")
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store"))
    runCatching { context.startActivity(market) }
}

private fun launchPackage(context: Context, packageName: String) {
    context.packageManager.getLaunchIntentForPackage(packageName)?.let { runCatching { context.startActivity(it) } }
}


internal fun isTelevision(context: Context): Boolean {
    val uiMode = context.getSystemService(android.app.UiModeManager::class.java)
    return uiMode?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature("android.software.leanback")
}

/** Phone portrait home (approved modern mock). TV/landscape never reach here. */
@Composable
private fun PhoneLauncher(
    now: Date,
    channels: List<tv.own.owntv.core.database.entity.ChannelEntity>,
    coverage: Triple<Boolean, Boolean, Boolean>,
    recentMovies: List<tv.own.owntv.core.database.entity.MovieEntity>,
    recentSeries: List<tv.own.owntv.core.database.entity.SeriesEntity>,
    openPlayer: (String?) -> Unit,
    openChannel: (tv.own.owntv.core.database.entity.ChannelEntity) -> Unit,
    onPersonalize: () -> Unit,
    onWifi: () -> Unit,
    onSystemSettings: () -> Unit,
) {
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    val hour = java.util.Calendar.getInstance().apply { time = now }.get(java.util.Calendar.HOUR_OF_DAY)
    val greeting = stringResource(
        when (hour) {
            in 5..11 -> R.string.night_phone_greeting_morning
            in 12..17 -> R.string.night_phone_greeting_afternoon
            else -> R.string.night_phone_greeting_evening
        },
    )
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .background(
                        Brush.linearGradient(listOf(Color(0xFF123A6E), Color(0xFF2F7FE0), Color(0xFF7DB8FF))),
                        RoundedCornerShape(24.dp),
                    )
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    DateFormat.getMediumDateFormat(context).format(now).uppercase(Locale.getDefault()),
                    color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                )
                Text(greeting, color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp)
                        .background(Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))
                        .clickable { openPlayer("search") }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(painterResource(R.drawable.ic_night_search), contentDescription = null, colorFilter = ColorFilter.tint(Color.White), modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.night_phone_search), color = Color.White, fontSize = 14.sp)
                }
            }
            val first = channels.firstOrNull()
            Row(
                Modifier.fillMaxWidth()
                    .background(Color(0xE6101C30), RoundedCornerShape(20.dp))
                    .border(BorderStroke(1.dp, Color(0x22FFFFFF)), RoundedCornerShape(20.dp))
                    .clickable { if (first != null) openChannel(first) else openPlayer(if (coverage.first) "live" else "sources") }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier.size(52.dp).background(Color(0xFF2F7FE0), RoundedCornerShape(50)),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(R.string.night_play_symbol), color = Color.White, fontSize = 20.sp) }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.night_phone_continue), color = Color(0xFF7DB8FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(
                        first?.name ?: stringResource(R.string.night_live_tv),
                        color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(stringResource(R.string.night_last_channel), color = NightMuted, fontSize = 12.sp)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PhoneShortcut(stringResource(R.string.night_live_tv), R.drawable.ic_night_tv, NightCyan, Modifier.weight(1f)) {
                    openPlayer(if (coverage.first) "live" else "sources")
                }
                PhoneShortcut(stringResource(R.string.night_sports), R.drawable.ic_night_ball, Color(0xFFF59E0B), Modifier.weight(1f)) {
                    openPlayer(if (coverage.first) "sports" else "sources")
                }
                PhoneShortcut(stringResource(R.string.night_movies), R.drawable.ic_night_movies, Color(0xFF38BDF8), Modifier.weight(1f)) {
                    openPlayer(if (coverage.second) "movies" else "sources")
                }
                PhoneShortcut(stringResource(R.string.night_series), R.drawable.ic_night_series, Color(0xFF818CF8), Modifier.weight(1f)) {
                    openPlayer(if (coverage.third) "series" else "sources")
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.night_phone_recent), color = Color.White,
                    fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.night_phone_see_all), color = NightCyan, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { openPlayer(if (coverage.first) "live" else "sources") },
                )
            }
            if (channels.isEmpty()) {
                FavoriteTile(
                    stringResource(R.string.night_no_channels), stringResource(R.string.night_no_channels_hint),
                    onClick = { openPlayer("sources") }, accent = NightCyan,
                )
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(channels, key = { "phone-channel-${it.id}" }) { channel ->
                        Column(
                            Modifier.width(120.dp)
                                .background(Color(0xE614263F), RoundedCornerShape(16.dp))
                                .clickable { openChannel(channel) }
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!channel.logoUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = channel.logoUrl, contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.height(44.dp).fillMaxWidth(),
                                )
                            } else {
                                Text(stringResource(R.string.night_card_symbol), color = NightCyan, fontSize = 22.sp)
                            }
                            Text(
                                channel.name, color = Color.White, fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (recentMovies.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.home_row_recent_movies), color = Color.White,
                        fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(R.string.night_phone_see_all), color = NightCyan, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { openPlayer(if (coverage.second) "movies" else "sources") },
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recentMovies, key = { "phone-movie-${it.id}" }) { movie ->
                        Column(Modifier.width(110.dp).clickable {
                            val act = context as? android.app.Activity
                            if (act != null) act.openPlayerMovie(movie)
                            else openPlayer(if (coverage.second) "movies" else "sources")
                        }) {
                            if (!movie.posterUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = movie.posterUrl, contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.width(110.dp).height(165.dp)
                                        .clip(RoundedCornerShape(14.dp)),
                                )
                            } else {
                                Box(
                                    Modifier.width(110.dp).height(165.dp)
                                        .background(Color(0xE614263F), RoundedCornerShape(14.dp))
                                        .padding(10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        movie.name, color = Color(0xFF9FB0C8), fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold, maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                movie.name, color = Color.White, fontSize = 13.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (recentSeries.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.home_row_recent_series), color = Color.White,
                        fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(R.string.night_phone_see_all), color = NightCyan, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { openPlayer(if (coverage.third) "series" else "sources") },
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recentSeries, key = { "phone-series-${it.id}" }) { series ->
                        Column(Modifier.width(110.dp).clickable {
                            val act = context as? android.app.Activity
                            if (act != null) act.openPlayerSeries(series)
                            else openPlayer(if (coverage.third) "series" else "sources")
                        }) {
                            if (!series.posterUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = series.posterUrl, contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.width(110.dp).height(165.dp)
                                        .clip(RoundedCornerShape(14.dp)),
                                )
                            } else {
                                Box(
                                    Modifier.width(110.dp).height(165.dp)
                                        .background(Color(0xE614263F), RoundedCornerShape(14.dp))
                                        .padding(10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        series.name, color = Color(0xFF9FB0C8), fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold, maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                series.name, color = Color.White, fontSize = 13.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp)
                .background(Color(0xF2101C30), RoundedCornerShape(50))
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneBarItem(stringResource(R.string.night_phone_home), R.drawable.ic_night_home, selected = true) { }
            PhoneBarItem(stringResource(R.string.night_phone_favorites), R.drawable.ic_night_heart, selected = false) { openPlayer("favorites") }
            PhoneBarItem(stringResource(R.string.night_phone_playlist), R.drawable.ic_night_list, selected = false) { openPlayer("sources") }
            PhoneBarItem(stringResource(R.string.night_phone_settings), R.drawable.ic_night_gear, selected = false) { showSettings = true }
        }
    }
    if (showSettings) {
        // Ajustes as tappable cards: Personalizar, DNS, Wi-Fi, player settings, recordings/
        // downloads (the existing Downloads section, unreachable on the phone before) and
        // Android settings. Same destinations as the old rows.
        NightPhoneLauncherSettings(
            onPersonalize = { showSettings = false; onPersonalize() },
            onDns = { showSettings = false; openPlayer("dns") },
            onWifi = { showSettings = false; onWifi() },
            onPlayerSettings = { showSettings = false; openPlayer("player-settings") },
            onDownloads = { showSettings = false; openPlayer("downloads") },
            onSettings = { showSettings = false; openPlayer("settings") },
            onSystemSettings = { showSettings = false; onSystemSettings() },
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun PhoneShortcut(label: String, iconRes: Int, accent: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.fillMaxWidth().height(64.dp)
                .background(Color(0xE614263F), RoundedCornerShape(18.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Image(painterResource(iconRes), contentDescription = label, colorFilter = ColorFilter.tint(accent), modifier = Modifier.size(30.dp)) }
        Text(label, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PhoneBarItem(label: String, iconRes: Int, selected: Boolean, onClick: () -> Unit) {
    val tint = if (selected) Color(0xFF7DB8FF) else Color.White
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Image(painterResource(iconRes), contentDescription = label, colorFilter = ColorFilter.tint(tint), modifier = Modifier.size(22.dp))
        Text(label, color = tint, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

internal fun isLowRamDevice(context: android.content.Context): Boolean {
    val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return false
    val info = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    return am.isLowRamDevice || info.totalMem in 1 until 2_000_000_000L
}


private fun android.app.Activity.openPlayerMovie(
    movie: tv.own.owntv.core.database.entity.MovieEntity,
) {
    runCatching {
        startActivity(Intent(Intent.ACTION_VIEW).apply {
            component = tv.own.owntv.core.brand.AppIconSwitcher.launchComponent(this@openPlayerMovie)
            data = tv.own.owntv.core.launcher.LauncherDeepLink.Movie(
                sourceId = movie.sourceId, itemId = movie.id,
            ).toUri()
            putExtra(NightPrefs.EXTRA_OPEN_PLAYER, true)
        })
    }.onFailure {
        android.widget.Toast.makeText(this, R.string.night_open_failed, android.widget.Toast.LENGTH_LONG).show()
    }
}


private fun android.app.Activity.openPlayerSeries(
    series: tv.own.owntv.core.database.entity.SeriesEntity,
) {
    runCatching {
        startActivity(Intent(Intent.ACTION_VIEW).apply {
            component = tv.own.owntv.core.brand.AppIconSwitcher.launchComponent(this@openPlayerSeries)
            data = tv.own.owntv.core.launcher.LauncherDeepLink.Episode(
                seriesSourceId = series.sourceId, seriesItemId = series.id,
            ).toUri()
            putExtra(NightPrefs.EXTRA_OPEN_PLAYER, true)
        })
    }.onFailure {
        android.widget.Toast.makeText(this, R.string.night_open_failed, android.widget.Toast.LENGTH_LONG).show()
    }
}
