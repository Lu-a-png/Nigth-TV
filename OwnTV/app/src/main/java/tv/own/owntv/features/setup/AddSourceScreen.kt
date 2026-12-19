package tv.own.owntv.features.setup

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import tv.own.owntv.R
import tv.own.owntv.core.companion.CompanionPayload
import tv.own.owntv.core.database.dao.ChannelDao
import tv.own.owntv.core.database.dao.ProfileDao
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.database.dao.resolveExistingProfileId
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.model.HlsSupport
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.parser.HlsProbe
import tv.own.owntv.core.parser.HlsTest
import tv.own.owntv.core.parser.XtreamClient
import tv.own.owntv.core.sync.SyncScopeChoice
import tv.own.owntv.features.settings.PickerDialog
import tv.own.owntv.features.settings.SettingHelp
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.features.settings.SettingValue
import tv.own.owntv.features.settings.StageAction
import tv.own.owntv.features.settings.StageActionColumn
import tv.own.owntv.features.settings.StageFieldRow
import tv.own.owntv.features.settings.StageFullPage
import tv.own.owntv.features.settings.StageSettingRow
import tv.own.owntv.features.settings.StageSettingsHeading
import androidx.compose.ui.focus.focusProperties
import tv.own.owntv.features.settings.SourceTestDialog
import tv.own.owntv.features.settings.SourceTestUi
import tv.own.owntv.core.repository.SourceTester
import tv.own.owntv.core.setup.MAG_USER_AGENTS
import tv.own.owntv.core.setup.displayText
import tv.own.owntv.core.settings.PlaylistAutoRefresh
import tv.own.owntv.core.settings.PlaylistRefresh
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.ui.components.BrowseMode
import tv.own.owntv.ui.components.DayStepperDialog
import tv.own.owntv.ui.components.StorageBrowser
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class SourceKind { XTREAM, M3U, STALKER, JELLYFIN, NIGHT1 }

/** UI state of the Xtream "Test HLS support" probe. Local to this screen — the probe is one short
 *  request and saves nothing unless the source already exists. */
private sealed interface HlsTestUi {
    data object Idle : HlsTestUi
    data object Testing : HlsTestUi
    data class Complete(val test: HlsTest) : HlsTestUi
    data class Failed(val rawMessage: String) : HlsTestUi
}


