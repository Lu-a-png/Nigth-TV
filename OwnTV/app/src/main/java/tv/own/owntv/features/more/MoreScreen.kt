package tv.own.owntv.features.more

import androidx.compose.foundation.layout.size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import tv.own.owntv.BuildConfig
import tv.own.owntv.R
import tv.own.owntv.features.profiles.PinPrompt
import tv.own.owntv.features.settings.BackupScreen
import tv.own.owntv.features.settings.DeveloperScreen
import tv.own.owntv.features.settings.LocalSyncScreen
import tv.own.owntv.features.settings.SettingsViewModel
import tv.own.owntv.features.settings.lock.SettingsPinViewModel
import tv.own.owntv.core.settings.guardsPage
import tv.own.owntv.features.shell.components.RailAvatar
import tv.own.owntv.player.PlaybackErrorLog
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.stage.StageGroupItem
import tv.own.owntv.ui.stage.StageKeyHints
import tv.own.owntv.ui.stage.StageSurface
import tv.own.owntv.ui.stage.stageGlass
import tv.own.owntv.ui.theme.StageColors
import tv.own.owntv.ui.theme.mpx
import tv.own.owntv.ui.theme.stageAccent
import tv.own.owntv.ui.theme.stageText

/** The sheet's items, top to bottom. [DEVELOPER] exists only in local builds (BuildConfig.DEV_TOOLS). */
internal enum class MoreItem { SETTINGS, FAVORITES, HISTORY, BACKUP, LOCAL_SYNC, ERROR_LOG, ABOUT, DEVELOPER }

/** The pages that ask for the Settings PIN when it is on. */
private val PIN_PAGES = setOf(MoreItem.BACKUP, MoreItem.LOCAL_SYNC, MoreItem.DEVELOPER)

/**
 * More: the glass section sheet, topped by the profile, and one page on the right
 * for the item chosen with OK. Two layers, never three: ▲ ▼ move focus, OK selects the item (focus stays), ▶ enters the page, Back returns to
 * the sheet, Back again leaves More. Nothing opens full screen any more — Settings is the one door out,
 * through its group cards.
 */
