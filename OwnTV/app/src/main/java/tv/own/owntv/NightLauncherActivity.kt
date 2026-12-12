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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        setContent {
            MaterialTheme {
                NightLauncher(
                    openPlayer = { section ->
                        startActivity(Intent(this, MainActivity::class.java).apply {
                            putExtra(NightPrefs.EXTRA_OPEN_PLAYER, true)
                            if (section != null) putExtra(NightPrefs.EXTRA_OPEN_SECTION, section)
                        })
                    },
                    openSystemSettings = { startActivity(Intent(Settings.ACTION_SETTINGS)) },
                    openWifi = {
                        runCatching { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                            .onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    },
                )
            }
        }
    }
}

private data class InstalledApp(val label: String, val packageName: String)

@Composable
private fun NightLauncher(
    openPlayer: (String?) -> Unit,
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
    val prefs = remember { context.getSharedPreferences("night_launcher", Context.MODE_PRIVATE) }
    var favoritePackages by remember {
        mutableStateOf(prefs.getStringSet("favorite_packages", emptySet())?.toList() ?: emptyList())
    }
    val favorites = apps.filter { it.packageName in favoritePackages }

    LaunchedEffect(Unit) {
        apps = installedApps(context)
        while (true) {
            now = Date()
            if (state.showMetrics) {
                memory = readMemory(context)
                temperature = readTemperature(context)
                cpu = readCpuUsage(context)
            }
            delay(5_000)
        }
    }

    Box(Modifier.fillMaxSize().background(Night)) {
        NightBackground(state)
        when (state.layout) {
            NightPrefs.Layout.SIDE_RAIL -> Row(Modifier.fillMaxSize()) {
                SideRail(
                    onLive = { openPlayer("live") },
                    onMovies = { openPlayer("movies") },
                    onSeries = { openPlayer("series") },
                    onApps = { showAppLibrary = true },
                    onPersonalize = { showPersonalize = true },
                    onDns = { openPlayer("dns") },
                    onSettings = { openPlayer("settings") },
                )
                Column(
                    Modifier.weight(1f).fillMaxHeight().padding(horizontal = 36.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Header(now, state.showMetrics, memory, cpu, temperature)
                    FavoritesRow(favorites, openPlayer, { showAppLibrary = true }, { showFavoritePicker = true })
                    AppsRow(apps)
                }
            }
            NightPrefs.Layout.MINIMAL -> Column(
                Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                Spacer(Modifier.height(36.dp))
                Image(
                    painterResource(R.drawable.night_logo), contentDescription = null,
                    modifier = Modifier.size(120.dp).clip(RoundedCornerShape(24.dp)),
                )
                Text(
                    DateFormat.getTimeFormat(context).format(now),
                    color = Color.White, fontSize = 64.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    DateFormat.getMediumDateFormat(context).format(now),
                    color = NightMuted, fontSize = 18.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    FavoriteTile(stringResource(R.string.night_live_tv), stringResource(R.string.night_last_channel), onClick = { openPlayer("live") }, accent = NightCyan)
                    FavoriteTile(stringResource(R.string.night_movies), stringResource(R.string.night_continue), onClick = { openPlayer("movies") }, accent = Color(0xFF38BDF8))
                    FavoriteTile(stringResource(R.string.night_series), stringResource(R.string.night_continue), onClick = { openPlayer("series") }, accent = Color(0xFF818CF8))
                    FavoriteTile(stringResource(R.string.night_all_apps), stringResource(R.string.night_app_library), onClick = { showAppLibrary = true }, accent = Color(0xFFFBBF24))
                    FavoriteTile(stringResource(R.string.night_personalize), stringResource(R.string.night_background), onClick = { showPersonalize = true }, accent = Color(0xFF34D399))
                }
            }
            else -> Column(
                Modifier.fillMaxSize().padding(horizontal = 42.dp, vertical = 24.dp),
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
                if (state.layout == NightPrefs.Layout.FOCUS_IPTV) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        HeroTile(
                            stringResource(R.string.night_live_tv), stringResource(R.string.night_last_channel),
                            onClick = { openPlayer("live") }, accent = NightCyan, modifier = Modifier.weight(1.4f),
                        )
                        HeroTile(
                            stringResource(R.string.night_movies), stringResource(R.string.night_continue),
                            onClick = { openPlayer("movies") }, accent = Color(0xFF38BDF8), modifier = Modifier.weight(1f),
                        )
                        HeroTile(
                            stringResource(R.string.night_series), stringResource(R.string.night_continue),
                            onClick = { openPlayer("series") }, accent = Color(0xFF818CF8), modifier = Modifier.weight(1f),
                        )
                        HeroTile(
                            stringResource(R.string.night_add_playlist), stringResource(R.string.night_m3u_xtream),
                            onClick = { openPlayer("sources") }, accent = Color(0xFF34D399), modifier = Modifier.weight(1f),
                        )
                    }
                    FavoritesRow(favorites, openPlayer, { showAppLibrary = true }, { showFavoritePicker = true })
                    AppsRow(apps)
                } else {
                    // APP_GRID: favorites first, then the library in rows of six.
                    FavoritesRow(favorites, openPlayer, { showAppLibrary = true }, { showFavoritePicker = true })
                    SectionTitle(stringResource(R.string.night_apps), Color(0xFFFBBF24))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(apps.chunked(6), key = { it.first().packageName }) { rowApps ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                rowApps.forEach { app ->
                                    FavoriteTile(
                                        app.label, app.packageName,
                                        onClick = { launchPackage(context, app.packageName) },
                                        accent = Color(0xFFFBBF24), compact = true,
                                    )
                                }
                            }
                        }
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
                    Modifier.fillMaxWidth(0.86f).fillMaxHeight(0.92f)
                        .background(Color(0xF20A1424), RoundedCornerShape(24.dp))
                        .border(BorderStroke(1.dp, Color(0x5538BDF8)), RoundedCornerShape(24.dp)),
                ) {
                    NightPersonalizationPanel(
                        modifier = Modifier.weight(1f),
                        onStateChanged = { state = it },
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(20.dp),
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
    // The Light RAM profile skips the blur pass entirely.
    val blurModifier = if (state.blurDp > 0 && state.ramProfile != NightPrefs.RamProfile.LIGHT) {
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
private fun Header(now: Date, showMetrics: Boolean, memory: String, cpu: String, temperature: String) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Image(
            painterResource(R.drawable.night_logo), contentDescription = null,
            modifier = Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)),
        )
        Spacer(Modifier.width(16.dp))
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
                    color = NightMuted, fontSize = 15.sp, modifier = Modifier.padding(bottom = 6.dp),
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
                    onClick = { openPlayer(null) }, accent = NightCyan,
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
                FavoriteTile(
                    app.label, app.packageName,
                    onClick = { launchPackage(context, app.packageName) }, accent = NightCyan,
                )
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
                FavoriteTile(
                    app.label, app.packageName,
                    onClick = { launchPackage(context, app.packageName) },
                    accent = Color(0xFFFBBF24), compact = true,
                )
            }
        }
    }
}