@Composable
fun AddSourceScreen(
    onStartXtream: (
        name: String,
        server: String,
        user: String,
        pass: String,
        userAgent: String,
        referer: String,
        epgUrl: String,
        autoRefresh: PlaylistRefresh,
        live: SyncScopeChoice,
        movies: SyncScopeChoice,
        series: SyncScopeChoice,
        isDefault: Boolean,
        preferHls: Boolean,
        catchupPreferHls: Boolean,
    ) -> Unit,
    onStartM3u: (name: String, url: String, userAgent: String, referer: String, epgUrl: String, autoRefresh: PlaylistRefresh, isDefault: Boolean, catchupPreferHls: Boolean, live: SyncScopeChoice, movies: SyncScopeChoice, series: SyncScopeChoice) -> Unit,
    // Night1 (pasta de .txt do Night TV): mesmo formulário do M3U, endereço base da pasta.
    // Null = opção escondida.
    onStartNight1: ((name: String, url: String, userAgent: String, referer: String, epgUrl: String, autoRefresh: PlaylistRefresh, isDefault: Boolean, catchupPreferHls: Boolean, live: SyncScopeChoice, movies: SyncScopeChoice, series: SyncScopeChoice) -> Unit)? = null,
    modifier: Modifier = Modifier,
    // The last submission from the Remote companion screen, retained as a StateFlow so it survives the
    // Remote → Manual hand-off (this screen mounts after the remote browser posted). When present, the matching
    // type is selected and the fields pre-filled; the user then presses Start Import. Consumed once via
    // [onRemotePayloadConsumed] so it can't re-fill a later, unrelated Manual add.
    remotePayload: kotlinx.coroutines.flow.StateFlow<CompanionPayload?>? = null,
    onRemotePayloadConsumed: () -> Unit = {},
    onBack: () -> Unit,
    initial: SourceEntity? = null,
    initialAutoRefresh: PlaylistRefresh = PlaylistRefresh.OFF,
    initialIsDefault: Boolean = false,
    showDefaultToggle: Boolean = true,
    // Editing only: opens the same playlist's page in a browser on another device. Its submission comes
    // back on [remotePayload], already merged with what is stored, and fills this form.
    onEditFromPhone: (() -> Unit)? = null,
    // Stalker portal. Null = the Stalker option is hidden (e.g. the setup wizard).
    onStartStalker: ((
        name: String,
        portalUrl: String,
        mac: String,
        serialNumber: String,
        deviceId: String,
        deviceId2: String,
        signature: String,
        userAgent: String,
        referer: String,
        autoRefresh: PlaylistRefresh,
        isDefault: Boolean,
        live: SyncScopeChoice,
        movies: SyncScopeChoice,
        series: SyncScopeChoice,
        login: String,
        password: String,
    ) -> Unit)? = null,
    onStartJellyfin: ((String, tv.own.owntv.core.jellyfin.JellyfinClient.Connection) -> Unit)? = null,
    onRenameJellyfin: ((String) -> Unit)? = null,
    // Opened from the "Local file" card: start as M3U and open the file picker once.
    initialLocalFile: Boolean = false,
) {
    val editing = initial != null
    var kind by remember {
        mutableStateOf(
            when {
                initialLocalFile -> SourceKind.M3U
                initial?.type == SourceType.M3U -> SourceKind.M3U
                initial?.type == SourceType.NIGHT1 -> SourceKind.NIGHT1
                initial?.type == SourceType.STALKER -> SourceKind.STALKER
                initial?.type == SourceType.JELLYFIN -> SourceKind.JELLYFIN
                else -> SourceKind.XTREAM
            },
        )
    }
    var name by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var server by remember(initial) { mutableStateOf(if (initial?.type in setOf(SourceType.XTREAM, SourceType.JELLYFIN)) initial?.url.orEmpty() else "") }
    var username by remember(initial) { mutableStateOf(initial?.takeUnless { it.type == SourceType.JELLYFIN }?.username.orEmpty()) }
    var password by remember(initial) { mutableStateOf(initial?.takeUnless { it.type == SourceType.JELLYFIN }?.password.orEmpty()) }
    var m3uUrl by remember(initial) { mutableStateOf(if (initial != null && (initial.type == SourceType.M3U || initial.type == SourceType.NIGHT1)) initial.url else "") }
    var portalUrl by remember(initial) { mutableStateOf(if (initial != null && initial.type == SourceType.STALKER) initial.url else "") }
    var mac by remember(initial) { mutableStateOf(initial?.mac ?: "") }
    var stalkerSerialNumber by remember(initial) { mutableStateOf(initial?.stalkerSerialNumber ?: "") }
    var stalkerDeviceId by remember(initial) { mutableStateOf(initial?.stalkerDeviceId ?: "") }
    var stalkerDeviceId2 by remember(initial) { mutableStateOf(initial?.stalkerDeviceId2 ?: "") }
    var stalkerSignature by remember(initial) { mutableStateOf(initial?.stalkerSignature ?: "") }
    var showUaPresetPicker by remember { mutableStateOf(false) }
    var epgUrl by remember(initial) { mutableStateOf(initial?.epgUrl ?: "") }
    var userAgent by remember(initial) { mutableStateOf(initial?.userAgent ?: "") }
    var referer by remember(initial) { mutableStateOf(initial?.httpReferer ?: "") }
    var autoRefresh by remember(initialAutoRefresh) { mutableStateOf(initialAutoRefresh) }
    var isDefault by remember(initialIsDefault) { mutableStateOf(initialIsDefault) }
    var preferHls by remember(initial) { mutableStateOf(initial?.preferHls == true) }
    var catchupPreferHls by remember(initial) { mutableStateOf(initial?.catchupPreferHls == true) }
    // Edit: On(=Now)/Off from persisted flags. Add: default all Now for Xtream; Stalker defaults
    // Live Now + Movies/Series Later when the kind switches (see LaunchedEffect below).
    var syncLive by remember(initial) {
        mutableStateOf(if (initial?.syncLive == false) SyncScopeChoice.Off else SyncScopeChoice.Now)
    }
    var syncMovies by remember(initial) {
        mutableStateOf(if (initial?.syncMovies == false) SyncScopeChoice.Off else SyncScopeChoice.Now)
    }
    var syncSeries by remember(initial) {
        mutableStateOf(if (initial?.syncSeries == false) SyncScopeChoice.Off else SyncScopeChoice.Now)
    }
    var hasRemoteStalkerScopes by remember { mutableStateOf(false) }
    var showFileBrowser by remember { mutableStateOf(false) }
    // Display name of a picked local playlist; the stored value stays the path/content URI.
    var pickedFileName by remember { mutableStateOf<String?>(null) }
    var showAutoRefreshPicker by remember { mutableStateOf(false) }
    var showManualDaysPicker by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }
    val startImportFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }

    // Profile-wide "hide new categories on sync" default. Written straight to
    // DataStore — no callback signature change — so it lands on the ACTIVE profile at add time. The row
    // is only shown while ADDING (an edit re-syncs nothing new) and only when a profile exists (the
    // setup wizard may still be profile-less; the value defaults to off there).
    val settings: SettingsRepository = koinInject()
    val profileDao: ProfileDao = koinInject()
    val scope = rememberCoroutineScope()
    var hideNewCatsProfile by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(Unit) {
        val preferred = settings.activeProfileId.first()
        hideNewCatsProfile = profileDao.resolveExistingProfileId(preferred) ?: -1L
    }
    val hideNewCats by settings.hideNewCategoriesDefault(hideNewCatsProfile)
        .collectAsStateWithLifecycle(initialValue = false)


    // ---- Local M3U file ----
    // On a phone the system picker (SAF) is the only way in: scoped storage hides shared
    // folders from the in-app browser unless the user grants "all files" access. The picked
    // content:// URI feeds the same import pipeline as a path (LocalPlaylistFile reads it),
    // with a persistable read grant so re-syncs keep working after the app restarts.
    // TVs keep the in-app browser: many have no system picker at all.
    val context = LocalContext.current
    val localFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val picked = withContext(Dispatchers.IO) { readPickedPlaylist(context, uri) }
                if (picked == null) {
                    Toast.makeText(context, R.string.night_local_file_invalid, Toast.LENGTH_LONG).show()
                } else {
                    m3uUrl = picked.first
                    pickedFileName = picked.second
                    if (name.isBlank()) name = picked.second.substringBeforeLast('.')
                }
            }
        }
    }
    fun chooseLocalFile() {
        if (tv.own.owntv.isTelevision(context)) {
            showFileBrowser = true
        } else {
            runCatching {
                localFilePicker.launch(
                    arrayOf(
                        "audio/x-mpegurl", "application/x-mpegurl",
                        "application/vnd.apple.mpegurl", "text/plain",
                        "application/octet-stream",
                    ),
                )
            }.onFailure { showFileBrowser = true }
        }
    }
    LaunchedEffect(initialLocalFile) { if (initialLocalFile) chooseLocalFile() }
    // A picked file shows as "Local file: name.m3u", never the raw content:// URI.
    val pickedLabel = pickedFileName?.let { stringResource(R.string.setup_local_file_prefix, it) }
    val m3uDisplay = pickedLabel ?: m3uUrl
    val onM3uDisplay: (String) -> Unit = { value ->
        if (pickedLabel == null) m3uUrl = value
        else if (!value.startsWith(pickedLabel)) { pickedFileName = null; m3uUrl = value }
    }

    // ---- "Test HLS support" (Xtream) ----
    // A panel's `allowed_output_formats` is a claim, and a common one to get wrong in both directions,
    // so the button also *requests* an `.m3u8` channel and reads the answer. Driven from here rather
    // than a ViewModel so both hosts (the setup wizard and Settings › Sources & guide › Playlists) get it without
    // duplicating the plumbing — it's one short request that stores nothing unless the source exists.
    val xtreamClient: XtreamClient = koinInject()
    val channelDao: ChannelDao = koinInject()
    val sourceDao: SourceDao = koinInject()
    var hlsTest by remember { mutableStateOf<HlsTestUi>(HlsTestUi.Idle) }
    // A tested verdict outranks whatever the last sync recorded, so the note under the toggle updates
    // right away — including while ADDING, where there is no row to write to yet.
    var testedSupport by remember(initial) { mutableStateOf<HlsSupport?>(null) }
    // A verdict belongs to the credentials it was measured against. Editing any of them drops it —
    // a green "HLS works" sitting next to a server URL it never tested is worse than no answer.
    LaunchedEffect(server, username, password) {
        hlsTest = HlsTestUi.Idle
        testedSupport = null
    }

    // ---- "Test connection" (all three source types) ----
    // Runs against what is TYPED, not what is saved, so an account can be checked while adding it.
    // Read-only: it asks the provider for its account status and stores nothing.
    val sourceTester: SourceTester = koinInject()
    var sourceTest by remember { mutableStateOf<SourceTestUi?>(null) }
    // True while the "this stops playback and takes a while" confirmation is up.
    var confirmMeasure by remember { mutableStateOf(false) }
    // Cancelling this closes the probe's streams — it releases them in a `finally` — so Skip hands
    // the provider's connections straight back instead of leaving them held.
    var measureJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val connectionLimits: tv.own.owntv.core.live.ConnectionLimits = koinInject()
    val player: tv.own.owntv.player.OwnTVPlayer = koinInject()
    val livePreview: tv.own.owntv.player.LivePreviewEngine = koinInject()
    val enginePool: tv.own.owntv.player.LiveEnginePool = koinInject()

    fun formSource(): SourceEntity {
        fun opt(value: String) = value.trim().takeIf { it.isNotBlank() }
        val ua = opt(userAgent)
        val ref = opt(referer)
        return when (kind) {
            SourceKind.JELLYFIN -> SourceEntity(id = initial?.id ?: 0L, name = name, type = SourceType.JELLYFIN, url = server, syncLive = false)
            SourceKind.XTREAM -> SourceEntity(
                id = initial?.id ?: 0L, name = name, type = SourceType.XTREAM,
                url = server.trim(), username = username.trim(), password = password, userAgent = ua, httpReferer = ref,
            )
            SourceKind.M3U, SourceKind.NIGHT1 -> SourceEntity(
                id = initial?.id ?: 0L, name = name,
                type = if (kind == SourceKind.NIGHT1) SourceType.NIGHT1 else SourceType.M3U,
                url = m3uUrl.trim(), userAgent = ua, httpReferer = ref,
            )
            SourceKind.STALKER -> SourceEntity(
                id = initial?.id ?: 0L, name = name, type = SourceType.STALKER,
                url = portalUrl.trim(), mac = mac.trim(),
                stalkerSerialNumber = opt(stalkerSerialNumber),
                stalkerDeviceId = opt(stalkerDeviceId),
                stalkerDeviceId2 = opt(stalkerDeviceId2),
                stalkerSignature = opt(stalkerSignature),
                username = opt(username),
                password = password.takeIf { opt(username) != null && it.isNotEmpty() },
                userAgent = ua,
                httpReferer = ref,
            )
        }
    }

    /**
     * The credentials check: one short request, and the reason this button exists before saving.
     *
     * It does *not* measure the connection limit. There is no playlist row to store an answer
     * against yet, and the first sync measures it anyway — so doing it here would spend two minutes
     * and two connections producing a number that is thrown away.
     */
    fun runSourceTest() {
        val probe = formSource()
        val label = name.ifBlank { probe.url }
        sourceTest = SourceTestUi.Running(label)
        scope.launch {
            val result = sourceTester.test(probe)
            // Dismissed while the request was in flight — don't reopen the dialog behind the user.
            if (sourceTest != null) sourceTest = SourceTestUi.Done(label, result)
        }
    }

    /**
     * Measure the limit from the edit form, for a playlist that already exists.
     *
     * Offered only when editing, because the result is saved against the playlist's row. Playback is
     * stopped first and the user has already agreed to the warning that says so.
     */
    fun runConnectionMeasurement() {
        val source = initial ?: return
        val label = name.ifBlank { source.url }
        measureJob?.cancel()
        measureJob = scope.launch {
            runCatching { player.stop() }
            runCatching { livePreview.stop() }
            runCatching { enginePool.releaseAll() }
            sourceTest = SourceTestUi.Measuring(label, tv.own.owntv.core.live.ProbeProgress(1, 1, tv.own.owntv.core.live.MAX_PROBE_STREAMS))
            val limit = connectionLimits.measureAndStore(source, force = true) { progress ->
                if (sourceTest is SourceTestUi.Measuring) sourceTest = SourceTestUi.Measuring(label, progress)
            }
            val result = sourceTester.test(source)
            if (sourceTest != null) sourceTest = SourceTestUi.Done(label, result, limit)
        }
    }

    fun runHlsTest() {
        hlsTest = HlsTestUi.Testing
        scope.launch {
            val probeSource = SourceEntity(
                id = initial?.id ?: 0L,
                name = name,
                type = SourceType.XTREAM,
                url = server.trim(),
                username = username.trim(),
                password = password,
                userAgent = userAgent.trim().takeIf { it.isNotBlank() },
            )
            // Stream ids belong to the panel that issued them, so a saved channel is only a valid
            // shortcut while the form still points at the same account.
            val sameAccount = initial != null && initial.type == SourceType.XTREAM &&
                initial.url.trim() == probeSource.url &&
                initial.username?.trim() == probeSource.username &&
                initial.password == probeSource.password
            val result = try {
                val known = if (sameAccount && probeSource.id > 0) channelDao.anyRemoteId(probeSource.id) else null
                xtreamClient.testHlsSupport(probeSource, known)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Exception) {
                hlsTest = HlsTestUi.Failed(e.message ?: e.javaClass.simpleName)
                return@launch
            }
            hlsTest = HlsTestUi.Complete(result)
            // Only a decisive probe is worth storing. "Busy" and "couldn't verify" fall back to the
            // panel's claim for the wording, but must not overwrite an earlier proven answer.
            val proven = when (result.probe) {
                HlsProbe.Served -> HlsSupport.SUPPORTED
                is HlsProbe.NotServed -> HlsSupport.UNSUPPORTED
                else -> null
            }
            testedSupport = proven ?: result.declared?.let(HlsSupport::of) ?: HlsSupport.UNKNOWN
            if (proven != null && sameAccount && probeSource.id > 0) {
                sourceDao.updateHlsSupport(probeSource.id, proven)
            }
        }
    }

    // Pre-fill from a Remote (companion) submission handed off by the host. StateFlow replays its
    // current value to this new collector, so the payload posted before this screen mounted still lands.
    LaunchedEffect(remotePayload) {
        remotePayload?.collect { payload ->
            if (payload == null) return@collect
            if (editing) {
                // Only a browser edit of this playlist; a playlist cannot change its type.
                if (onEditFromPhone == null || payload.type != initial.type) return@collect
                name = payload.name
                userAgent = payload.userAgent
                when (payload.type) {
                    SourceType.M3U, SourceType.NIGHT1 -> {
                        m3uUrl = payload.server
                        epgUrl = payload.epgUrl
                    }
                    SourceType.STALKER -> {
                        portalUrl = payload.portalUrl
                        mac = payload.mac
                        stalkerSerialNumber = payload.serialNumber
                        stalkerDeviceId = payload.deviceId
                        stalkerDeviceId2 = payload.deviceId2
                        stalkerSignature = payload.signature
                        username = payload.user
                        password = payload.pass
                    }
                    else -> {
                        server = payload.server
                        username = payload.user
                        password = payload.pass
                        epgUrl = payload.epgUrl
                    }
                }
                onRemotePayloadConsumed()
                runCatching { kotlinx.coroutines.delay(150); startImportFocus.requestFocus() }
                return@collect
            }
            name = payload.name
            userAgent = payload.userAgent
            epgUrl = payload.epgUrl
            isDefault = payload.isDefault
            autoRefresh = PlaylistRefresh.parse(payload.autoRefresh)
            when (payload.type) {
                SourceType.JELLYFIN -> {
                    server = payload.server
                    username = payload.user
                    password = payload.pass
                    kind = SourceKind.JELLYFIN
                }
                SourceType.M3U, SourceType.NIGHT1 -> {
                    hasRemoteStalkerScopes = false
                    m3uUrl = payload.server
                    syncLive = payload.syncLive
                    syncMovies = payload.syncMovies
                    syncSeries = payload.syncSeries
                    kind = if (payload.type == SourceType.NIGHT1) SourceKind.NIGHT1 else SourceKind.M3U
                }
                SourceType.STALKER -> {
                    portalUrl = payload.portalUrl
                    mac = payload.mac
                    stalkerSerialNumber = payload.serialNumber
                    stalkerDeviceId = payload.deviceId
                    stalkerDeviceId2 = payload.deviceId2
                    stalkerSignature = payload.signature
                    username = payload.user
                    password = payload.pass
                    syncLive = payload.syncLive
                    syncMovies = payload.syncMovies
                    syncSeries = payload.syncSeries
                    hasRemoteStalkerScopes = true
                    kind = SourceKind.STALKER
                }
                else -> {
                    server = payload.server
                    username = payload.user
                    password = payload.pass
                    syncLive = payload.syncLive
                    syncMovies = payload.syncMovies
                    syncSeries = payload.syncSeries
                    hasRemoteStalkerScopes = false
                    kind = SourceKind.XTREAM
                }
            }
            onRemotePayloadConsumed() // one-shot: don't re-fill a later, unrelated Manual add
            runCatching { kotlinx.coroutines.delay(150); startImportFocus.requestFocus() }
        }
    }

    // Stalker add defaults: Live Now, Movies/Series Later (VOD has no bulk endpoint). Skip when
    // editing, retrying a failed add, or applying explicit choices from a remote Stalker payload.
    LaunchedEffect(kind, initial, hasRemoteStalkerScopes) {
        if (initial != null || kind != SourceKind.STALKER || hasRemoteStalkerScopes) return@LaunchedEffect
        if (syncLive == SyncScopeChoice.Now && syncMovies == SyncScopeChoice.Now && syncSeries == SyncScopeChoice.Now) {
            syncMovies = SyncScopeChoice.Later
            syncSeries = SyncScopeChoice.Later
        }
    }

    val showContentToggles = kind != SourceKind.JELLYFIN
    val hasAnySectionOn = syncLive != SyncScopeChoice.Off || syncMovies != SyncScopeChoice.Off || syncSeries != SyncScopeChoice.Off
    val macValid = tv.own.owntv.core.stalker.StalkerClient.canonicalizeMac(mac) != null
    val canStart = when (kind) {
        SourceKind.XTREAM -> server.isNotBlank() && username.isNotBlank() && password.isNotBlank() && hasAnySectionOn
        SourceKind.M3U, SourceKind.NIGHT1 -> m3uUrl.isNotBlank() && hasAnySectionOn
        SourceKind.STALKER -> tv.own.owntv.core.stalker.StalkerClient.isValidPortalUrl(portalUrl) && macValid && hasAnySectionOn
        SourceKind.JELLYFIN -> false
    }

    val canTest = when (kind) {
        SourceKind.XTREAM -> server.isNotBlank() && username.isNotBlank() && password.isNotBlank()
        SourceKind.M3U, SourceKind.NIGHT1 -> m3uUrl.isNotBlank() && !m3uUrl.startsWith("/") &&
            !m3uUrl.startsWith("file://") && !m3uUrl.startsWith("content://")
        SourceKind.STALKER -> tv.own.owntv.core.stalker.StalkerClient.isValidPortalUrl(portalUrl) && macValid
        SourceKind.JELLYFIN -> false
    }

    // Every field is a row (label + value or placeholder, OK = keyboard); Start import sits in the
    // panel, reached with ▶ from any row.
    val submit = {
        when (kind) {
            SourceKind.XTREAM -> onStartXtream(name, server, username, password, userAgent, referer, epgUrl, autoRefresh, syncLive, syncMovies, syncSeries, isDefault, preferHls, catchupPreferHls)
            SourceKind.M3U -> onStartM3u(name, m3uUrl, userAgent, referer, epgUrl, autoRefresh, isDefault, catchupPreferHls, syncLive, syncMovies, syncSeries)
            SourceKind.NIGHT1 -> onStartNight1?.invoke(name, m3uUrl, userAgent, referer, epgUrl, autoRefresh, isDefault, catchupPreferHls, syncLive, syncMovies, syncSeries)
            SourceKind.STALKER -> onStartStalker?.invoke(
                name, portalUrl, mac, stalkerSerialNumber, stalkerDeviceId, stalkerDeviceId2,
                stalkerSignature, userAgent, referer, autoRefresh, isDefault, syncLive, syncMovies, syncSeries,
                username, password,
            )
            SourceKind.JELLYFIN -> Unit
        }
    }
    val pageTitle = stringResource(if (editing) R.string.setup_edit_source else R.string.settings_add_type_here)
    val parent = stringResource(if (editing) R.string.settings_playlists else R.string.setup_add_source)
    val ok = stringResource(R.string.common_ok)
    val back = stringResource(R.string.common_back)
    val fieldHelp = stringResource(R.string.settings_form_field_help)
    val submitLabel = stringResource(if (editing) R.string.setup_update_source_save else R.string.setup_start_import)
    // The panel's button: only while the form can be sent, so ▶ never lands on a dead control.
    val submitButton: @Composable () -> Unit = {
        if (canStart) StageActionColumn(listOf(StageAction(OwnTVIcon.DOWNLOADS, submitLabel, { submit() })), back = null, first = startImportFocus)
    }
    val toSubmit = Modifier.focusProperties { right = startImportFocus }
    // ▶ reaches the panel's button from any row; said in the keys while the button is there.
    val submitHint = if (canStart) "▶" to submitLabel else null
    fun help(title: String, text: String, keys: List<Pair<String, String>>) =
        SettingHelp(title, text, hints = if (submitHint != null) keys.dropLast(1) + submitHint + keys.last() else keys, extra = submitButton)
    val openKeys = listOf(ok to stringResource(R.string.settings_key_open), back to parent)
    val changeKeys = listOf(ok to stringResource(R.string.settings_key_change), back to parent)
    val switchKeys = listOf(ok to stringResource(R.string.settings_key_switch), back to parent)

    @Composable
    fun field(
        label: String,
        value: String,
        onChange: (String) -> Unit,
        placeholder: String = "",
        password: Boolean = false,
        keyboardType: KeyboardType = KeyboardType.Text,
        about: String? = null,
        modifier: Modifier = Modifier,
    ) = StageFieldRow(
        icon = OwnTVIcon.PENCIL,
        label = label,
        value = value,
        onValueChange = onChange,
        help = SettingHelp(label, listOfNotNull(about, fieldHelp).joinToString(" "), extra = submitButton),
        placeholder = placeholder,
        password = password,
        keyboardType = keyboardType,
        backLabel = parent,
        submitHint = submitHint,
        modifier = modifier.then(toSubmit),
    )

    Box(modifier.fillMaxSize()) {
    if (tv.own.owntv.isNightPhonePortrait()) {
        // Portrait form: same state and callbacks, stacked fields and wrapping chips.
        AddSourcePhoneForm(
            AddSourceFormBinding(
                kind = kind, editing = editing, pageTitle = pageTitle,
                kinds = listOfNotNull(
                    SourceKind.XTREAM, SourceKind.M3U,
                    SourceKind.NIGHT1.takeIf { onStartNight1 != null },
                    SourceKind.STALKER.takeIf { onStartStalker != null },
                    SourceKind.JELLYFIN.takeIf { onStartJellyfin != null },
                ),
                onKind = if (editing) null else { k: SourceKind -> kind = k },
                onEditFromPhone = if (editing) onEditFromPhone else null,
                name = name, onName = { name = it },
                server = server, onServer = { server = it },
                username = username, onUsername = { username = it },
                password = password, onPassword = { password = it },
                m3uUrl = m3uDisplay, onM3uUrl = onM3uDisplay,
                portalUrl = portalUrl, onPortalUrl = { portalUrl = it },
                mac = mac, onMac = { mac = it }, macValid = macValid,
                stalkerSerialNumber = stalkerSerialNumber,
                onStalkerSerialNumber = { stalkerSerialNumber = it },
                stalkerDeviceId = stalkerDeviceId, onStalkerDeviceId = { stalkerDeviceId = it },
                stalkerDeviceId2 = stalkerDeviceId2, onStalkerDeviceId2 = { stalkerDeviceId2 = it },
                stalkerSignature = stalkerSignature, onStalkerSignature = { stalkerSignature = it },
                userAgent = userAgent, onUserAgent = { userAgent = it },
                referer = referer, onReferer = { referer = it },
                autoRefresh = autoRefresh, onAutoRefresh = { showAutoRefreshPicker = true },
                showDefaultToggle = showDefaultToggle, isDefault = isDefault,
                onToggleDefault = { isDefault = !isDefault },
                canTest = canTest, testRunning = sourceTest is SourceTestUi.Running,
                onTest = { if (sourceTest == null && canTest) runSourceTest() },
                hlsTesting = hlsTest is HlsTestUi.Testing,
                hlsLine = when (val t = hlsTest) {
                    is HlsTestUi.Complete -> t.test.displayText(LocalResources.current)
                    is HlsTestUi.Failed -> stringResource(R.string.setup_hls_test_failed, t.rawMessage)
                    else -> null
                },
                onHlsTest = {
                    if (hlsTest !is HlsTestUi.Testing && server.isNotBlank() &&
                        username.isNotBlank() && password.isNotBlank()
                    ) {
                        runHlsTest()
                    }
                },
                preferHls = preferHls, onTogglePreferHls = { preferHls = !preferHls },
                preferHlsDescRes = when (testedSupport ?: initial?.hlsSupported ?: HlsSupport.UNKNOWN) {
                    HlsSupport.SUPPORTED -> R.string.setup_prefer_hls_description_supported
                    HlsSupport.UNSUPPORTED -> R.string.setup_prefer_hls_description_unsupported
                    HlsSupport.UNKNOWN -> R.string.setup_prefer_hls_description
                },
                catchupPreferHls = catchupPreferHls,
                onToggleCatchupPreferHls = { catchupPreferHls = !catchupPreferHls },
                hideNewCats = if (!editing && hideNewCatsProfile >= 0) hideNewCats else null,
                onToggleHideNewCats = {
                    scope.launch {
                        settings.setHideNewCategoriesDefault(hideNewCatsProfile, !hideNewCats)
                    }
                },
                syncLive = syncLive, onSyncLive = { syncLive = it },
                syncMovies = syncMovies, onSyncMovies = { syncMovies = it },
                syncSeries = syncSeries, onSyncSeries = { syncSeries = it },
                onChooseFile = { chooseLocalFile() },
                onUaPreset = { showUaPresetPicker = true },
                canStart = canStart, submitLabel = submitLabel, onSubmit = { submit?.invoke() },
                onBack = onBack,
                jellyfinExtra = if (kind == SourceKind.JELLYFIN && onStartJellyfin != null) {
                    {
                        JellyfinSourceFields(
                            name, { name = it }, server, { server = it }, initial,
                            onStartJellyfin, onRenameJellyfin, username, password,
                        )
                    }
                } else {
                    null
                },
            ),
        )
    } else StageFullPage(
        parents = listOf(parent),
        title = pageTitle,
        count = "",
        onBack = onBack,
        rowsFocus = firstFocus,
        settingsRoot = false,
    ) {
        // Type: locked while editing (a source can't change its type).
        val kinds = listOfNotNull(
            SourceKind.XTREAM, SourceKind.M3U, SourceKind.NIGHT1.takeIf { onStartNight1 != null },
            SourceKind.STALKER.takeIf { onStartStalker != null },
            SourceKind.JELLYFIN.takeIf { onStartJellyfin != null },
        )
        val kindLabels = kinds.map {
            stringResource(
                when (it) {
                    SourceKind.XTREAM -> R.string.setup_xtream
                    SourceKind.M3U -> R.string.setup_m3u
                SourceKind.NIGHT1 -> R.string.setup_night1
                    SourceKind.STALKER -> R.string.setup_stalker_mac
                    SourceKind.JELLYFIN -> R.string.setup_jellyfin
                },
            )
        }
        val typeTitle = stringResource(R.string.settings_source_type)
        StageSettingRow(
            icon = OwnTVIcon.LIST,
            title = typeTitle,
            desc = stringResource(R.string.settings_line_source_type),
            value = if (editing) SettingValue.Action(kindLabels[kinds.indexOf(kind)]) else SettingValue.Segmented(kindLabels, kinds.indexOf(kind)),
            onClick = { if (!editing) kind = kinds[(kinds.indexOf(kind) + 1) % kinds.size] },
            onStep = if (editing) null else { step -> kind = kinds[(kinds.indexOf(kind) + step).coerceIn(0, kinds.lastIndex)] },
            help = help(
                typeTitle,
                stringResource(if (editing) R.string.setup_edit_source_description else R.string.setup_add_playlist_description),
                if (editing) listOf(back to parent) else listOf("◀ ▶" to stringResource(R.string.settings_key_change), back to parent),
            ),
        )
        if (kind == SourceKind.JELLYFIN && onStartJellyfin != null) {
            JellyfinSourceFields(
                name, { name = it }, server, { server = it }, initial, onStartJellyfin, onRenameJellyfin, username, password,
            )
            return@StageFullPage
        }
        if (editing && onEditFromPhone != null) {
            val remoteTitle = stringResource(R.string.setup_edit_from_phone)
            StageSettingRow(
                icon = OwnTVIcon.PHONE,
                title = remoteTitle,
                desc = stringResource(R.string.settings_line_add_from_phone),
                value = SettingValue.Opens(null),
                onClick = onEditFromPhone,
                modifier = toSubmit,
                help = help(remoteTitle, stringResource(R.string.settings_help_edit_from_phone), openKeys),
            )
        }
        field(stringResource(R.string.setup_source_name_optional), name, { name = it }, placeholder = stringResource(R.string.setup_default_iptv))

        when (kind) {
            SourceKind.JELLYFIN -> Unit
            SourceKind.XTREAM -> {
                field(stringResource(R.string.setup_server_url), server, { server = it }, placeholder = stringResource(R.string.setup_server_example), keyboardType = KeyboardType.Uri)
                field(stringResource(R.string.setup_username), username, { username = it })
                field(stringResource(if (editing) R.string.setup_password_keep else R.string.setup_password), password, { password = it }, password = true)
            }
            SourceKind.M3U, SourceKind.NIGHT1 -> {
                field(
                    stringResource(R.string.setup_playlist_url_local_file), m3uDisplay, onM3uDisplay,
                    placeholder = stringResource(R.string.setup_playlist_example), keyboardType = KeyboardType.Uri,
                    about = stringResource(R.string.settings_help_playlist_url),
                )
                // Night1 is a folder at a base address, never a local file: offering the
                // picker there stored a path the syncer then tried to fetch as a URL.
                if (kind == SourceKind.M3U) {
                val picked = pickedFileName ?: remember(m3uUrl) { if (m3uUrl.startsWith("/")) java.io.File(m3uUrl).name else null }
                val fileTitle = stringResource(R.string.settings_choose_local_file)
                StageSettingRow(
                    icon = OwnTVIcon.FOLDER,
                    title = fileTitle,
                    desc = picked?.let { stringResource(R.string.setup_local_file_prefix, it) } ?: stringResource(R.string.settings_line_local_file),
                    value = SettingValue.Opens(null),
                    onClick = { chooseLocalFile() },
                    modifier = toSubmit,
                    help = help(fileTitle, stringResource(R.string.setup_local_file_choose), openKeys),
                )
                }
            }
            SourceKind.STALKER -> {
                field(stringResource(R.string.setup_portal_url), portalUrl, { portalUrl = it }, placeholder = stringResource(R.string.setup_portal_example), keyboardType = KeyboardType.Uri)
                field(
                    stringResource(R.string.setup_mac_address), mac, { mac = it },
                    placeholder = stringResource(R.string.setup_mac_example),
                    about = if (mac.isNotBlank() && !macValid) stringResource(R.string.setup_mac_invalid) else null,
                )
                // Only for portals that ask for a login on top of the MAC; most do not.
                field(stringResource(R.string.settings_username_optional), username, { username = it })
                field(stringResource(R.string.settings_password_optional), password, { password = it }, password = true)
                StageSettingsHeading(stringResource(R.string.setup_stalker_advanced_identity), 5)
                field(stringResource(R.string.setup_stalker_serial_number_optional), stalkerSerialNumber, { stalkerSerialNumber = it })
                field(stringResource(R.string.setup_stalker_device_id_optional), stalkerDeviceId, { stalkerDeviceId = it })
                field(stringResource(R.string.setup_stalker_device_id2_optional), stalkerDeviceId2, { stalkerDeviceId2 = it })
                field(stringResource(R.string.setup_stalker_signature_optional), stalkerSignature, { stalkerSignature = it })
                val presetTitle = stringResource(R.string.setup_device_model_preset)
                StageSettingRow(
                    icon = OwnTVIcon.PHONE,
                    title = presetTitle,
                    desc = MAG_USER_AGENTS.firstOrNull { it.userAgent == userAgent }?.let { stringResource(it.labelRes) },
                    value = SettingValue.Opens(null),
                    onClick = { showUaPresetPicker = true },
                    modifier = toSubmit,
                    help = help(presetTitle, stringResource(R.string.setup_device_model_preset_title), openKeys),
                )
            }
        }

        StageSettingsHeading(stringResource(R.string.settings_form_optional), null)
        field(stringResource(R.string.setup_user_agent_optional), userAgent, { userAgent = it }, placeholder = stringResource(R.string.setup_user_agent_example))
        field(stringResource(R.string.setup_referer_optional), referer, { referer = it }, placeholder = stringResource(R.string.setup_referer_example))
        val refreshTitle = stringResource(R.string.setup_auto_refresh)
        StageSettingRow(
            icon = OwnTVIcon.REFRESH,
            title = refreshTitle,
            desc = stringResource(R.string.setup_auto_refresh_description),
            value = SettingValue.Choice(playlistAutoRefreshLabel(autoRefresh)),
            onClick = { showAutoRefreshPicker = true },
            modifier = toSubmit,
            help = help(refreshTitle, stringResource(R.string.setup_auto_refresh_description), changeKeys),
        )
        if (showDefaultToggle) {
            val defaultTitle = stringResource(R.string.setup_default_playlist)
            val defaultDesc = stringResource(R.string.setup_default_playlist_description)
            StageSettingRow(
                icon = OwnTVIcon.STAR,
                title = defaultTitle,
                desc = defaultDesc,
                value = SettingValue.Switch(isDefault),
                onClick = { isDefault = !isDefault },
                modifier = toSubmit,
                help = help(defaultTitle, defaultDesc, switchKeys),
            )
        }
        val testTitle = stringResource(if (sourceTest is SourceTestUi.Running) R.string.setup_testing else R.string.setup_test_connection)
        StageSettingRow(
            icon = OwnTVIcon.INFO,
            title = testTitle,
            desc = null,
            value = null,
            onClick = { if (sourceTest == null && canTest) runSourceTest() },
            enabled = canTest,
            modifier = toSubmit,
            help = help(testTitle, stringResource(R.string.setup_byo_source_description), listOf(ok to testTitle, back to parent)),
        )
        // Every Xtream source, add and edit: support is only known after a sync, so the choice is never hidden.
        if (kind == SourceKind.XTREAM) {
            val hlsTitle = stringResource(if (hlsTest is HlsTestUi.Testing) R.string.setup_hls_testing else R.string.setup_hls_test_support)
            val hlsLine = when (val t = hlsTest) {
                is HlsTestUi.Complete -> t.test.displayText(LocalResources.current)
                is HlsTestUi.Failed -> stringResource(R.string.setup_hls_test_failed, t.rawMessage)
                else -> null
            }
            StageSettingRow(
                icon = OwnTVIcon.LIVE_TV,
                title = hlsTitle,
                desc = hlsLine,
                value = null,
                // Re-entry blocked here, not by disabling: a disabled row would drop focus mid-probe.
                onClick = { if (hlsTest !is HlsTestUi.Testing && server.isNotBlank() && username.isNotBlank() && password.isNotBlank()) runHlsTest() },
                modifier = toSubmit,
                help = help(hlsTitle, hlsLine ?: stringResource(R.string.setup_prefer_hls_description), listOf(ok to hlsTitle, back to parent)),
            )
            val preferTitle = stringResource(R.string.setup_prefer_hls_live_tv)
            val preferDesc = stringResource(
                when (testedSupport ?: initial?.hlsSupported ?: HlsSupport.UNKNOWN) {
                    HlsSupport.SUPPORTED -> R.string.setup_prefer_hls_description_supported
                    HlsSupport.UNSUPPORTED -> R.string.setup_prefer_hls_description_unsupported
                    HlsSupport.UNKNOWN -> R.string.setup_prefer_hls_description
                },
            )
            StageSettingRow(
                icon = OwnTVIcon.LIVE_TV,
                title = preferTitle,
                desc = preferDesc,
                value = SettingValue.Switch(preferHls),
                onClick = { preferHls = !preferHls },
                modifier = toSubmit,
                help = help(preferTitle, preferDesc, switchKeys),
            )
        }
        // Xtream and M3U: on an M3U playlist it changes only Flussonic catch-up, whose finished
        // programmes it opens as a seekable HLS playlist.
        if (kind == SourceKind.XTREAM || kind == SourceKind.M3U) {
            val catchupTitle = stringResource(R.string.setup_prefer_hls_catchup)
            val catchupDesc = stringResource(R.string.setup_prefer_hls_catchup_description)
            StageSettingRow(
                icon = OwnTVIcon.LIVE_TV,
                title = catchupTitle,
                desc = catchupDesc,
                value = SettingValue.Switch(catchupPreferHls),
                onClick = { catchupPreferHls = !catchupPreferHls },
                modifier = toSubmit,
                help = help(catchupTitle, catchupDesc, switchKeys),
            )
        }

        if (showContentToggles) {
            StageSettingsHeading(stringResource(R.string.setup_what_to_sync), 3)
            // Night TV list types: one simple choice up front — Geral (the standard
            // list, also the "I don't know" answer), Só canais, Só filmes, Só séries —
            // mapped onto the section choices below, which stay editable (Personalizado).
            val presetLabels = listOf(
                stringResource(R.string.night_badge_general),
                stringResource(R.string.night_list_channels),
                stringResource(R.string.night_list_movies),
                stringResource(R.string.night_list_series),
                stringResource(R.string.night_list_custom),
            )
            val liveOn = syncLive != SyncScopeChoice.Off
            val moviesOn = syncMovies != SyncScopeChoice.Off
            val seriesOn = syncSeries != SyncScopeChoice.Off
            val presetIndex = when {
                liveOn && moviesOn && seriesOn -> 0
                liveOn && !moviesOn && !seriesOn -> 1
                !liveOn && moviesOn && !seriesOn -> 2
                !liveOn && !moviesOn && seriesOn -> 3
                else -> 4
            }
            fun applyPreset(index: Int) {
                when (index) {
                    0 -> { syncLive = SyncScopeChoice.Now; syncMovies = SyncScopeChoice.Later; syncSeries = SyncScopeChoice.Later }
                    1 -> { syncLive = SyncScopeChoice.Now; syncMovies = SyncScopeChoice.Off; syncSeries = SyncScopeChoice.Off }
                    2 -> { syncLive = SyncScopeChoice.Off; syncMovies = SyncScopeChoice.Now; syncSeries = SyncScopeChoice.Off }
                    3 -> { syncLive = SyncScopeChoice.Off; syncMovies = SyncScopeChoice.Off; syncSeries = SyncScopeChoice.Now }
                    else -> Unit // Personalizado: the rows below are the choice.
                }
            }
            val presetTitle = stringResource(R.string.night_list_type)
            val presetDesc = stringResource(
                when (presetIndex) {
                    0 -> R.string.night_list_general_desc
                    4 -> R.string.night_list_custom_desc
                    else -> R.string.night_list_general
                },
            )
            StageSettingRow(
                icon = OwnTVIcon.LAYERS,
                title = presetTitle,
                desc = presetDesc,
                value = SettingValue.Segmented(presetLabels, presetIndex),
                onClick = { applyPreset((presetIndex + 1) % presetLabels.size) },
                onStep = { step -> applyPreset((presetIndex + step).coerceIn(0, presetLabels.lastIndex)) },
                modifier = toSubmit,
                help = help(presetTitle, presetDesc, listOf("◀ ▶" to stringResource(R.string.settings_key_change), back to parent)),
            )
            val scopeHelp = stringResource(if (editing) R.string.setup_sync_off_editing else R.string.setup_sync_choices)
            SyncScopeStageRow(OwnTVIcon.LIVE_TV, stringResource(R.string.setup_live_tv), stringResource(R.string.setup_channels_categories), syncLive, editing, help(stringResource(R.string.setup_live_tv), scopeHelp, changeKeys), toSubmit) { syncLive = it }
            SyncScopeStageRow(OwnTVIcon.MOVIES, stringResource(R.string.setup_movies), stringResource(R.string.setup_vod_movie_catalog), syncMovies, editing, help(stringResource(R.string.setup_movies), scopeHelp, changeKeys), toSubmit) { syncMovies = it }
            SyncScopeStageRow(OwnTVIcon.SERIES, stringResource(R.string.setup_series), stringResource(R.string.setup_tv_series_catalog), syncSeries, editing, help(stringResource(R.string.setup_series), scopeHelp, changeKeys), toSubmit) { syncSeries = it }
        }
        if (!editing && hideNewCatsProfile >= 0) {
            val hideTitle = stringResource(R.string.setup_hide_new_categories)
            val hideDesc = stringResource(R.string.setup_hide_new_categories_description)
            StageSettingRow(
                icon = OwnTVIcon.EYE_OFF,
                title = hideTitle,
                desc = hideDesc,
                value = SettingValue.Switch(hideNewCats),
                onClick = { scope.launch { settings.setHideNewCategoriesDefault(hideNewCatsProfile, !hideNewCats) } },
                modifier = toSubmit,
                help = help(hideTitle, hideDesc, switchKeys),
            )
        }
    }
      // In-app, TV-safe file picker (SAF / system file picker is missing on many TVs).
      if (showFileBrowser) {
          StorageBrowser(
              title = stringResource(R.string.setup_pick_playlist_file),
              mode = BrowseMode.FILE,
              fileExtensions = setOf("m3u", "m3u8"),
              onPick = { file ->
                  showFileBrowser = false
                  m3uUrl = file.absolutePath
                  pickedFileName = file.name
                  if (name.isBlank()) name = file.nameWithoutExtension
              },
              onDismiss = { showFileBrowser = false },
          )
      }
      if (showUaPresetPicker) {
          PickerDialog(
              title = stringResource(R.string.setup_device_model_preset_title),
              options = MAG_USER_AGENTS.map { it.labelRes.toString() to stringResource(it.labelRes) },
              selected = MAG_USER_AGENTS.firstOrNull { it.userAgent == userAgent }?.labelRes?.toString()
                  ?: MAG_USER_AGENTS.first().labelRes.toString(),
              onSelect = { labelRes ->
                  userAgent = MAG_USER_AGENTS.firstOrNull { it.labelRes.toString() == labelRes }?.userAgent.orEmpty()
                  showUaPresetPicker = false
              },
              onDismiss = { showUaPresetPicker = false },
          )
      }
      if (showAutoRefreshPicker) {
          PickerDialog(
              title = stringResource(R.string.setup_auto_refresh_title),
              options = PlaylistAutoRefresh.entries.map { it.name to refreshModeLabel(it) },
              selected = autoRefresh.mode.name,
              onSelect = { value ->
                  val mode = runCatching { PlaylistAutoRefresh.valueOf(value) }.getOrDefault(PlaylistAutoRefresh.OFF)
                  showAutoRefreshPicker = false
                  // Manual needs a day count, so it hands straight over to the stepper; cancelling
                  // there leaves the previous selection untouched.
                  if (mode == PlaylistAutoRefresh.MANUAL) showManualDaysPicker = true
                  else autoRefresh = PlaylistRefresh(mode, autoRefresh.manualDays)
              },
              onDismiss = { showAutoRefreshPicker = false },
          )
      }
      if (showManualDaysPicker) {
          ManualDaysDialog(
              initialDays = autoRefresh.manualDays,
              onConfirm = { days ->
                  autoRefresh = PlaylistRefresh(PlaylistAutoRefresh.MANUAL, days)
                  showManualDaysPicker = false
              },
              onDismiss = { showManualDaysPicker = false },
          )
      }
      if (confirmMeasure) {
          tv.own.owntv.features.settings.ConfirmDialog(
              title = stringResource(R.string.settings_sources_probe_title),
              message = stringResource(R.string.settings_sources_probe_warning),
              onConfirm = { confirmMeasure = false; runConnectionMeasurement() },
              onDismiss = { confirmMeasure = false },
              confirmLabel = R.string.settings_sources_retest,
          )
      }
      sourceTest?.let { state ->
          SourceTestDialog(
              state = state,
              onDismiss = { sourceTest = null },
              // Editing only: an unsaved playlist has nowhere to keep the answer.
              onRetest = if (initial != null) { { confirmMeasure = true } } else null,
              onSkip = { measureJob?.cancel(); measureJob = null; sourceTest = null },
          )
      }
    }
}