@Composable
fun MoreScreen(
    profileName: String,
    playlistLabel: String,
    avatarId: Int,
    avatarPath: String,
    onSwitchProfile: () -> Unit,
    /** OK on the avatar: the avatar picker, with "Your own picture". */
    onPickAvatar: () -> Unit,
    onOpenSettings: (group: Int?, search: Boolean) -> Unit,
    onPlayChannel: (Long) -> Unit,
    onPlayMovie: (Long, Long) -> Unit,
    onPlayEpisode: (seriesId: Long, episodeId: Long, positionMs: Long) -> Unit,
    onOpenSeries: (Long) -> Unit,
    onChildFocused: () -> Unit,
    modifier: Modifier = Modifier,
    onEntryHook: (((() -> Boolean)?) -> Unit)? = null,
    /** Back from Settings: land on the Settings page's first card instead of the rail. */
    restoreFocus: Boolean = false,
    onRestored: () -> Unit = {},
    vm: MoreCountsViewModel = koinViewModel(),
    settingsVm: SettingsViewModel = koinViewModel(),
    pinVm: SettingsPinViewModel = koinViewModel(),
) {
    // Backup & Restore, Local sync and Developer can restore or copy settings, so the Settings PIN
    // guards them too; one unlock holds until More is left.
    val pinLock by pinVm.lock.collectAsStateWithLifecycle()
    var pinPagesUnlocked by remember(pinLock.profileId) { mutableStateOf(false) }
    var askPinFor by remember { mutableStateOf<MoreItem?>(null) }
    val pinShut: (MoreItem) -> Boolean = { it in PIN_PAGES && pinLock.guardsPage(pinPagesUnlocked) }
    var chosen by rememberSaveable { mutableStateOf(MoreItem.SETTINGS) }
    // Phone hub: list first, then the chosen page full-width; Back returns to the list.
    var phoneInPage by rememberSaveable { mutableStateOf(false) }
    // A guarded page left chosen on an earlier visit stays shut until the PIN is entered again.
    val selected by rememberUpdatedState(if (pinShut(chosen)) MoreItem.SETTINGS else chosen)
    val itemFocus = remember { MoreItem.entries.associateWith { FocusRequester() } }
    // What OK / ▶ focuses on the page: a fixed target, or the page's own choice (its first row).
    val pageTarget = remember { FocusRequester() }
    var pageEntry by remember { mutableStateOf<(() -> Boolean)?>(null) }
    var pageFocused by remember { mutableStateOf(false) }
    val enterPage: () -> Boolean = { pageEntry?.invoke() ?: runCatching { pageTarget.requestFocus() }.getOrDefault(false) }
    val backToSheet: () -> Unit = { runCatching { itemFocus.getValue(selected).requestFocus() } }
    // Like the rail: ▲ ▼ move focus, OK selects the item (its page shows, focus stays on the item),
    // ▶ goes into the page that is shown.
    val choose: (MoreItem) -> Unit = { item ->
        when {
            !pinShut(item) -> if (item != selected) { chosen = item; pageEntry = null }
            pinLock.loaded -> askPinFor = item
        }
    }

    // The rail's ▶ lands on the item the sheet was last on.
    DisposableEffect(onEntryHook) {
        onEntryHook?.invoke { runCatching { itemFocus.getValue(selected).requestFocus() }.getOrDefault(false) }
        onDispose { onEntryHook?.invoke(null) }
    }
    LaunchedEffect(restoreFocus) {
        if (!restoreFocus) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        if (!enterPage()) runCatching { itemFocus.getValue(selected).requestFocus() }
        onRestored()
    }
    // Composed before the page, so a page's own Back (a step popup, a dialog) still wins over it.
    BackHandler(enabled = pageFocused) { backToSheet() }

    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
    val lastBackup by vm.lastBackup.collectAsStateWithLifecycle()
    val playlists by vm.playlistCount.collectAsStateWithLifecycle()
    val pinned by settingsVm.quickPinnedKeys.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var logVersion by remember { mutableIntStateOf(0) }
    val logCount by produceState(0, logVersion) { value = withContext(Dispatchers.IO) { PlaybackErrorLog.read(context).size } }


    // Estilo celular portrait: the hub is a full-width touch menu (profile on top, tappable
    // rows with counts/state), each item opening its page full-width. No TV sheet, no page
    // squeezed behind it, no remote key hints. TV/landscape/other layouts keep the sheet below.
    if (tv.own.owntv.isNightPhonePortrait()) {
        val openPhoneItem: (MoreItem) -> Unit = { item ->
            when (phoneMoreAction(item, pinShut(item))) {
                PhoneMoreAction.OPEN_SETTINGS -> onOpenSettings(null, false)
                PhoneMoreAction.ASK_PIN -> if (pinLock.loaded) askPinFor = item
                PhoneMoreAction.OPEN_PAGE -> { chosen = item; pageEntry = null; phoneInPage = true }
            }
        }
        BackHandler(enabled = phoneInPage) { phoneInPage = false }
        if (!phoneInPage) {
            PhoneMoreHub(
                profileName = profileName, playlistLabel = playlistLabel, playlists = playlists,
                avatarId = avatarId, avatarPath = avatarPath,
                onSwitchProfile = onSwitchProfile, onPickAvatar = onPickAvatar,
                favorites = favorites.total, history = history.total,
                backupValue = lastBackup?.let { relativeShort(it.at) } ?: stringResource(R.string.common_never),
                backupWarn = lastBackup == null,
                syncValue = stringResource(if (sync.listening) R.string.common_on else R.string.common_off),
                logCount = logCount,
                onOpen = openPhoneItem,
                modifier = modifier,
            )
        } else {
            Column(modifier.fillMaxSize().background(PhoneHubBg)) {
                when (selected) {
                    MoreItem.FAVORITES -> tv.own.owntv.NightPhoneFavorites(
                        onPlayChannel = onPlayChannel,
                        onPlayMovie = { onPlayMovie(it, 0L) },
                        onOpenSeries = onOpenSeries,
                        onBack = { phoneInPage = false },
                        modifier = Modifier.weight(1f),
                    )
                    MoreItem.HISTORY -> tv.own.owntv.NightPhoneHistory(
                        vm = vm,
                        onClearHistory = { settingsVm.clearWatchHistory(it) },
                        onPlayChannel = onPlayChannel,
                        onPlayMovie = onPlayMovie,
                        onPlayEpisode = onPlayEpisode,
                        onOpenSeries = onOpenSeries,
                        modifier = Modifier.weight(1f),
                    )
                    else -> {
                        PhoneMorePageHead(
                            title = stringResource(
                                when (selected) {
                                    MoreItem.BACKUP -> R.string.settings_backup_restore
                                    MoreItem.LOCAL_SYNC -> R.string.local_sync_title
                                    MoreItem.ERROR_LOG -> R.string.settings_playback_error_log
                                    MoreItem.ABOUT -> R.string.settings_about
                                    else -> R.string.common_nav_settings
                                },
                            ),
                            onBack = { phoneInPage = false },
                        )
                        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                            when (selected) {
                                MoreItem.BACKUP -> BackupScreen(
                                    entry = pageTarget, onBack = { phoneInPage = false },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                MoreItem.LOCAL_SYNC -> LocalSyncScreen(
                                    entry = pageTarget, onBack = { phoneInPage = false },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                MoreItem.ERROR_LOG -> ErrorLogPage(
                                    setEntry = { pageEntry = it },
                                    onCountChanged = { logVersion++ },
                                )
                                MoreItem.ABOUT -> AboutPage(
                                    vm = vm, entry = pageTarget,
                                    onOpenLanguage = { onOpenSettings(8, false) },
                                )
                                MoreItem.DEVELOPER -> DeveloperScreen(onBack = { phoneInPage = false })
                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
        MorePinDialog(askPinFor, pinLock.pin, onDismiss = { askPinFor = null }) { pinItem ->
            pinPagesUnlocked = true; askPinFor = null; chosen = pinItem; pageEntry = null; phoneInPage = true
        }
        return
    }

    Box(modifier.fillMaxSize().onFocusChanged { if (it.hasFocus) onChildFocused() }) {
        // --- The sheet (`.gsheet`, 440 wide at 24 / 24 / 24): the full height.
        Column(
            Modifier
                .padding(start = 24.mpx, top = 24.mpx, bottom = 24.mpx)
                .width(440.mpx)
                .fillMaxHeight()
                .stageGlass(32.mpx, overContent = true)
                .padding(horizontal = 16.mpx, vertical = 26.mpx)
                // ◀ back from the page lands on the item that page belongs to.
                .focusProperties { onEnter = { runCatching { itemFocus.getValue(selected).requestFocus() } } }
                .onPreviewKeyEvent { e ->
                    e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight && enterPage()
                }
                .focusGroup(),
        ) {
            ProfileRow(profileName, playlistLabel, playlists, avatarId, avatarPath, onSwitchProfile, onPickAvatar)
            val item = @Composable { it: MoreItem, icon: OwnTVIcon, label: String, value: String?, warn: Boolean ->
                StageGroupItem(
                    text = label, icon = icon, value = value, warn = warn,
                    selected = selected == it,
                    onClick = { choose(it) },
                    modifier = Modifier.focusRequester(itemFocus.getValue(it)),
                )
            }
            item(MoreItem.SETTINGS, OwnTVIcon.SETTINGS, stringResource(R.string.common_nav_settings), null, false)
            GroupLabel(stringResource(R.string.more_group_your_things))
            item(MoreItem.FAVORITES, OwnTVIcon.FAVORITE, stringResource(R.string.content_category_favorites), favorites.total.toString(), false)
            item(MoreItem.HISTORY, OwnTVIcon.HISTORY, stringResource(R.string.content_category_history), history.total.toString(), false)
            GroupLabel(stringResource(R.string.more_group_keep_safe))
            item(
                MoreItem.BACKUP, OwnTVIcon.DOWNLOADS, stringResource(R.string.settings_backup_restore),
                lastBackup?.let { relativeShort(it.at) } ?: stringResource(R.string.common_never), lastBackup == null,
            )
            item(MoreItem.LOCAL_SYNC, OwnTVIcon.PHONE, stringResource(R.string.local_sync_title), stringResource(if (sync.listening) R.string.common_on else R.string.common_off), false)
            GroupLabel(stringResource(R.string.settings_app_group))
            item(MoreItem.ERROR_LOG, OwnTVIcon.WARNING, stringResource(R.string.settings_playback_error_log), logCount.toString(), false)
            item(MoreItem.ABOUT, OwnTVIcon.INFO, stringResource(R.string.settings_about), BuildConfig.VERSION_NAME, false)
            // Maintainer-only; DEV_TOOLS is a compile-time constant, so R8 removes it from published APKs.
            if (BuildConfig.DEV_TOOLS) item(MoreItem.DEVELOPER, OwnTVIcon.GEAR, "Developer", "DEV", false)
            Spacer(Modifier.weight(1f))
            StageKeyHints(
                listOf(
                    stringResource(R.string.common_ok) to stringResource(R.string.content_key_select),
                    "▶" to stringResource(R.string.content_key_enter),
                    stringResource(R.string.common_back) to stringResource(R.string.content_key_menu),
                ),
                Modifier.padding(start = 14.mpx),
                textSize = 15,
            )
        }

        // --- The page: everything right of the sheet, below the top-right cluster.
        Box(
            Modifier
                .padding(start = 520.mpx, top = 128.mpx, end = 64.mpx)
                .fillMaxSize()
                .onFocusChanged { pageFocused = it.hasFocus },
        ) {
            val setEntry: (() -> Boolean) -> Unit = { pageEntry = it }
            when (selected) {
                MoreItem.SETTINGS -> SettingsPage(
                    entry = pageTarget, pinned = pinned.size,
                    onOpenGroup = { onOpenSettings(it, false) },
                    onSearch = { onOpenSettings(null, true) },
                )
                MoreItem.FAVORITES -> FavouritesPage(
                    vm = vm, setEntry = setEntry,
                    onPlayChannel = onPlayChannel, onPlayMovie = { onPlayMovie(it, 0L) }, onOpenSeries = onOpenSeries,
                )
                MoreItem.HISTORY -> HistoryPage(
                    vm = vm, setEntry = setEntry,
                    onClearHistory = { settingsVm.clearWatchHistory(it) },
                    onPlayChannel = onPlayChannel, onPlayMovie = onPlayMovie, onPlayEpisode = onPlayEpisode, onOpenSeries = onOpenSeries,
                )
                MoreItem.BACKUP -> BackupScreen(entry = pageTarget, modifier = Modifier.fillMaxSize())
                MoreItem.LOCAL_SYNC -> LocalSyncScreen(entry = pageTarget, modifier = Modifier.fillMaxSize())
                MoreItem.ERROR_LOG -> ErrorLogPage(setEntry = setEntry, onCountChanged = { logVersion++ })
                MoreItem.ABOUT -> AboutPage(vm = vm, entry = pageTarget, onOpenLanguage = { onOpenSettings(8, false) })
                MoreItem.DEVELOPER -> Box(Modifier.focusRequester(pageTarget).focusGroup()) { DeveloperScreen(onBack = backToSheet) }
            }
        }
    }
    MorePinDialog(askPinFor, pinLock.pin, onDismiss = { askPinFor = null }) { pinItem ->
        pinPagesUnlocked = true; askPinFor = null; chosen = pinItem; pageEntry = null; phoneInPage = true
    }
}

@Composable
private fun MorePinDialog(askPinFor: MoreItem?, pin: String?, onDismiss: () -> Unit = {}, onUnlock: (MoreItem) -> Unit) {
    if (askPinFor != null && pin != null) {
        PinPrompt(
            pin = pin,
            door = tv.own.owntv.core.categorylock.PinDoor.SETTINGS,
            onUnlock = { onUnlock(askPinFor) },
            onDismiss = onDismiss,
        )
    }
}

/** The sheet's head: avatar 58 (OK changes it), name 24/800, "All playlists · 3 playlists", and **Switch**. */
@Composable
private fun ProfileRow(name: String, playlistLabel: String, playlists: Int, avatarId: Int, avatarPath: String, onSwitch: () -> Unit, onPickAvatar: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 14.mpx, end = 14.mpx, top = 4.mpx, bottom = 18.mpx),
        horizontalArrangement = Arrangement.spacedBy(16.mpx),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StageSurface(onClick = onPickAvatar, radius = 29.mpx, modifier = Modifier.size(58.mpx), focusStyle = tv.own.owntv.ui.stage.StageFocus.POSTER, contentAlignment = Alignment.Center) {
            RailAvatar(name.take(1).uppercase(), size = 58, textSize = 24, avatarId = avatarId, imagePath = avatarPath)
        }
        Column(Modifier.weight(1f)) {
            Text(name, style = stageText(24, 800), color = StageColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                playlistLabel + stringResource(R.string.content_epg_bits_separator) + pluralStringResource(R.plurals.more_playlist_count, playlists, playlists),
                style = stageText(15.5f, 500), color = StageColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        StageSurface(
            onClick = onSwitch, radius = 15.mpx, modifier = Modifier.height(40.mpx),
            idle = Modifier.background(StageColors.ControlFill, RoundedCornerShape(15.mpx)),
            contentAlignment = Alignment.Center,
        ) { focused ->
            Text(
                stringResource(R.string.more_profile_switch), style = stageText(15, 700),
                color = if (focused) stageAccent.onAccent else StageColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.mpx),
            )
        }
    }
}

/** `.gsheet .gl`: 12.5/800 +0.13em in dim, upper-cased in the user's own locale. */
@Composable
private fun GroupLabel(text: String) {
    Text(
        text.uppercase(androidx.compose.ui.platform.LocalConfiguration.current.locales[0]),
        style = stageText(12.5f, 800, 0.13.em), color = StageColors.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 16.mpx, end = 16.mpx, top = 16.mpx, bottom = 6.mpx),
    )
}

/** "2 days ago" — Android's own relative time, so it is localised without a string of ours. */
private fun relativeShort(at: Long): String =
    android.text.format.DateUtils.getRelativeTimeSpanString(
        at, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS,
    ).toString()

// ---------------------------------------------------------------------------------------------
// Estilo celular hub: full-width touch menu replacing the TV sheet in portrait.
// ---------------------------------------------------------------------------------------------

private val PhoneHubBg = Color(0xFF0A1424)
private val PhoneHubCard = Color(0xFF14263F)
private val PhoneHubAccent = Color(0xFF38BDF8)
private val PhoneHubMuted = Color(0xFF9FB3C8)
private val PhoneHubWarn = Color(0xFFF59E0B)

@Composable
private fun PhoneHubIcon(iconRes: Int, tint: Color = PhoneHubAccent, size: Int = 24) {
    Image(
        painterResource(iconRes), null, Modifier.size(size.dp),
        colorFilter = ColorFilter.tint(tint),
    )
}

@Composable
private fun PhoneMorePageHead(title: String, onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f)).clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) { PhoneHubIcon(R.drawable.ic_night_back, Color.White, 22) }
        Spacer(Modifier.width(6.dp))
        Text(
            title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PhoneMoreRow(
    iconRes: Int,
    label: String,
    value: String? = null,
    warn: Boolean = false,
    tint: Color = PhoneHubAccent,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PhoneHubCard)
            .clickable { onClick() }.padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Box(
            Modifier.size(42.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) { PhoneHubIcon(iconRes, tint, 23) }
        Spacer(Modifier.width(14.dp))
        Text(
            label, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (!value.isNullOrBlank()) {
            Text(
                value, color = if (warn) PhoneHubWarn else PhoneHubMuted,
                fontSize = 14.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
        }
        PhoneHubIcon(R.drawable.ic_night_chevron, PhoneHubMuted, 18)
    }
}

@Composable
private fun PhoneMoreGroupLabel(text: String) {
    Text(
        text.uppercase(androidx.compose.ui.platform.LocalConfiguration.current.locales[0]),
        color = PhoneHubMuted, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
    )
}

@Composable
private fun PhoneMoreHub(
    profileName: String,
    playlistLabel: String,
    playlists: Int,
    avatarId: Int,
    avatarPath: String,
    onSwitchProfile: () -> Unit,
    onPickAvatar: () -> Unit,
    favorites: Int,
    history: Int,
    backupValue: String,
    backupWarn: Boolean,
    syncValue: String,
    logCount: Int,
    onOpen: (MoreItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().background(PhoneHubBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        // Profile / playlist on top, Switch beside it — same data as the TV sheet's head.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(PhoneHubCard).padding(16.dp),
        ) {
            Box(
                Modifier.size(56.dp).clip(CircleShape).clickable { onPickAvatar() },
                contentAlignment = Alignment.Center,
            ) {
                RailAvatar(
                    profileName.take(1).uppercase(), size = 56, textSize = 22,
                    avatarId = avatarId, imagePath = avatarPath,
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    profileName, color = Color.White, fontSize = 19.sp,
                    fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    playlistLabel + stringResource(R.string.content_epg_bits_separator) +
                        pluralStringResource(R.plurals.more_playlist_count, playlists, playlists),
                    color = PhoneHubMuted, fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier.clip(RoundedCornerShape(999.dp))
                    .background(PhoneHubAccent.copy(alpha = 0.18f))
                    .clickable { onSwitchProfile() }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(
                    stringResource(R.string.more_profile_switch), color = PhoneHubAccent,
                    fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        PhoneMoreRow(
            R.drawable.ic_night_gear, stringResource(R.string.common_nav_settings),
            tint = Color(0xFF9CA3AF),
        ) { onOpen(MoreItem.SETTINGS) }

        PhoneMoreGroupLabel(stringResource(R.string.more_group_your_things))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PhoneMoreRow(
                R.drawable.ic_night_heart, stringResource(R.string.content_category_favorites),
                favorites.toString(), tint = Color(0xFFF472B6),
            ) { onOpen(MoreItem.FAVORITES) }
            PhoneMoreRow(
                R.drawable.ic_night_history, stringResource(R.string.content_category_history),
                history.toString(), tint = Color(0xFFA78BFA),
            ) { onOpen(MoreItem.HISTORY) }
        }

        PhoneMoreGroupLabel(stringResource(R.string.more_group_keep_safe))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PhoneMoreRow(
                R.drawable.ic_night_download, stringResource(R.string.settings_backup_restore),
                backupValue, warn = backupWarn, tint = Color(0xFF34D399),
            ) { onOpen(MoreItem.BACKUP) }
            PhoneMoreRow(
                R.drawable.ic_night_refresh, stringResource(R.string.local_sync_title), syncValue,
                tint = Color(0xFF22D3EE),
            ) { onOpen(MoreItem.LOCAL_SYNC) }
        }

        PhoneMoreGroupLabel(stringResource(R.string.settings_app_group))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PhoneMoreRow(
                R.drawable.ic_night_report, stringResource(R.string.settings_playback_error_log),
                logCount.toString(), tint = Color(0xFFF59E0B),
            ) { onOpen(MoreItem.ERROR_LOG) }
            PhoneMoreRow(
                R.drawable.ic_night_info, stringResource(R.string.settings_about),
                BuildConfig.VERSION_NAME, tint = Color(0xFF38BDF8),
            ) { onOpen(MoreItem.ABOUT) }
            if (BuildConfig.DEV_TOOLS) {
                PhoneMoreRow(R.drawable.ic_night_gear, "Developer", "DEV") {
                    onOpen(MoreItem.DEVELOPER)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}


/** What tapping a phone-hub row does: Settings leaves to its categories, guarded pages ask
 *  the PIN first, everything else opens its page full-width inside the hub. */
internal enum class PhoneMoreAction { OPEN_SETTINGS, ASK_PIN, OPEN_PAGE }

internal fun phoneMoreAction(item: MoreItem, pinShut: Boolean): PhoneMoreAction = when {
    item == MoreItem.SETTINGS -> PhoneMoreAction.OPEN_SETTINGS
    pinShut -> PhoneMoreAction.ASK_PIN
    else -> PhoneMoreAction.OPEN_PAGE
}