@Composable
private fun SideRail(
    onLive: () -> Unit,
    onMovies: () -> Unit,
    onSeries: () -> Unit,
    onApps: () -> Unit,
    onPersonalize: () -> Unit,
    onDns: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(
        Modifier.width(120.dp).fillMaxHeight()
            .background(Color(0xB30A1424))
            .padding(vertical = 24.dp, horizontal = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Image(
            painterResource(R.drawable.night_logo), contentDescription = null,
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)),
        )
        RailButton(stringResource(R.string.night_live_tv), onLive)
        RailButton(stringResource(R.string.night_movies), onMovies)
        RailButton(stringResource(R.string.night_series), onSeries)
        RailButton(stringResource(R.string.night_all_apps), onApps)
        RailButton(stringResource(R.string.night_personalize), onPersonalize)
        RailButton(stringResource(R.string.night_dns), onDns)
        RailButton(stringResource(R.string.night_settings), onSettings)
    }
}

@Composable
private fun RailButton(label: String, onClick: () -> Unit) {
    FocusTile(onClick = onClick, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun AppLibraryDialog(apps: List<InstalledApp>, title: String, onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().background(Color(0xFF101B2D), RoundedCornerShape(20.dp)).padding(24.dp),
        ) {
            Text(title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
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
        .map { InstalledApp(context.packageManager.getApplicationLabel(it).toString(), it.packageName) }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
}.getOrDefault(emptyList())

private fun readMemory(context: Context): String = runCatching {
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
    val usedMb = (info.totalMem - info.availMem) / (1024 * 1024)
    val totalMb = info.totalMem / (1024 * 1024)
    context.getString(R.string.night_memory_format, usedMb / 1024, totalMb / 1024)
}.getOrDefault(context.getString(R.string.night_unavailable))

private var previousCpuSample: Pair<Long, Long>? = null

private fun readCpuUsage(context: Context): String = runCatching {
    val values = File("/proc/stat").useLines { it.first().trim().split(Regex("\\s+")).drop(1).map(String::toLong) }
    val idle = values[3] + values.getOrElse(4) { 0L }
    val total = values.take(8).sum()
    val previous = previousCpuSample
    previousCpuSample = total to idle
    if (previous == null) {
        context.getString(R.string.night_percent_unavailable)
    } else {
        val deltaTotal = total - previous.first
        val deltaIdle = idle - previous.second
        if (deltaTotal <= 0) {
            context.getString(R.string.night_percent_unavailable)
        } else {
            context.getString(
                R.string.night_percent_format,
                (((deltaTotal - deltaIdle) * 100) / deltaTotal).coerceIn(0, 100),
            )
        }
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