/** Picker entry for a mode. Manual reads as an ellipsis label — it opens the day stepper. */
@Composable
private fun refreshModeLabel(mode: PlaylistAutoRefresh): String = stringResource(
    when (mode) {
        PlaylistAutoRefresh.OFF -> R.string.settings_sources_refresh_off
        PlaylistAutoRefresh.STARTUP -> R.string.settings_sources_refresh_startup
        PlaylistAutoRefresh.HOURS_6 -> R.string.settings_sources_refresh_6h
        PlaylistAutoRefresh.HOURS_12 -> R.string.settings_sources_refresh_12h
        PlaylistAutoRefresh.MANUAL -> R.string.settings_sources_refresh_manual
    },
)

/** The chosen selection as shown on a row: Manual spells out the day count it resolved to. */
@Composable
internal fun playlistAutoRefreshLabel(refresh: PlaylistRefresh): String =
    if (refresh.mode == PlaylistAutoRefresh.MANUAL) {
        pluralStringResource(R.plurals.settings_sources_refresh_days, refresh.manualDays, refresh.manualDays)
    } else {
        refreshModeLabel(refresh.mode)
    }

/**
 * Day stepper for the Manual auto-refresh interval — [DayStepperDialog] with the playlist's own
 * wording and bounds.
 */
@Composable
private fun ManualDaysDialog(initialDays: Int, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
    DayStepperDialog(
        title = stringResource(R.string.settings_sources_refresh_days_title),
        hint = stringResource(R.string.settings_sources_refresh_days_hint),
        initialDays = initialDays,
        minDays = PlaylistRefresh.MIN_MANUAL_DAYS,
        maxDays = PlaylistRefresh.MAX_MANUAL_DAYS,
        label = { days -> pluralStringResource(R.plurals.settings_sources_refresh_days, days, days) },
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/** What to sync, one row per section: ◀ ▶ (or OK) step Now / Later / Off — On / Off while editing. */
@Composable
private fun SyncScopeStageRow(
    icon: OwnTVIcon,
    label: String,
    desc: String,
    value: SyncScopeChoice,
    editing: Boolean,
    help: tv.own.owntv.features.settings.SettingHelp,
    modifier: Modifier,
    onChange: (SyncScopeChoice) -> Unit,
) {
    val options = if (editing) listOf(SyncScopeChoice.Now, SyncScopeChoice.Off) else listOf(SyncScopeChoice.Now, SyncScopeChoice.Later, SyncScopeChoice.Off)
    val labels = options.map {
        when (it) {
            SyncScopeChoice.Now -> stringResource(if (editing) R.string.setup_on else R.string.setup_now)
            SyncScopeChoice.Later -> stringResource(R.string.setup_later)
            SyncScopeChoice.Off -> stringResource(R.string.setup_off)
        }
    }
    val at = options.indexOf(value).coerceAtLeast(0)
    StageSettingRow(
        icon = icon,
        title = label,
        desc = desc,
        value = SettingValue.Segmented(labels, at),
        onClick = { onChange(options[(at + 1) % options.size]) },
        onStep = { step -> onChange(options[(at + step).coerceIn(0, options.lastIndex)]) },
        modifier = modifier,
        help = help,
    )
}

/** The add/edit form's state and callbacks, handed to the portrait form in one piece. */
private class AddSourceFormBinding(
    val kind: SourceKind,
    val editing: Boolean,
    val pageTitle: String,
    val kinds: List<SourceKind>,
    val onKind: ((SourceKind) -> Unit)?,
    val onEditFromPhone: (() -> Unit)?,
    val name: String, val onName: (String) -> Unit,
    val server: String, val onServer: (String) -> Unit,
    val username: String, val onUsername: (String) -> Unit,
    val password: String, val onPassword: (String) -> Unit,
    val m3uUrl: String, val onM3uUrl: (String) -> Unit,
    val portalUrl: String, val onPortalUrl: (String) -> Unit,
    val mac: String, val onMac: (String) -> Unit, val macValid: Boolean,
    val stalkerSerialNumber: String, val onStalkerSerialNumber: (String) -> Unit,
    val stalkerDeviceId: String, val onStalkerDeviceId: (String) -> Unit,
    val stalkerDeviceId2: String, val onStalkerDeviceId2: (String) -> Unit,
    val stalkerSignature: String, val onStalkerSignature: (String) -> Unit,
    val userAgent: String, val onUserAgent: (String) -> Unit,
    val referer: String, val onReferer: (String) -> Unit,
    val autoRefresh: PlaylistRefresh, val onAutoRefresh: () -> Unit,
    val showDefaultToggle: Boolean, val isDefault: Boolean, val onToggleDefault: () -> Unit,
    val canTest: Boolean, val testRunning: Boolean, val onTest: () -> Unit,
    val hlsTesting: Boolean, val hlsLine: String?, val onHlsTest: () -> Unit,
    val preferHls: Boolean, val onTogglePreferHls: () -> Unit, val preferHlsDescRes: Int,
    val catchupPreferHls: Boolean, val onToggleCatchupPreferHls: () -> Unit,
    val hideNewCats: Boolean?, val onToggleHideNewCats: () -> Unit,
    val syncLive: SyncScopeChoice, val onSyncLive: (SyncScopeChoice) -> Unit,
    val syncMovies: SyncScopeChoice, val onSyncMovies: (SyncScopeChoice) -> Unit,
    val syncSeries: SyncScopeChoice, val onSyncSeries: (SyncScopeChoice) -> Unit,
    val onChooseFile: () -> Unit,
    val onUaPreset: () -> Unit,
    val canStart: Boolean, val submitLabel: String, val onSubmit: () -> Unit,
    val onBack: () -> Unit,
    val jellyfinExtra: (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit)?,
)

/**
 * The portrait add/edit form: every field, toggle and choice the Stage page shows, in the
 * same order, as stacked fields and wrapping chips. Jellyfin keeps its own field block.
 */
@Composable
private fun AddSourcePhoneForm(b: AddSourceFormBinding) {
    val jellyfin = b.kind == SourceKind.JELLYFIN
    val kindLabels = b.kinds.map {
        stringResource(
            when (it) {
                SourceKind.XTREAM -> R.string.setup_xtream
                SourceKind.M3U -> R.string.setup_m3u
                SourceKind.NIGHT1 -> R.string.setup_night1
                SourceKind.STALKER -> R.string.setup_stalker_mac
                SourceKind.JELLYFIN -> R.string.setup_jellyfin
            },
        )
    }
    @Composable
    fun field(
        labelRes: Int, value: String, onChange: (String) -> Unit,
        placeholderRes: Int? = null, password: Boolean = false,
        keyboardType: KeyboardType = KeyboardType.Text, error: String? = null,
    ) = tv.own.owntv.PhoneFormFieldData(
        label = stringResource(labelRes), value = value, onChange = onChange,
        placeholder = placeholderRes?.let { stringResource(it) }.orEmpty(),
        password = password, keyboardType = keyboardType, error = error,
    )
    val fields = if (jellyfin) emptyList() else buildList {
        add(field(R.string.setup_source_name_optional, b.name, b.onName, R.string.setup_default_iptv))
        when (b.kind) {
            SourceKind.XTREAM -> {
                add(field(R.string.setup_server_url, b.server, b.onServer, R.string.setup_server_example, keyboardType = KeyboardType.Uri))
                add(field(R.string.setup_username, b.username, b.onUsername))
                add(
                    field(
                        if (b.editing) R.string.setup_password_keep else R.string.setup_password,
                        b.password, b.onPassword, password = true,
                    ),
                )
            }
            SourceKind.M3U, SourceKind.NIGHT1 -> add(
                field(
                    R.string.setup_playlist_url_local_file, b.m3uUrl, b.onM3uUrl,
                    R.string.setup_playlist_example, keyboardType = KeyboardType.Uri,
                ),
            )
            SourceKind.STALKER -> {
                add(field(R.string.setup_portal_url, b.portalUrl, b.onPortalUrl, R.string.setup_portal_example, keyboardType = KeyboardType.Uri))
                add(
                    field(
                        R.string.setup_mac_address, b.mac, b.onMac, R.string.setup_mac_example,
                        error = if (b.mac.isNotBlank() && !b.macValid) {
                            stringResource(R.string.setup_mac_invalid)
                        } else {
                            null
                        },
                    ),
                )
                add(field(R.string.settings_username_optional, b.username, b.onUsername))
                add(field(R.string.settings_password_optional, b.password, b.onPassword, password = true))
                add(field(R.string.setup_stalker_serial_number_optional, b.stalkerSerialNumber, b.onStalkerSerialNumber))
                add(field(R.string.setup_stalker_device_id_optional, b.stalkerDeviceId, b.onStalkerDeviceId))
                add(field(R.string.setup_stalker_device_id2_optional, b.stalkerDeviceId2, b.onStalkerDeviceId2))
                add(field(R.string.setup_stalker_signature_optional, b.stalkerSignature, b.onStalkerSignature))
            }
            SourceKind.JELLYFIN -> Unit
        }
    }
    val liveOn = b.syncLive != SyncScopeChoice.Off
    val moviesOn = b.syncMovies != SyncScopeChoice.Off
    val seriesOn = b.syncSeries != SyncScopeChoice.Off
    val presetIndex = when {
        liveOn && moviesOn && seriesOn -> 0
        liveOn && !moviesOn && !seriesOn -> 1
        !liveOn && moviesOn && !seriesOn -> 2
        !liveOn && !moviesOn && seriesOn -> 3
        else -> 4
    }
    @Composable
    fun scope(labelRes: Int, value: SyncScopeChoice, onChange: (SyncScopeChoice) -> Unit):
        tv.own.owntv.PhoneFormScopeData {
        val options = if (b.editing) {
            listOf(SyncScopeChoice.Now, SyncScopeChoice.Off)
        } else {
            listOf(SyncScopeChoice.Now, SyncScopeChoice.Later, SyncScopeChoice.Off)
        }
        return tv.own.owntv.PhoneFormScopeData(
            label = stringResource(labelRes),
            options = options.map {
                stringResource(
                    when (it) {
                        SyncScopeChoice.Now -> if (b.editing) R.string.setup_on else R.string.setup_now
                        SyncScopeChoice.Later -> R.string.setup_later
                        SyncScopeChoice.Off -> R.string.setup_off
                    },
                )
            },
            selected = options.indexOf(value).coerceAtLeast(0),
            onSelect = { onChange(options[it]) },
        )
    }
    tv.own.owntv.NightPhoneSourceForm(
        title = b.pageTitle,
        onBack = b.onBack,
        kindLabels = kindLabels,
        kindSelected = b.kinds.indexOf(b.kind).coerceAtLeast(0),
        onKind = b.onKind?.let { onKind -> { index: Int -> onKind(b.kinds[index]) } },
        topAction = b.onEditFromPhone?.let {
            tv.own.owntv.PhoneActionData(
                stringResource(R.string.setup_edit_from_phone), R.drawable.ic_night_phone,
            ) { it() }
        },
        fields = fields,
        fieldActions = buildList {
            if (b.kind == SourceKind.M3U) {
                add(
                    tv.own.owntv.PhoneActionData(
                        stringResource(R.string.settings_choose_local_file),
                        R.drawable.ic_night_folder,
                    ) { b.onChooseFile() },
                )
            }
            if (b.kind == SourceKind.STALKER) {
                add(
                    tv.own.owntv.PhoneActionData(
                        stringResource(R.string.setup_device_model_preset),
                        R.drawable.ic_night_phone,
                    ) { b.onUaPreset() },
                )
            }
        },
        optionalHeading = stringResource(R.string.settings_form_optional),
        optionalFields = if (jellyfin) emptyList() else listOf(
            field(R.string.setup_user_agent_optional, b.userAgent, b.onUserAgent, R.string.setup_user_agent_example),
            field(R.string.setup_referer_optional, b.referer, b.onReferer, R.string.setup_referer_example),
        ),
        choices = if (jellyfin) emptyList() else buildList {
            add(
                tv.own.owntv.PhoneFormChoiceData(
                    label = stringResource(R.string.setup_auto_refresh),
                    desc = stringResource(R.string.setup_auto_refresh_description),
                    value = playlistAutoRefreshLabel(b.autoRefresh),
                    onClick = b.onAutoRefresh,
                ),
            )
            add(
                tv.own.owntv.PhoneFormChoiceData(
                    label = stringResource(
                        if (b.testRunning) R.string.setup_testing else R.string.setup_test_connection,
                    ),
                    enabled = b.canTest && !b.testRunning,
                    onClick = b.onTest,
                ),
            )
            if (b.kind == SourceKind.XTREAM) {
                add(
                    tv.own.owntv.PhoneFormChoiceData(
                        label = stringResource(
                            if (b.hlsTesting) R.string.setup_hls_testing
                            else R.string.setup_hls_test_support,
                        ),
                        desc = b.hlsLine,
                        enabled = !b.hlsTesting,
                        onClick = b.onHlsTest,
                    ),
                )
            }
        },
        toggles = if (jellyfin) emptyList() else buildList {
            if (b.showDefaultToggle) {
                add(
                    tv.own.owntv.PhoneFormToggleData(
                        stringResource(R.string.setup_default_playlist),
                        stringResource(R.string.setup_default_playlist_description),
                        b.isDefault, b.onToggleDefault,
                    ),
                )
            }
            if (b.kind == SourceKind.XTREAM) {
                add(
                    tv.own.owntv.PhoneFormToggleData(
                        stringResource(R.string.setup_prefer_hls_live_tv),
                        stringResource(b.preferHlsDescRes), b.preferHls, b.onTogglePreferHls,
                    ),
                )
            }
            if (b.kind == SourceKind.XTREAM || b.kind == SourceKind.M3U) {
                add(
                    tv.own.owntv.PhoneFormToggleData(
                        stringResource(R.string.setup_prefer_hls_catchup),
                        stringResource(R.string.setup_prefer_hls_catchup_description),
                        b.catchupPreferHls, b.onToggleCatchupPreferHls,
                    ),
                )
            }
            b.hideNewCats?.let { hide ->
                add(
                    tv.own.owntv.PhoneFormToggleData(
                        stringResource(R.string.setup_hide_new_categories),
                        stringResource(R.string.setup_hide_new_categories_description),
                        hide, b.onToggleHideNewCats,
                    ),
                )
            }
        },
        scopeHeading = if (jellyfin) null else stringResource(R.string.setup_what_to_sync),
        scopePresetLabels = if (jellyfin) emptyList() else listOf(
            stringResource(R.string.night_badge_general),
            stringResource(R.string.night_list_channels),
            stringResource(R.string.night_list_movies),
            stringResource(R.string.night_list_series),
            stringResource(R.string.night_list_custom),
        ),
        scopePresetSelected = presetIndex,
        onScopePreset = if (jellyfin) null else { index: Int ->
            when (index) {
                0 -> {
                    b.onSyncLive(SyncScopeChoice.Now)
                    b.onSyncMovies(SyncScopeChoice.Later)
                    b.onSyncSeries(SyncScopeChoice.Later)
                }
                1 -> {
                    b.onSyncLive(SyncScopeChoice.Now)
                    b.onSyncMovies(SyncScopeChoice.Off)
                    b.onSyncSeries(SyncScopeChoice.Off)
                }
                2 -> {
                    b.onSyncLive(SyncScopeChoice.Off)
                    b.onSyncMovies(SyncScopeChoice.Now)
                    b.onSyncSeries(SyncScopeChoice.Off)
                }
                3 -> {
                    b.onSyncLive(SyncScopeChoice.Off)
                    b.onSyncMovies(SyncScopeChoice.Off)
                    b.onSyncSeries(SyncScopeChoice.Now)
                }
                else -> Unit // Personalizado: the scope chips below are the choice.
            }
        },
        scopes = if (jellyfin) emptyList() else listOf(
            scope(R.string.setup_live_tv, b.syncLive, b.onSyncLive),
            scope(R.string.setup_movies, b.syncMovies, b.onSyncMovies),
            scope(R.string.setup_tv_series_catalog, b.syncSeries, b.onSyncSeries),
        ),
        submitLabel = b.submitLabel,
        submitEnabled = b.canStart,
        onSubmit = b.onSubmit,
        showSubmit = !jellyfin,
        extra = b.jellyfinExtra,
    )
}

/** True when [head] (first bytes of a picked file) looks like an M3U playlist, or the name says so. */
internal fun looksLikeM3u(head: ByteArray, displayName: String): Boolean {
    val text = head.decodeToString().trimStart('\uFEFF', ' ', '\t', '\r', '\n')
    if (text.startsWith("#EXTM3U")) return true
    val lower = displayName.lowercase()
    return (lower.endsWith(".m3u") || lower.endsWith(".m3u8")) && text.contains("#EXTINF")
}

/**
 * Validates a SAF-picked playlist and returns (stored value, display name), or null when the
 * file is not an M3U. Keeps a persistable read grant on the content:// URI; when the system
 * refuses one, copies the file into private storage and stores that path instead, so the
 * source never silently breaks on the next launch. Never logs the URI or file contents.
 */
private fun readPickedPlaylist(context: android.content.Context, uri: Uri): Pair<String, String>? {
    val displayName = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "playlist.m3u"
    val head = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(8192)
            var read = 0
            while (read < buffer.size) {
                val n = input.read(buffer, read, buffer.size - read)
                if (n < 0) break
                read += n
            }
            buffer.copyOf(read)
        }
    }.getOrNull() ?: return null
    if (!looksLikeM3u(head, displayName)) return null
    if (tv.own.owntv.core.storage.StorageAccess.persistAccess(context, uri, readOnly = true)) {
        return uri.toString() to displayName
    }
    val dir = java.io.File(context.filesDir, "local-playlists").apply { mkdirs() }
    val copy = java.io.File(dir, java.util.UUID.randomUUID().toString() + ".m3u")
    val copied = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            copy.outputStream().use { input.copyTo(it) }
        } != null
    }.getOrDefault(false)
    if (!copied) {
        runCatching { copy.delete() }
        return null
    }
    return copy.absolutePath to displayName
}
