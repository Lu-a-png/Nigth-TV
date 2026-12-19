package tv.own.owntv.player

import tv.own.owntv.ui.theme.hudShade
import tv.own.owntv.ui.theme.hudInk
import androidx.activity.compose.BackHandler
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tv.own.owntv.R
import tv.own.owntv.core.i18n.HorizontalDirection
import tv.own.owntv.core.i18n.horizontalDirection
import tv.own.owntv.core.settings.PlayerDpadUpDownAction
import tv.own.owntv.core.settings.PlayerRemoteOptions
import tv.own.owntv.core.settings.RemoteShortcutAction
import tv.own.owntv.core.settings.RemoteShortcutPress
import tv.own.owntv.ui.components.LocalRemoteShortcuts
import tv.own.owntv.ui.components.OwnTVIcon
import tv.own.owntv.ui.components.OwnTVSpinner
import tv.own.owntv.ui.components.displayText // PlayerFailureReason.displayText, for the error overlay
import tv.own.owntv.ui.theme.gradientWash

/**
 * The full-screen player HUD. This file owns the HUD's STATE — visibility, direct tune, the dialog the
 * user has open, the zap/engine flashes — and composes the pieces that draw it. Those pieces live in
 * sibling files: [PlayerHudChrome] (top bar, OSD cards, transport, bottom bar), [PlayerHudControls]
 * (buttons, seek bars, shared formatters) and [PlayerHudDialogs] (every dialog the HUD opens).
 */

@Composable
private fun PlaybackFailure.displayText(): String {
    // Resolved through the same [describe] mapping the toast renderer uses. LocalConfiguration is read
    // so a language change still recomposes this, exactly as stringResource would.
    androidx.compose.ui.platform.LocalConfiguration.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    return describe { id, args -> resources.getString(id, *args.toTypedArray()) }
}

internal const val DIRECT_TUNE_TIMEOUT_MS = 2_000L
private const val DIRECT_TUNE_FEEDBACK_MS = 1_500L
private const val DIRECT_TUNE_PLAYBACK_WAIT_MS = 8_000L
private const val MAX_DIRECT_TUNE_DIGITS = 5
private const val PLAYER_SHORTCUT_LONG_PRESS_MS = 600L
/** Where the skip button sits: above the controls' dock, so the two never touch. */
private val SKIP_PILL_BOTTOM = 150.dp

/** Re-poll for late-arriving audio/subtitle tracks while the track menu is open and still empty.
 *  20 × 300 ms = 6 s, comfortably past the slowest observed HDR/DTS track report, then it stops. */
private const val TRACK_POLL_MS = 300L
private const val TRACK_POLL_TRIES = 20

/** A stall shorter than this is an ordinary re-buffer and gets the plain spinner. Past it, a line under the
 *  spinner says the stream is reconnecting by itself, so a long outage doesn't look like a hung app.
 *  Counted from the stall, which itself only starts once the buffer (~10s) has run dry. */
private const val RECONNECT_NOTICE_AFTER_MS = 10_000L

internal enum class HudDialog { NONE, AUDIO, SUBS, SPEED, ZOOM, QUALITY, VOLUME, JUMP_BACK, SLEEP_TIMER, SOURCES }

/**
 * "Sources": the other versions of the live channel playing ([tv.own.owntv.core.live.ChannelVersions]).
 * [load] is read as the list opens, never on a zap; [playingId] marks the one on screen; [onPick]
 * tunes the pick through Live TV's normal tune.
 */
class HudSources(
    val load: suspend () -> List<tv.own.owntv.core.live.ChannelVersion>,
    val playingId: Long,
    val onPick: (tv.own.owntv.core.database.entity.ChannelEntity) -> Unit,
)

/**
 * "Sources" for a movie/episode: the title's playable sources in failover order,
 * named by audio only (Dublado / Legendado / Reserva | …). [options] and
 * [playingIndex] are read as the list opens; [onPick] switches source at the
 * current position, inside the player.
 */
class HudVodSources(
    val options: () -> List<tv.own.owntv.features.shell.components.VodSourceOption>,
    val playingIndex: () -> Int,
    val onPick: (Int) -> Unit,
)

/** The guide's answer for "Go back to…"'s first row; held in a box so "answered: no row" differs from "not answered yet". */
private class Lookup(val start: tv.own.owntv.core.live.CatchupProgrammeStart?)

/** What the top-left channel OSD shows for direct tune: the digits being typed, the channel a number
 *  resolved to, or a failure message. All three render as the same card as the channel OSD. */
private sealed interface TuneOsd {
    data class Entry(val digits: String) : TuneOsd
    data class Tuned(val info: DirectTuneChannelInfo) : TuneOsd
    data class Message(val digits: String, val text: String) : TuneOsd
}

@Composable
fun PlayerHud(
    player: PlaybackEngine,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onPip: (() -> Unit)? = null,
    // Switch to audio-only mode (stops video decode, surfaces the top-bar now-playing bar). Null hides it.
    onAudioMode: (() -> Unit)? = null,
    // Live only, and only when Multiview is switched on in Settings: turn this channel into tile 1 of
    // the grid. Null hides the button entirely — the feature is opt-in, like the record button.
    onMultiview: (() -> Unit)? = null,
    // Live only, and only once "Record what I'm watching" is switched on in Settings: record the
    // channel already playing, over the connection already open. Null hides the button entirely —
    // the feature does not exist until the user has accepted the one-connection trade-off.
    onRecordThis: (() -> Unit)? = null,
    /** True while that recording is running, so the button can say Stop instead of Record. */
    recordingThis: Boolean = false,
    // True while the shell draws an overlay ABOVE the HUD (e.g. the channel-list overlay). The HUD goes
    // inert: its auto-hide timer pauses and — crucially — it makes no focus requests, so it can't yank
    // D-pad focus off the overlay. The existing dialog guard below covers only the HUD's OWN dialogs;
    // shell-level overlays need this flag. Default false = no behavior change for other callers.
    inert: Boolean = false,
    onChannelUp: (() -> Unit)? = null,
    onChannelDown: (() -> Unit)? = null,
    // Live: open the channel-list overlay (Left while the controls are hidden). Null = not a live channel.
    onOpenChannelList: (() -> Unit)? = null,
    // Live: open the watch-history list (Right while the controls are hidden) — jump straight back to a
    // recent channel without leaving full-screen. Null = not a live channel.
    onOpenHistoryList: (() -> Unit)? = null,
    // Live rewind / timeshift (catch-up channels). onRewindLive non-null = this live channel can rewind;
    // timeshiftOffsetSec non-null = currently watching that many seconds behind the live edge.
    onRewindLive: (() -> Unit)? = null,
    onForwardLive: (() -> Unit)? = null,
    onGoToLive: (() -> Unit)? = null,
    onScrubLive: ((Int) -> Unit)? = null, // timeline scrub: +sec = back, −sec = toward live
    // The playing channel's guide, for the timeline's programme ticks and the scrub bubble's name.
    liveProgrammes: List<LiveProgramme> = emptyList(),
    /** The saved copy's holes, for the rewind bar. */
    liveGaps: () -> List<LongRange> = { emptyList() },
    // "Go back to…": aim at a point in the archive instead of nudging toward it with rewind. Null =
    // not a catch-up channel. [jumpBackOptions] is read when the list opens so its clock times are
    // computed against the moment the user asked, not the moment the HUD was composed.
    jumpBackOptions: (() -> List<Int>)? = null,
    onJumpBack: ((Int) -> Unit)? = null,
    // When set, the catch-up button tries the channel's archive page (days and programmes) first; it returns
    // false when the channel has no guide, and the button then opens the "Go back to…" list.
    onOpenArchive: (suspend () -> Boolean)? = null,
    // Whether the catch-up button is labelled and acts as the Archive page.
    catchupOpensArchive: Boolean = false,
    // Back to the channel watched before this one. Null hides the button (no previous channel yet).
    onPreviousChannel: (() -> Unit)? = null,
    // Archive depth of the current channel, for the exact-time picker's day/HH:MM bounds.
    jumpBackWindowSec: (() -> Int)? = null,
    // The start of the programme on air, from the guide, offered first in "Go back to…". Looked up as
    // the list opens; null (or a null answer) = no such row.
    jumpBackProgrammeStart: (suspend () -> tv.own.owntv.core.live.CatchupProgrammeStart?)? = null,
    // Read as a lambda, not a value: the offset ticks once a second, and taking it as a plain Int?
    // made the shell (the caller) recompose on every tick just to hand it over. Invoked below, so the
    // per-second read lands in the HUD's own scope, which already recomposes with the position clock.
    timeshiftOffsetSec: (() -> Int?)? = null,
    // Direct tune: enter a provider channel number to switch channels. Null = disabled (not live / no channel).
    onTuneToNumber: (suspend (Int) -> DirectTuneResult)? = null,
    // Channel identity key for direct tune: changing this cancels any in-flight submission.
    directTuneContextKey: Long = 0L,
    remoteOptions: PlayerRemoteOptions = PlayerRemoteOptions(), // Settings › Remote shortcuts › Player buttons
    // Live "compatibility mode": pin this channel to the mpv engine (fixes UHD artifacts / undecodable
    // streams ExoPlayer can't handle). null = not a live channel; true = currently pinned to mpv.
    compatMode: Boolean? = null,
    onToggleCompatMode: (() -> Unit)? = null,
    // VOD engine toggle: switch THIS movie/episode between mpv and ExoPlayer (e.g. to reach tracks only
    // one engine exposes, or to try the other engine on a problem file). null = not a VOD;
    // true = currently playing on ExoPlayer.
    vodOnExo: Boolean? = null,
    onToggleVodEngine: (() -> Unit)? = null,
    // Movie/episode only: open the OpenSubtitles search from the Subtitles dialog.
    // Null for Live TV and when there's no current-item context, which hides the ADD SUBTITLES row.
    onSearchSubtitles: (() -> Unit)? = null,
    // Movie/episode only: pick a local subtitle file — no account needed, same gating.
    onSelectLocalSubtitle: (() -> Unit)? = null,
    // Movie/episode only: the subtitle files in the chosen folder, same gating.
    onFindSubtitleInFolder: (() -> Unit)? = null,
    // Favorite toggle for the CURRENT item (live channel / movie / series). Null hides the button
    // (no item context). [favorite] = current state — fills the star teal when true.
    favorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    // Live guide card (Before / Now playing / Next for the playing channel) — supplied by the shell
    // (the EPG data lives in LiveViewModel, not the player). Rendered on the right edge whenever the
    // controls are visible, like the top-bar channel card; informational only, never focusable.
    liveEpgCard: (@Composable () -> Unit)? = null,
    // Now/next lines for the channel-change banner (the playing channel's guide). Null = name only.
    zapGuide: (@Composable () -> Unit)? = null,
    // The channel a CH+/- step moved to. The banner names it at once; the engine's metadata still
    // names the previous channel until the new stream opens, next to [zapGuide]'s new programme.
    zapChannel: DirectTuneChannelInfo? = null,
    // The archive's own wall-clock instant while catch-up/rewind is playing; null means the picture is
    // the present, and only the real clock shows. Drives the second, framed clock at top centre.
    // Lambda for the same reason as [timeshiftOffsetSec]: this instant advances every second too.
    watchingWallMs: (() -> Long?)? = null,
    // When the programme on air ends, read as the sleep timer opens. Null = no "End of programme".
    sleepProgrammeEndMs: (() -> Long?)? = null,
    // Settings → "Left and right rewind live TV": with the controls hidden, Left/Right on a
    // catch-up channel scrub instead of opening the lists. Films always seek.
    liveLeftRightRewinds: Boolean = false,
    // Sports Hub — only for a channel started from a match; all null means the plain Live player.
    // The match's score line under the channel name, drawn only while the controls are up.
    matchLine: (@Composable () -> Unit)? = null,
    // The other channels showing the match, and their count for the tool's label.
    onOtherChannels: (() -> Unit)? = null,
    otherChannelsCount: Int = 0,
    // The match page.
    // A goal toast for another followed match is up: OK switches to it instead of showing the controls.
    onToastOk: (() -> Unit)? = null,
    // Live only: the Sources button and its list. Null hides the button.
    sources: HudSources? = null,
    // Movie/episode only: the same Sources button, switching the title's source
    // (Dublado/Legendado/Reserva) without leaving the player. Null hides it.
    vodSources: HudVodSources? = null,
) {
    // Nothing that ticks is read in this root scope: with the controls hidden it used to recompose
    // the whole HUD once a second for a position nobody could see. The offset, the archive clock and the
    // position are handed down as lambdas and read by the piece that draws them.
    val timeshiftOffset: () -> Int? = { timeshiftOffsetSec?.invoke() }
    val layoutDirection = LocalLayoutDirection.current
    val isPlaying by player.isPlaying.collectAsStateWithLifecycle()
    val position = player.position.collectAsStateWithLifecycle()
    val duration by player.duration.collectAsStateWithLifecycle()
    val buffering by player.buffering.collectAsStateWithLifecycle()
    val error by player.error.collectAsStateWithLifecycle()
    val errorInfo by player.errorInfo.collectAsStateWithLifecycle()
    val providerBackOff by player.providerBackOff.collectAsStateWithLifecycle()
    val stalledSinceMs by player.stalledSinceMs.collectAsStateWithLifecycle()
    val nav by player.nav.collectAsStateWithLifecycle()
    val volume by player.volume.collectAsStateWithLifecycle()
    val videoRes by player.videoRes.collectAsStateWithLifecycle()
    val streamChips by player.streamChips.collectAsStateWithLifecycle()
    val engineChip by player.engineChip.collectAsStateWithLifecycle()
    val audioCount by player.audioCount.collectAsStateWithLifecycle()
    val audioDelayMs by player.audioDelayMs.collectAsStateWithLifecycle()
    val audioDelayRemembered by player.audioDelayRemembered.collectAsStateWithLifecycle()
    val subCount by player.subCount.collectAsStateWithLifecycle()
    val zoomMode by player.zoomMode.collectAsStateWithLifecycle()
    val speed by player.speed.collectAsStateWithLifecycle()
    val isLive = player.isLiveContent
    val switchedToExo = stringResource(R.string.player_switch_exo)
    val switchedToMpv = stringResource(R.string.player_switch_mpv)
    val tuneNotFound = stringResource(R.string.player_channel_not_found)
    val multipleChannels = stringResource(R.string.player_multiple_channels)
    val tuneFailed = stringResource(R.string.player_tune_failed)

    val nextUpTitle by player.nextUpTitle.collectAsStateWithLifecycle()
    // The sleep timer's "End of episode" stops there, so there is no next to count down to.
    val stopsAtItemEnd by player.stopsAtItemEnd.collectAsStateWithLifecycle()

    var dialog by remember { mutableStateOf(HudDialog.NONE) }
    val playFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val catchFocus = remember { FocusRequester() }
    val nextFocus = remember { FocusRequester() }
    // The timeline, and whether the next reveal of the controls lands on it rather than Play.
    val seekFocus = remember { FocusRequester() }
    var focusSeekOnShow by remember { mutableStateOf(false) }

    // Skip intro & credits: core decides what the button does and when the episode moves on.
    val skip = org.koin.compose.koinInject<tv.own.owntv.player.SkipSegmentController>()
    val activeSkip by skip.active.collectAsStateWithLifecycle()
    val upNext by skip.upNext.collectAsStateWithLifecycle()
    val skipButtonShow by skip.buttonShow.collectAsStateWithLifecycle()
    val skipFocus = remember { FocusRequester() }

    // Next-episode countdown card (VOD queues only): appears at core's card time — 30 s before the
    // end of the file, or at the start of the end credits when they are known — counts down to the
    // advance, and offers Play now / Cancel. Skipping the end credits automatically shows a short
    // notice instead, which any key turns into watching the credits.
    var autoNextDismissed by remember { mutableStateOf(false) }
    // Re-arm when the queued next episode changes (i.e. after an advance to a new item).
    LaunchedEffect(nextUpTitle, nav.hasNext) { autoNextDismissed = false }
    // Derived, so the root recomposes when the card appears or goes, not on every position tick.
    val msToAdvance: () -> Long = { if (!isLive && duration > 0L) upNext.advanceAtMs - position.value else Long.MAX_VALUE }
    val nextCardDue by remember(isLive, duration, upNext) {
        derivedStateOf { !isLive && duration > 0L && position.value >= upNext.cardAtMs && msToAdvance() >= 0L }
    }
    val nextDue = !isLive && error == null && nav.hasNext && nextUpTitle != null && !stopsAtItemEnd &&
        nextCardDue && !autoNextDismissed
    val showNextCard = nextDue && !upNext.notice
    val showNextNotice = nextDue && upNext.notice

    var controlsVisible by remember { mutableStateOf(true) }
    // Estilo celular portrait: touch drives the HUD (tap toggles, phone-sized buttons).
    // TV/landscape/other layouts keep the key-driven HUD exactly as before.
    val nightPhone = tv.own.owntv.isNightPhonePortrait()
    var showInfo by remember { mutableStateOf(false) } // stream technical-info overlay
    // Used only by "Report this stream", which writes the current readout into the playback log.
    val reportContext = androidx.compose.ui.platform.LocalContext.current
    val reportResources = androidx.compose.ui.platform.LocalResources.current
    var wakeTick by remember { mutableIntStateOf(0) }
    val forceShow = error != null || dialog != HudDialog.NONE
    // First Back hides the controls (instead of leaving the channel); with the controls already hidden
    // this handler is disabled, so Back falls through to the shell, which exits the player. Also disabled
    // while an error/dialog is up (a dialog handles its own Back; an error should exit).
    BackHandler(enabled = controlsVisible && !forceShow) { controlsVisible = false }
    // Channel zap (live only): a brief "now watching" card on up/down without revealing the full HUD.
    val canZap = onChannelUp != null && onChannelDown != null
    var channelFlash by remember { mutableIntStateOf(0) }
    var showFlash by remember { mutableStateOf(false) }
    LaunchedEffect(channelFlash) { if (channelFlash > 0) { showFlash = true; delay(3000); showFlash = false } }

    // Engine-switch confirmation toast: a brief "Switched to MPV/ExoPlayer" at the bottom-center when the
    // user flips the engine via the HUD toggle. Mirrors the channel-flash pattern above.
    var engineMsg by remember { mutableStateOf<String?>(null) }
    var engineFlash by remember { mutableIntStateOf(0) }
    LaunchedEffect(engineFlash) { if (engineFlash > 0) { delay(1800); engineMsg = null } }

    // The skip button: for its first seconds (and whenever the controls are up), or the whole part.
    val skipWindowOpen by remember(activeSkip, skipButtonShow) {
        derivedStateOf {
            val a = activeSkip
            a != null && skipButtonShow.showsAt(position.value - a.enteredAtMs)
        }
    }
    val showSkipPill = activeSkip != null && !isLive && error == null && !showNextCard && !showNextNotice &&
        (skipWindowOpen || controlsVisible)    // An automatic skip says so, in the same short toast the engine switch uses.
    val skippedTexts = mapOf(
        tv.own.owntv.core.skip.SkipKind.INTRO to stringResource(R.string.player_skipped_intro),
        tv.own.owntv.core.skip.SkipKind.RECAP to stringResource(R.string.player_skipped_recap),
        tv.own.owntv.core.skip.SkipKind.CREDITS to stringResource(R.string.player_skipped_credits),
        tv.own.owntv.core.skip.SkipKind.PREVIEW to stringResource(R.string.player_skipped_preview),
    )
    LaunchedEffect(skip) {
        skip.skipped.collect { kind -> engineMsg = skippedTexts[kind]; engineFlash++ }
    }
    // A channel juddering on ExoPlayer: say once that the other engine may play it smoothly. Longer than
    // the switch confirmation — this one has to be read.
    val smoothnessHint by player.smoothnessHint.collectAsStateWithLifecycle()
    val smoothnessHintText = stringResource(R.string.player_smoothness_hint)
    LaunchedEffect(smoothnessHint) {
        if (smoothnessHint) {
            engineMsg = smoothnessHintText
            delay(6_000)
            if (engineMsg == smoothnessHintText) engineMsg = null
        }
    }
    // Wrap the engine toggles so a click also surfaces the toast naming the engine we're switching TO.
    val toggleCompat: (() -> Unit)? = onToggleCompatMode?.let { cb -> {
        engineMsg = if (compatMode == true) switchedToExo else switchedToMpv; engineFlash++; cb()
    } }
    val toggleVod: (() -> Unit)? = onToggleVodEngine?.let { cb -> {
        engineMsg = if (vodOnExo == true) switchedToMpv else switchedToExo; engineFlash++; cb()
    } }

    // ---- Direct tune (channel-number entry) ----
    var digitBuffer by remember { mutableStateOf("") }
    var submissionRequest by remember { mutableStateOf<Int?>(null) }
    var submissionTick by remember { mutableIntStateOf(0) }

    var lookupInFlight by remember { mutableStateOf(false) }

    var tuneOsd by remember { mutableStateOf<TuneOsd?>(null) }
    var tuneOsdTick by remember { mutableIntStateOf(0) }

    val digitsActive = digitBuffer.isNotEmpty()
    val heldDigitKeys = remember { mutableSetOf<Key>() }

    val cancelDirectTune: () -> Unit = {
        digitBuffer = ""
        submissionRequest = null
        tuneOsd = null
        heldDigitKeys.clear()
        submissionTick++
        tuneOsdTick++
    }

    val zap: (Int) -> Unit = { d ->
        cancelDirectTune()
        (if (d < 0) onChannelUp else onChannelDown)?.invoke(); channelFlash++
    }

    // Restartable timeout: each new digit restarts the ~2 s window. On expiry, submit.
    LaunchedEffect(digitBuffer) {
        if (digitBuffer.isEmpty()) return@LaunchedEffect
        delay(DIRECT_TUNE_TIMEOUT_MS)
        val num = digitBuffer.toIntOrNull()
        digitBuffer = ""
        if (num != null) { submissionRequest = num; submissionTick++ }
        else tuneOsd = null
    }
    // Submission: keyed on the immutable tick so setting submissionRequest=null doesn't cancel us.
    // lookupInFlight covers only the suspend callback, not the result-display period.
    LaunchedEffect(submissionTick) {
        val num = submissionRequest ?: return@LaunchedEffect
        submissionRequest = null
        lookupInFlight = true
        val result = try {
            onTuneToNumber?.invoke(num)
        } finally {
            lookupInFlight = false
            // A KeyUp can be lost when focus or the window changes mid-entry (dialog, PiP, app switch),
            // which would strand that digit in the held set and make the key dead until the next KeyUp.
            // A completed submission ends the entry, so no held state can legitimately survive it.
            heldDigitKeys.clear()
        }
        tuneOsd = when (result) {
            is DirectTuneResult.Found -> TuneOsd.Tuned(result.channel)
            is DirectTuneResult.NotFound -> TuneOsd.Message(num.toString(), tuneNotFound)
            is DirectTuneResult.Ambiguous -> TuneOsd.Message(num.toString(), multipleChannels)
            is DirectTuneResult.Failed -> TuneOsd.Message(num.toString(), tuneFailed)
            is DirectTuneResult.Cancelled -> null
            null -> null
        }
        if (tuneOsd != null) tuneOsdTick++
    }
    // Result-feedback expiry, keyed on tuneOsdTick so a new entry invalidates the old timer. A tuned
    // channel holds the OSD until the new stream is actually on screen (the lookup returns the moment
    // playback is KICKED OFF, not when it starts) and then DIRECT_TUNE_FEEDBACK_MS longer.
    LaunchedEffect(tuneOsdTick) {
        when (val osd = tuneOsd) {
            is TuneOsd.Tuned -> {
                if (osd.info.restarted) {
                    withTimeoutOrNull(DIRECT_TUNE_PLAYBACK_WAIT_MS) {
                        // Two phases: the outgoing stream can still report playing for a beat (Stalker/mpv
                        // resolve their URL asynchronously), so wait for the teardown before the start.
                        snapshotFlow { isPlaying && !buffering && error == null }.first { !it }
                        snapshotFlow { (isPlaying && !buffering) || error != null }.first { it }
                    }
                }
                delay(DIRECT_TUNE_FEEDBACK_MS)
                tuneOsd = null
            }
            is TuneOsd.Message -> { delay(DIRECT_TUNE_FEEDBACK_MS); tuneOsd = null }
            is TuneOsd.Entry, null -> Unit
        }
    }
    // Cancellation triggers (CH+/-, D-pad, overlay open, HUD dialog open).
    LaunchedEffect(inert) { if (inert) cancelDirectTune() }
    LaunchedEffect(dialog) { if (dialog != HudDialog.NONE) cancelDirectTune() }
    // Channel-key cleanup: narrow to pending entry state only. Do not clear timed result feedback
    // from a successful tune that changed the playing channel.
    LaunchedEffect(directTuneContextKey) {
        if (digitBuffer.isNotEmpty() || submissionRequest != null) {
            digitBuffer = ""
            submissionRequest = null
            heldDigitKeys.clear()
            submissionTick++
            // Abandoned digits have no timer of their own — drop the card with the entry it belonged to.
            if (tuneOsd is TuneOsd.Entry) tuneOsd = null
        }
    }
    // Back cancels digit entry before it hides/exits controls.
    BackHandler(enabled = digitsActive) { digitBuffer = ""; tuneOsd = null }

    // Only for the "report this stream" button, whose readout is now gathered off the main thread.
    val hudScope = androidx.compose.runtime.rememberCoroutineScope()

    LaunchedEffect(forceShow) { if (forceShow) controlsVisible = true }
    LaunchedEffect(controlsVisible, player) { if (controlsVisible) player.refreshStreamChips() }
    DisposableEffect(showInfo, player) {
        if (showInfo) player.refreshStreamChips()
        player.setBitrateTrackingEnabled(showInfo)
        onDispose { player.setBitrateTrackingEnabled(false) }
    }
    LaunchedEffect(controlsVisible, wakeTick, forceShow, inert, nightPhone) {
        // Don't auto-hide under an overlay — hiding is what triggers the catch-all focus grab below.
        // Phone portrait shows controls and options together, so it gets longer to read/scroll them;
        // touching the options card also wakes this timer. TV timing is unchanged.
        if (controlsVisible && !forceShow && !inert) { delay(if (nightPhone) 8000 else 4500); controlsVisible = false }
    }
    // Keyed on the button only while the controls are hidden: with them up, the button appearing or going
    // must not move focus — it would pull a scrub on the timeline back to Play.
    val skipPillTakesFocus = showSkipPill && !controlsVisible
    LaunchedEffect(controlsVisible, error, dialog, inert, showNextCard, skipPillTakesFocus) {
        // Never steal focus while a dialog is open (its rows own it) or while a shell overlay is up
        // (inert — the overlay owns the D-pad); when either closes this re-runs and hands focus back.
        if (dialog != HudDialog.NONE || inert) return@LaunchedEffect
        // The next-episode countdown card owns focus while it's up so Play now / Cancel are reachable.
        if (showNextCard) { runCatching { nextFocus.requestFocus() }; return@LaunchedEffect }
        if (controlsVisible) {
            val toSeek = focusSeekOnShow
            focusSeekOnShow = false
            when {
                error != null -> runCatching { retryFocus.requestFocus() }
                // Falls back to Play when no timeline is drawn after all (no duration yet, say).
                toSeek -> runCatching { seekFocus.requestFocus() }.onFailure { runCatching { playFocus.requestFocus() } }
                else -> runCatching { playFocus.requestFocus() }
            }
        // With the controls hidden the skip button takes focus, so OK skips; the controls keep theirs.
        } else if (skipPillTakesFocus) {
            runCatching { skipFocus.requestFocus() }.onFailure { runCatching { catchFocus.requestFocus() } }
        } else runCatching { catchFocus.requestFocus() }
    }

    // The player sits over opaque video (never a glass surface — see Glass.kt), so its HUD buttons
    // stay flat regardless of glass mode: opt out of the DIALOGS default explicitly.
    val remoteShortcuts = LocalRemoteShortcuts.current
    var shortcutKeyCode by remember { mutableIntStateOf(android.view.KeyEvent.KEYCODE_UNKNOWN) }
    var shortcutPressedAt by remember { mutableLongStateOf(0L) }
    val okPress = remember { PlayerOkPressTracker() }
    val dispatchPlayerShortcut: (RemoteShortcutAction) -> Unit = { action ->
        when (action) {
            RemoteShortcutAction.OPEN_SUBTITLE_CONTROLS -> { controlsVisible = true; dialog = HudDialog.SUBS }
            RemoteShortcutAction.OPEN_AUDIO_CONTROLS -> { controlsVisible = true; dialog = HudDialog.AUDIO }
            RemoteShortcutAction.OPEN_ASPECT_CONTROLS -> { controlsVisible = true; dialog = HudDialog.ZOOM }
            RemoteShortcutAction.TOGGLE_PLAYBACK_INFO -> showInfo = !showInfo
            else -> remoteShortcuts.dispatch(action)
        }
    }
    Box(
        modifier = modifier.fillMaxSize()
            .onPreviewKeyEvent { e ->
            // The 3-second "Next episode" notice at the end credits: any key stays on the credits.
            if (showNextNotice && !inert && dialog == HudDialog.NONE) {
                if (e.type == KeyEventType.KeyDown) { autoNextDismissed = true; player.cancelAutoNext() }
                return@onPreviewKeyEvent true
            }
            // ---- Direct-tune digit capture (before the existing KeyDown guard) ----
            // Number keys are consumed globally here, HUD visible or not: on a TV remote a digit press
            // during live playback can only mean "tune to this channel", and swallowing both KeyDown and
            // KeyUp keeps a half-typed number from leaking into whatever else is focused underneath.
            // onTuneToNumber is null outside fullscreen live (see OwnTVShell), so nothing else is affected.
            if (onTuneToNumber != null && !inert && dialog == HudDialog.NONE) {
                val digit = keyToDigit(e.key)
                if (digit != null) {
                    if (e.type == KeyEventType.KeyUp) {
                        heldDigitKeys.remove(e.key)
                        return@onPreviewKeyEvent true
                    }
                    if (e.type == KeyEventType.KeyDown) {
                        if (lookupInFlight || !heldDigitKeys.add(e.key)) {
                            return@onPreviewKeyEvent true
                        }
                        val enteredDigits = digitBuffer + digit
                        tuneOsd = TuneOsd.Entry(enteredDigits)
                        tuneOsdTick++
                        if (enteredDigits.length == MAX_DIRECT_TUNE_DIGITS) {
                            digitBuffer = ""
                            submissionRequest = enteredDigits.toIntOrNull()
                            submissionTick++
                        } else {
                            digitBuffer = enteredDigits
                        }
                        return@onPreviewKeyEvent true
                    }
                }
                // Enter/Center/NumpadEnter: submit immediately while digits are pending.
                if (e.type == KeyEventType.KeyDown && !lookupInFlight && digitsActive &&
                    (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter)
                ) {
                    val num = digitBuffer.toIntOrNull()
                    digitBuffer = ""
                    if (num != null) { submissionRequest = num; submissionTick++ }
                    return@onPreviewKeyEvent true
                }
            }
            // A dedicated TV channel key belongs to the channel player for the whole session. Handle it
            // before configurable browse shortcuts so an OSD button, an engine handoff, or a paging binding
            // cannot temporarily claim it. KeyUp is swallowed too, keeping the complete press inside the HUD.
            if (canZap && (e.key == Key.ChannelUp || e.key == Key.ChannelDown)) {
                if (e.type == KeyEventType.KeyDown) {
                    zap(zapDirection(up = e.key == Key.ChannelUp, remoteOptions))
                }
                return@onPreviewKeyEvent true
            }
            // Configured player shortcuts run inside this original, stable preview handler. Direct
            // tune above has first priority, so number keys keep changing live channels fullscreen.
            if (remoteShortcuts.enabled && !inert && dialog == HudDialog.NONE && !digitsActive) {
                val keyCode = e.nativeKeyEvent.keyCode
                val keyBindings = remoteShortcuts.bindings.filter {
                    it.keyCode == keyCode &&
                        it.action != RemoteShortcutAction.PAGE_TOWARD_FIRST &&
                        it.action != RemoteShortcutAction.PAGE_TOWARD_LAST &&
                        it.action != RemoteShortcutAction.JUMP_TO_FIRST &&
                        it.action != RemoteShortcutAction.JUMP_TO_LAST
                }
                if (keyBindings.isNotEmpty()) {
                    when (e.type) {
                        KeyEventType.KeyDown -> {
                            if (shortcutKeyCode != keyCode) {
                                shortcutKeyCode = keyCode
                                shortcutPressedAt = e.nativeKeyEvent.eventTime
                            }
                            return@onPreviewKeyEvent true
                        }
                        KeyEventType.KeyUp -> if (shortcutKeyCode == keyCode) {
                            val heldLong = e.nativeKeyEvent.eventTime - shortcutPressedAt >= PLAYER_SHORTCUT_LONG_PRESS_MS
                            val binding = if (heldLong) {
                                keyBindings.firstOrNull { it.press == RemoteShortcutPress.LONG }
                                    ?: keyBindings.firstOrNull { it.press == RemoteShortcutPress.SHORT }
                            } else {
                                keyBindings.firstOrNull { it.press == RemoteShortcutPress.SHORT }
                            }
                            shortcutKeyCode = android.view.KeyEvent.KEYCODE_UNKNOWN
                            binding?.let { dispatchPlayerShortcut(it.action) }
                            return@onPreviewKeyEvent true
                        }
                    }
                }
            }
            // Player buttons: OK with the controls hidden. No plan (the default) leaves OK to the code below.
            if (isPlayerOkKey(e.key) && e.type != KeyEventType.Unknown) {
                val okPlan = if (controlsVisible || showNextCard || showSkipPill || inert || dialog != HudDialog.NONE || digitsActive || onToastOk != null) null
                    else playerOkPlan(remoteOptions, PlayerOkTargets(channelList = onOpenChannelList != null, guide = isLive, programmeInfo = isLive))
                val ok = okPress.onKey(e.type == KeyEventType.KeyDown, e.nativeKeyEvent.repeatCount, e.nativeKeyEvent.eventTime, okPlan)
                if (ok is PlayerOkResult.Fire) when (ok.outcome) {
                    PlayerOkOutcome.SHOW_CONTROLS -> controlsVisible = true
                    PlayerOkOutcome.CHANNEL_LIST -> onOpenChannelList?.invoke()
                    PlayerOkOutcome.GUIDE -> dispatchPlayerShortcut(RemoteShortcutAction.OPEN_GUIDE)
                    PlayerOkOutcome.PROGRAMME_INFO -> channelFlash++
                }
                if (ok != PlayerOkResult.Pass) return@onPreviewKeyEvent true
            }
            // ---- Existing key handling (unchanged, but skip for digit KeyUp already consumed above) ----
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                // Channel surfing: media prev/next always zap alongside the dedicated CH keys handled
                // above. D-pad Up/Down zap ONLY on live streams while the HUD is hidden (when it's visible,
                // Up/Down navigate the controls) —
                // this is the only way to change channels on remotes without CH keys (e.g. Fire TV).
                //
                // Direction is channel-number order, not list-position order: "up" (CH+, D-pad Up) is
                // the NEXT channel — further down an ascending list, delta +1 — matching the
                // de facto TV convention (Live Channels, YouTube TV, Pluto TV). CH and D-pad keys move together:
                // Swap channel up/down flips both (see zapDirection), never the media keys. Wrapping is
                // intended: CH-/Down from the first channel lands on the last, and vice versa.
                canZap && e.key == Key.MediaNext -> { zap(1); true }
                canZap && e.key == Key.MediaPrevious -> { zap(-1); true }
                //
                // Player buttons can give D-pad Up/Down another job instead: Down shows the controls and
                // Up opens the recently watched channels (the controls when there is no such list), or
                // nothing at all. The CH keys above zap whatever the choice.
                !controlsVisible && isLive && (e.key == Key.DirectionUp || e.key == Key.DirectionDown) -> {
                    val up = e.key == Key.DirectionUp
                    when (remoteOptions.dpadUpDown) {
                        PlayerDpadUpDownAction.ZAP -> { if (canZap) zap(zapDirection(up, remoteOptions)); canZap }
                        PlayerDpadUpDownAction.CONTROLS_AND_HISTORY -> {
                            if (up && onOpenHistoryList != null) onOpenHistoryList() else controlsVisible = true
                            true
                        }
                        PlayerDpadUpDownAction.DISABLED -> true
                    }
                }
                // Left/Right with the controls hidden: reveal them on the timeline and take the first
                // step, so the jump is seen and holding the key goes on scrubbing the bar itself. Physical
                // keys, like the bars: left is back in time in every locale. A film always does this; a
                // live channel only with its archive and the setting on — otherwise the lists below.
                // Decided in the bottom bar's own order: a channel with an archive draws the live timeline
                // even while rewound (when the engine is playing a file and calls it not live), so that
                // is what the keys scrub; only without one does a film's seek bar apply.
                !controlsVisible && error == null && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight) &&
                    (if (onScrubLive != null) liveLeftRightRewinds else !isLive && duration > 0L) -> {
                    val back = e.key == Key.DirectionLeft
                    if (onScrubLive != null) {
                        onScrubLive(if (back) LIVE_SCRUB_STEP_SEC else -LIVE_SCRUB_STEP_SEC)
                    } else {
                        val step = player.seekStepMs.value
                        player.seekBy(if (back) -step else step)
                    }
                    focusSeekOnShow = true
                    controlsVisible = true
                    true
                }
                // The category list lives at logical Start; history lives at logical End.
                onOpenChannelList != null && !controlsVisible &&
                    e.key.horizontalDirection(layoutDirection) == HorizontalDirection.START -> { onOpenChannelList(); true }
                onOpenHistoryList != null && !controlsVisible &&
                    e.key.horizontalDirection(layoutDirection) == HorizontalDirection.END -> { onOpenHistoryList(); true }
                onToastOk != null && !controlsVisible &&
                    (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter) -> { onToastOk(); true }
                controlsVisible -> { wakeTick++; false }
                else -> false
            }
        },
    ) {
        if (!controlsVisible && !showNextCard) {
            Box(
                Modifier.fillMaxSize().focusRequester(catchFocus).focusable()
                    .onKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key != Key.Back) { controlsVisible = true; true } else false },
            )
        }

        // Phone touch layer: sits under the controls, so buttons drawn later win their own taps
        // and a tap anywhere else toggles the controls. Without it the HUD could only be revealed
        // by a remote key, which a phone does not have — video with no way in or out.
        if (nightPhone && !inert && dialog == HudDialog.NONE && error == null && !showNextCard) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTapGestures { controlsVisible = !controlsVisible; wakeTick++ }
                },
            )
        }

        // Stream technical info — drawn over everything (and kept up even when the controls auto-hide), so
        // you can read live bitrate/buffer while watching. Toggled from the bottom bar's info button.
        if (showInfo) {
            // Sits clear of the taller unified top strip (logo + guide) rather than under a title row.
            StreamInfoOverlay(player, modifier = Modifier.align(Alignment.TopEnd).padding(top = 112.dp, end = 20.dp))
        }

        // Top-left OSD stack: the channel card (briefly on a zap, or the freshly tuned channel) plus the
        // direct-tune card, which pushes down under it. Drawn outside the controls-visible block so both
        // zapping and digit entry stay visible with the HUD hidden. With the controls up the unified top
        // strip already names the channel, so only a direct tune — whose card names the channel the stream
        // is still switching to — draws here.
        val tuned = (tuneOsd as? TuneOsd.Tuned)?.info
        Column(
            modifier = Modifier.align(Alignment.TopStart)
                .padding(start = 28.dp, top = if (controlsVisible) 92.dp else 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isLive && (tuned != null || (showFlash && !controlsVisible))) {
                // A fresh tune drives the card from the lookup result, not player metadata: the Stalker and
                // mpv paths publish their metadata after an async resolve, which would show the old channel.
                val named = tuned ?: zapChannel
                if (named != null) {
                    ChannelOsdCard(title = named.name, subtitle = named.number?.let { stringResource(R.string.player_channel_number, it) }, logoUrl = named.logoUrl, guide = zapGuide)
                } else {
                    ChannelCard(player, guide = zapGuide)
                }
            }
            when (val osd = tuneOsd) {
                is TuneOsd.Entry -> ChannelNumberCard(osd.digits)
                is TuneOsd.Message -> ChannelNumberCard(osd.digits, error = osd.text)
                is TuneOsd.Tuned, null -> Unit
            }
        }

        // The REC badge, and it is deliberately OUTSIDE `if (controlsVisible)`.
        //
        // The shell hides the status pill during fullscreen playback, so without this a recording
        // running behind the picture would be completely invisible — which is the one thing that
        // must not happen. It is drawn whenever anything is recording, HUD up or down, and it is not
        // focusable and not interactive: stopping a recording is the Recordings screen's job, and a
        // stop button one stray D-pad press from the middle of a programme is not a kindness.
        RecordingBadge(modifier = Modifier.align(Alignment.TopEnd))

        // "Report this stream", shared by the TV dock and the phone options row: same readout,
        // same confirmation flash, whichever bar the user pressed it from.
        val reportDuration = duration.takeIf { it > 0 }?.let { formatTime(it) }
        val reportSavedMessage = stringResource(R.string.player_report_saved)
        val onReportClick: () -> Unit = {
            val meta = player.currentMeta.value
            val reportPosition = tv.own.owntv.ui.components.formatTimestamp(reportResources, position.value)
            hudScope.launch {
                val snapshot = buildString {
                    appendLine(player.streamInfo().joinToString("\n") { (k, v) -> "  $k: $v" })
                    appendLine("  position: $reportPosition${reportDuration?.let { " / $it" }.orEmpty()}")
                }
                PlaybackErrorLog.report(
                    context = reportContext,
                    engine = engineChip ?: "?",
                    live = isLive,
                    title = meta.title,
                    snapshot = snapshot,
                )
            }
            engineMsg = reportSavedMessage
            engineFlash++
        }
        if (controlsVisible && nightPhone && error == null) {
            PhonePlayerControls(
                player = player, isPlaying = isPlaying, isLive = isLive, nav = nav,
                duration = duration, volume = volume, audioCount = audioCount, subCount = subCount,
                zoomMode = zoomMode, speedLabel = formatSpeed(speed),
                onBack = onBack, onChannelUp = onChannelUp, onChannelDown = onChannelDown,
                onOpenChannelList = onOpenChannelList, onOpenHistoryList = onOpenHistoryList,
                favorite = favorite, onToggleFavorite = onToggleFavorite,
                onOpenDialog = { dialog = it }, onPip = onPip, onAudioMode = onAudioMode,
                onMultiview = onMultiview, onRecordThis = onRecordThis, recordingThis = recordingThis,
                hasSources = sources != null || vodSources != null,
                compatMode = compatMode, onToggleCompatMode = toggleCompat,
                vodOnExo = vodOnExo, onToggleVodEngine = toggleVod,
                onInfo = { showInfo = !showInfo }, infoOn = showInfo, onReport = onReportClick,
                onPreviousChannel = onPreviousChannel,
                onOtherChannels = onOtherChannels, otherChannelsCount = otherChannelsCount,
                onOpenJumpBack = if (onJumpBack != null || onOpenArchive != null) { { hudScope.launch { if (onOpenArchive?.invoke() != true) dialog = HudDialog.JUMP_BACK } } } else null,
                jumpBackIsArchive = catchupOpensArchive,
                onRewindLive = onRewindLive, onForwardLive = onForwardLive,
                onGoToLive = onGoToLive, onScrubLive = onScrubLive, timeshiftOffset = timeshiftOffset,
                onWake = { wakeTick++ },
            )
        } else if (controlsVisible) {
            // Scrims: a FLAT semi-transparent panel behind the controls, feathered to transparent only at
            // the inner edge. A pure gradient faded out exactly where the chips and the Now/Next text sit,
            // so those washed out on bright scenes; a hard-edged band would instead draw a visible seam
            // across the picture. The colour stops give the panel first, then the feather.
            Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(210.dp)
                .gradientWash(
                    vertical = true,
                    0.0f to hudShade(0.72f),
                    0.5f to hudShade(0.68f),
                    1.0f to Color.Transparent,
                ))
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(260.dp)
                .gradientWash(
                    vertical = true,
                    0.0f to Color.Transparent,
                    0.45f to hudShade(0.68f),
                    1.0f to hudShade(0.78f),
                ))

            // The active engine (MPV/EXO) leads the mini chips so users can always tell which player is on.
            // One unified strip: back · logo · chips-over-channel-name · Now/Next guide. The channel name
            // used to be drawn twice (here and in a floating card below), with the guide stranded on the
            // right edge — that space belongs to the history list now.
            TopBar(
                player, isLive, listOfNotNull(engineChip) + streamChips.ifEmpty { listOfNotNull(videoRes) }, duration, onBack,
                modifier = Modifier.align(Alignment.TopStart),
                below = matchLine,
                trailing = if (error == null) liveEpgCard else null,
                // Hidden behind an error overlay along with the rest of the chrome: a clock ticking
                // over a failure message just draws the eye to the wrong thing.
                centre = if (error == null) {
                    { PlayerClock(watchingMs = watchingWallMs?.invoke()) }
                } else null,
            )

            // Hide the transport (play/seek/prev/next) and bottom bar while an error is up — the error
            // overlay owns the screen with its own Retry, so the play/rewind/forward must not show behind it.
            if (error == null) {
                CenterControls(player, nav, isPlaying, isLive, onRewindLive, onForwardLive, timeshiftOffset, playFocus, modifier = Modifier.align(Alignment.Center))

                BottomBar(
                    seekFocus = seekFocus,
                    seekUpFocus = if (showSkipPill) skipFocus else null,
                    player = player, isLive = isLive, position = { position.value }, duration = duration,
                    volume = volume, audioCount = audioCount, subCount = subCount, zoomMode = zoomMode,
                    speedLabel = formatSpeed(speed),
                    onScrubLive = onScrubLive, timeshiftOffset = timeshiftOffset, onGoToLive = onGoToLive,
                    liveProgrammes = liveProgrammes,
                    liveGaps = liveGaps,
                    onOpenJumpBack = if (onJumpBack != null || onOpenArchive != null) { { hudScope.launch { if (onOpenArchive?.invoke() != true) dialog = HudDialog.JUMP_BACK } } } else null,
                    jumpBackIsArchive = catchupOpensArchive,
                    onPreviousChannel = onPreviousChannel,
                    onOtherChannels = onOtherChannels, otherChannelsCount = otherChannelsCount,
                    hasSources = sources != null || vodSources != null,
                    compatMode = compatMode, onToggleCompatMode = toggleCompat,
                    vodOnExo = vodOnExo, onToggleVodEngine = toggleVod,
                    onInfo = { showInfo = !showInfo }, infoOn = showInfo,
                    onReport = onReportClick,
                    favorite = favorite, onToggleFavorite = onToggleFavorite,
                    onOpenDialog = { dialog = it }, onPip = onPip, onAudioMode = onAudioMode,
                    onMultiview = onMultiview, onRecordThis = onRecordThis, recordingThis = recordingThis, onBack = onBack,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }
        }

        // Next-episode countdown card (VOD queue only) — surfaces the automatic advance with Play now /
        // Cancel. Shown independently of the main controls so it appears even after they auto-hide.
        if (showNextCard) {
            NextEpisodeCard(
                seconds = { ((msToAdvance() + 999L) / 1000L).toInt().coerceIn(0, 30) },
                title = nextUpTitle ?: "",
                playFocus = nextFocus,
                onPlayNow = { autoNextDismissed = true; player.next() },
                onCancel = { autoNextDismissed = true; player.cancelAutoNext() },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = if (nightPhone) 260.dp else 120.dp),
                atCredits = upNext.coreAdvances,
            )
        }
        if (showNextNotice) {
            NextEpisodeNotice(
                title = nextUpTitle ?: "",
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = if (nightPhone) 260.dp else 120.dp),
            )
        }
        // The skip button sits where the next-episode card does, which never shows at the same time.
        activeSkip?.let { a ->
            if (showSkipPill) {
                SkipPill(
                    action = a.action,
                    focus = skipFocus,
                    onSkip = { skip.skip() },
                    // With the controls hidden the button holds focus; any key but OK and Back still
                    // brings the controls up, as it would without the button.
                    // Clear of the controls' dock, which reaches higher than the next-episode card's spot.
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = if (nightPhone) 260.dp else SKIP_PILL_BOTTOM)
                        .onKeyEvent { e ->
                            if (!controlsVisible && e.type == KeyEventType.KeyDown && e.key != Key.Back && !isPlayerOkKey(e.key)) {
                                controlsVisible = true
                                true
                            } else false
                        },
                )
            }
        }

        // Engine-switch confirmation toast (bottom-center, semi-transparent) — shown briefly after the
        // user flips the engine via the HUD's MPV/EXO toggle.
        engineMsg?.let { msg ->
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 104.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    msg,
                    style = tv.own.owntv.ui.theme.stageText(25, 600),
                    color = hudInk,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(hudShade(0.55f))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // Status overlay (always shown).
        when {
            error != null -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.player_playback_error), style = tv.own.owntv.ui.theme.stageText(40, 600), color = Color.White)
                Spacer(Modifier.height(8.dp))
                error?.let {
                    Text(it.displayText(), style = tv.own.owntv.ui.theme.stageText(25, 400), color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center)
                }
                // Structured technical detail so a user can report the real cause without adb/logcat:
                // plain reason → media spec (codec • resolution • decoder) → raw engine/codec line.
                errorInfo?.let { info ->
                    info.reason?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it.displayText(), style = tv.own.owntv.ui.theme.stageText(25, 400), color = Color.White.copy(alpha = 0.92f), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(0.8f))
                    }
                    info.spec?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it.displayText(), style = tv.own.owntv.ui.theme.stageText(22, 700), color = Color.White.copy(alpha = 0.55f), textAlign = TextAlign.Center)
                    }
                    info.raw?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.player_raw_error, it), style = tv.own.owntv.ui.theme.stageText(22, 400), color = Color.White.copy(alpha = 0.6f), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(0.8f))
                    }
                }
                // While a recording is what took the picture away, this screen has TWO buttons
                // instead of a lone Retry, because Retry alone cannot work: the provider's only
                // stream is busy and trying again just fails again.
                //
                // The default protects the recording — a live programme is gone forever, a rewatch
                // is not — and the user can overrule it in one press. The parenthetical on the first
                // button is the whole point: nobody should stop a recording without being told.
                val recordingConflict = rememberRecordingConflict(error)
                Spacer(Modifier.height(18.dp))
                if (recordingConflict != null) {
                    Text(
                        stringResource(R.string.player_recording_conflict),
                        style = tv.own.owntv.ui.theme.stageText(25, 400),
                        color = Color.White.copy(alpha = 0.92f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(0.8f),
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        tv.own.owntv.ui.stage.StageButton(
                            stringResource(R.string.player_keep_watching_stop_recording),
                            onClick = { recordingConflict.stopAndRetry() },
                            modifier = Modifier.focusRequester(retryFocus),
                            icon = OwnTVIcon.PLAY,
                            tinted = true,
                        )
                        tv.own.owntv.ui.stage.StageButton(
                            stringResource(R.string.settings_close),
                            onClick = onBack,
                        )
                    }
                } else {
                    tv.own.owntv.ui.stage.StageButton(stringResource(R.string.common_retry), onClick = { player.retry() }, modifier = Modifier.focusRequester(retryFocus), icon = OwnTVIcon.PLAY, tinted = true)
                }
            }
            // A provider wait looks like loading, because that is what it is: the channel is queued behind
            // the panel's own countdown and the engine re-asks by itself. The line under the spinner says
            // why nothing is happening yet, so nobody reaches for Retry (or thinks the channel is dead).
            buffering -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                OwnTVSpinner(sizeDp = 56)
                // Which source this attempt is on (Dublado / Reserva | …), when the title has
                // reserves: automatic failover changes it under the same spinner, and without
                // the line a source walk looks like one endless load. Same audio-only label
                // the Sources list shows; nothing technical, no URL.
                vodSources?.let { sources ->
                    val options = sources.options()
                    val current = options.getOrNull(sources.playingIndex())
                    if (options.size > 1 && current != null) {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            tv.own.owntv.features.shell.components.vodSourceLabel(current),
                            style = tv.own.owntv.ui.theme.stageText(25, 400),
                            color = Color.White.copy(alpha = 0.85f),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(0.7f),
                        )
                    }
                }
                val stalledSince = stalledSinceMs
                if (providerBackOff == null && stalledSince != null) {
                    val showNotice by produceState(false, stalledSince) {
                        delay(RECONNECT_NOTICE_AFTER_MS - (android.os.SystemClock.elapsedRealtime() - stalledSince))
                        value = true
                    }
                    if (showNotice) {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            stringResource(R.string.player_reconnecting),
                            style = tv.own.owntv.ui.theme.stageText(25, 400),
                            color = Color.White.copy(alpha = 0.85f),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(0.7f),
                        )
                    }
                }
                providerBackOff?.let { wait ->
                    Spacer(Modifier.height(14.dp))
                    Text(
                        stringResource(
                            R.string.player_provider_retry_after,
                            wait.httpCode,
                            wait.message ?: stringResource(R.string.player_provider_busy),
                            wait.secondsLeft,
                        ),
                        style = tv.own.owntv.ui.theme.stageText(25, 400),
                        color = Color.White.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(0.7f),
                    )
                }
            }
        }
    }

    when (dialog) {
        // Track lists are SNAPSHOT once when the dialog opens (re-polled only while still empty —
        // heavy HDR/DTS streams report their tracks late). Reading player.xxxTracks() directly in
        // composition handed the dialog a fresh list on every HUD recomposition, endlessly rebuilding
        // the rows and losing/yanking D-pad focus.
        //
        // The re-poll is BOUNDED: a stream that genuinely has no such track (most radio channels have
        // no subtitles) would otherwise wake the CPU every 300 ms for as long as the menu stays open.
        // Tracks that arrive later than TRACK_POLL_TRIES × 300 ms have never been observed.
        HudDialog.AUDIO -> {
            var audioTracks by remember { mutableStateOf(player.audioTracks()) }
            LaunchedEffect(Unit) {
                repeat(TRACK_POLL_TRIES) {
                    if (audioTracks.isNotEmpty()) return@LaunchedEffect
                    delay(TRACK_POLL_MS)
                    audioTracks = player.audioTracks()
                }
            }
            TrackDialog(
                stringResource(R.string.player_audio_track), audioTracks,
                onSelect = { player.selectAudio(it.mpvId); dialog = HudDialog.NONE }, onOff = null,
                onDismiss = { dialog = HudDialog.NONE },
                // A/V-sync nudge wherever the engine can actually shift audio: mpv, VOD *and* live (a live
                // stream can arrive with the provider's own drift baked in), on mpv and ExoPlayer alike.
                audioDelayMs = if (player.audioDelayAvailable()) audioDelayMs else null,
                onAdjustAudioDelay = if (player.audioDelayAvailable()) ({ d -> player.adjustAudioDelay(d) }) else null,
                audioDelayRemembered = audioDelayRemembered,
                onToggleRememberAudioDelay = if (player.audioDelayAvailable()) ({ player.toggleRememberAudioDelay() }) else null,
            )
        }
        HudDialog.SUBS -> {
            var subTracks by remember { mutableStateOf(player.textTracks()) }
            LaunchedEffect(Unit) {
                repeat(TRACK_POLL_TRIES) {
                    if (subTracks.isNotEmpty()) return@LaunchedEffect
                    delay(TRACK_POLL_MS)
                    subTracks = player.textTracks()
                }
            }
            val subDelay by player.subDelayMs.collectAsStateWithLifecycle()
            TrackDialog(
                stringResource(R.string.player_subtitles), subTracks,
                onSelect = { player.selectSubtitle(it.mpvId); dialog = HudDialog.NONE },
                onOff = { player.disableSubtitles(); dialog = HudDialog.NONE },
                onDismiss = { dialog = HudDialog.NONE },
                onSearchSubtitles = onSearchSubtitles?.let { open -> { dialog = HudDialog.NONE; open() } },
                onSelectLocalSubtitle = onSelectLocalSubtitle?.let { open -> { dialog = HudDialog.NONE; open() } },
                onFindSubtitleInFolder = onFindSubtitleInFolder?.let { open -> { dialog = HudDialog.NONE; open() } },
                // Subtitle timing: only when adjustment applies to the ACTIVE subtitle on the
                // current engine (any mpv text sub; external side-loads on ExoPlayer).
                subDelayMs = subDelay,
                onAdjustSubDelay = if (player.subtitleTimingAvailable()) player::adjustSubtitleDelay else null,
                onResetSubDelay = player::resetSubtitleDelay,
            )
        }
        HudDialog.SPEED -> SpeedDialog(current = speed, onSelect = { player.setSpeed(it); dialog = HudDialog.NONE }, onDismiss = { dialog = HudDialog.NONE })
        HudDialog.ZOOM -> ZoomDialog(current = zoomMode, onSelect = { player.setZoomModeByUser(it); dialog = HudDialog.NONE }, onDismiss = { dialog = HudDialog.NONE })
        HudDialog.QUALITY -> {
            // Snapshot as it opens, like the track lists above: a live list would rebuild the rows.
            val heights = remember { player.videoQualities.value }
            val pick by player.videoQualityPick.collectAsStateWithLifecycle()
            QualityDialog(heights, pick, onSelect = { player.selectVideoQuality(it); dialog = HudDialog.NONE }, onDismiss = { dialog = HudDialog.NONE })
        }
        HudDialog.VOLUME -> VolumeDialog(player, onDismiss = { dialog = HudDialog.NONE })
        HudDialog.SOURCES -> when {
            sources != null -> SourcesDialog(sources, onDismiss = { dialog = HudDialog.NONE })
            vodSources != null -> VodSourcesDialog(vodSources, onDismiss = { dialog = HudDialog.NONE })
            else -> dialog = HudDialog.NONE
        }
        HudDialog.SLEEP_TIMER -> SleepTimerDialog(
            timer = org.koin.compose.koinInject(),
            programmeEndMs = remember { sleepProgrammeEndMs?.invoke() },
            onDismiss = { dialog = HudDialog.NONE },
        )
        // "Go back to…". The options are read here, as the list opens, so the clock times shown are
        // relative to the moment the user asked rather than to when the HUD was first composed.
        HudDialog.JUMP_BACK -> {
            val options = remember { jumpBackOptions?.invoke().orEmpty() }
            val windowSec = remember { jumpBackWindowSec?.invoke() ?: 0 }
            // The list waits for the guide's answer (bounded in core), so the first focus lands on the
            // "Start of …" row when there is one instead of moving there after the user has started to scroll.
            val programmeStart by produceState<Lookup?>(null) {
                value = Lookup(jumpBackProgrammeStart?.invoke())
            }
            val start = programmeStart?.start
            when {
                programmeStart == null -> Unit // still waiting for the guide
                options.isEmpty() && start == null -> dialog = HudDialog.NONE
                else -> tv.own.owntv.features.live.CatchupJumpDialog(
                    title = stringResource(R.string.content_catchup_jump),
                    offsetsSec = options,
                    windowSec = windowSec,
                    programmeStart = start,
                    onPick = { dialog = HudDialog.NONE; onJumpBack?.invoke(it) },
                    onDismiss = { dialog = HudDialog.NONE },
                )
            }
        }
        HudDialog.NONE -> Unit
    }
}

/**
 * Estilo celular portrait controls: one tap on the video shows transport AND options together
 * (channel list, favourite, picture, audio, subtitles, then quality/source/speed/sleep/record/PiP
 * and every other tool the TV dock has), another tap hides them. Every option reuses the TV
 * callbacks and dialogs — nothing here is a phone-only reimplementation, and an option the TV
 * would hide (no sources, record switched off, a single quality) is hidden here for the same
 * reason. Dark cards and blue chips, matching the other Estilo celular screens.
 */
@Composable
private fun PhonePlayerControls(
    player: PlaybackEngine,
    isPlaying: Boolean,
    isLive: Boolean,
    nav: NavState,
    duration: Long,
    volume: Int,
    audioCount: Int,
    subCount: Int,
    zoomMode: ZoomMode,
    speedLabel: String,
    onBack: () -> Unit,
    onChannelUp: (() -> Unit)?,
    onChannelDown: (() -> Unit)?,
    onOpenChannelList: (() -> Unit)?,
    onOpenHistoryList: (() -> Unit)?,
    favorite: Boolean,
    onToggleFavorite: (() -> Unit)?,
    onOpenDialog: (HudDialog) -> Unit,
    onPip: (() -> Unit)?,
    onAudioMode: (() -> Unit)?,
    onMultiview: (() -> Unit)?,
    onRecordThis: (() -> Unit)?,
    recordingThis: Boolean,
    hasSources: Boolean,
    compatMode: Boolean?,
    onToggleCompatMode: (() -> Unit)?,
    vodOnExo: Boolean?,
    onToggleVodEngine: (() -> Unit)?,
    onInfo: () -> Unit,
    infoOn: Boolean,
    onReport: () -> Unit,
    onPreviousChannel: (() -> Unit)?,
    onOtherChannels: (() -> Unit)?,
    otherChannelsCount: Int,
    onOpenJumpBack: (() -> Unit)?,
    jumpBackIsArchive: Boolean,
    onRewindLive: (() -> Unit)?,
    onForwardLive: (() -> Unit)?,
    onGoToLive: (() -> Unit)?,
    onScrubLive: ((Int) -> Unit)?,
    timeshiftOffset: () -> Int?,
    onWake: () -> Unit,
) {
    val meta by player.currentMeta.collectAsStateWithLifecycle()
    val seekStep by player.seekStepMs.collectAsStateWithLifecycle()
    val qualities by player.videoQualities.collectAsStateWithLifecycle()
    val qualityPick by player.videoQualityPick.collectAsStateWithLifecycle()
    val sleepLeft = org.koin.compose.koinInject<SleepTimer>().remainingMs.collectAsStateWithLifecycle()
    val sleepRunning by remember { derivedStateOf { sleepLeft.value != null } }
    val context = LocalContext.current
    val activity = context as? android.app.Activity
    // Leaving the player after a rotate must not leave the browse UI locked sideways.
    DisposableEffect(activity) {
        onDispose {
            if (activity?.requestedOrientation == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
        Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PhoneCircle(R.drawable.ic_night_back, 48, stringResource(R.string.night_phone_player_back), onWake = onWake) { onBack() }
            Text(
                meta.title?.takeIf { it.isNotBlank() }.orEmpty(),
                color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp,
                modifier = Modifier.padding(horizontal = 12.dp).weight(1f),
                maxLines = 1,
            )
            PhoneCircle(R.drawable.ic_night_rotate, 48, stringResource(R.string.night_phone_player_rotate), onWake = onWake) {
                activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
        // Transport: previous/play/next, with archive rewind/forward beside them on a catch-up
        // channel (the TV centre controls' arrangement, sized for thumbs).
        val timeshifting = timeshiftOffset() != null
        Row(
            Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (onRewindLive != null) 14.dp else 28.dp),
        ) {
            if (onRewindLive != null) {
                PhoneCircle(R.drawable.ic_night_rewind, 48, stringResource(R.string.player_skip_back), onWake = onWake) { onRewindLive() }
            }
            val prev: () -> Unit = when {
                isLive && onChannelUp != null -> onChannelUp
                nav.hasPrev -> ({ player.previous() })
                else -> ({ player.seekBy(-seekStep) })
            }
            val next: () -> Unit = when {
                isLive && onChannelDown != null -> onChannelDown
                nav.hasNext -> ({ player.next() })
                else -> ({ player.seekBy(seekStep) })
            }
            PhoneCircle(R.drawable.ic_night_prev, 56, stringResource(R.string.night_phone_player_previous), onWake = onWake) { prev() }
            PhoneCircle(
                if (isPlaying) R.drawable.ic_night_pause else R.drawable.ic_night_play, 76,
                stringResource(if (isPlaying) R.string.night_phone_player_pause else R.string.night_phone_player_play),
                primary = true, onWake = onWake,
            ) { player.togglePlayPause() }
            PhoneCircle(R.drawable.ic_night_next, 56, stringResource(R.string.night_phone_player_next), onWake = onWake) { next() }
            if (onRewindLive != null && timeshifting && onForwardLive != null) {
                PhoneCircle(R.drawable.ic_night_forward, 48, stringResource(R.string.player_skip_forward), onWake = onWake) { onForwardLive() }
            }
        }
        // Options card: timeline, the everyday row, then every remaining TV tool. Touches on the
        // card wake the auto-hide timer and never fall through to the tap-to-hide layer.
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(12.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF0A1424).copy(alpha = 0.94f))
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(20.dp))
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Press) onWake()
                        }
                    }
                }
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            PhoneTimelineSection(player, isLive, duration, onScrubLive, timeshiftOffset, onWake)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onGoToLive != null && onScrubLive != null && (timeshiftOffset() ?: 0) > 1) {
                    PhoneToolChip(R.drawable.ic_night_play, stringResource(R.string.player_go_live), active = true, activeColor = Color(0xFFDC3232), onWake = onWake) { onGoToLive() }
                }
                if (onOpenChannelList != null) {
                    PhoneToolChip(R.drawable.ic_night_list, stringResource(R.string.night_phone_player_channels), onWake = onWake) { onOpenChannelList() }
                }
                if (onToggleFavorite != null) {
                    PhoneToolChip(R.drawable.ic_night_heart, stringResource(R.string.night_phone_player_favorite), active = favorite, onWake = onWake) { onToggleFavorite() }
                }
                // Picture: a tap steps to the next mode (its name shows under the label), a long
                // press opens the whole list — the TV button's exact behaviour.
                PhoneToolChip(
                    R.drawable.ic_night_image, stringResource(R.string.player_tool_aspect),
                    value = stringResource(zoomMode.labelRes), active = zoomMode != ZoomMode.FIT,
                    onWake = onWake,
                    onLongClick = { onOpenDialog(HudDialog.ZOOM) },
                ) { player.setZoomModeByUser(ZoomMode.entries[(zoomMode.ordinal + 1) % ZoomMode.entries.size]) }
                PhoneToolChip(
                    R.drawable.ic_night_audio, stringResource(R.string.player_tool_audio),
                    badge = audioCount.takeIf { it > 1 }, onWake = onWake,
                ) { onOpenDialog(HudDialog.AUDIO) }
                PhoneToolChip(
                    R.drawable.ic_night_subtitle, stringResource(R.string.player_tool_subtitles),
                    badge = subCount.takeIf { it > 0 }, onWake = onWake,
                ) { onOpenDialog(HudDialog.SUBS) }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (qualities.isNotEmpty()) {
                    PhoneToolChip(R.drawable.ic_night_quality, stringResource(R.string.player_tool_quality), active = qualityPick != null, onWake = onWake) { onOpenDialog(HudDialog.QUALITY) }
                }
                if (hasSources) {
                    PhoneToolChip(R.drawable.ic_night_source, stringResource(R.string.player_tool_sources), onWake = onWake) { onOpenDialog(HudDialog.SOURCES) }
                }
                PhoneToolChip(
                    R.drawable.ic_night_speed, stringResource(R.string.player_tool_speed),
                    value = speedLabel, active = speedLabel != stringResource(R.string.player_speed_normal_short),
                    onWake = onWake,
                ) { onOpenDialog(HudDialog.SPEED) }
                PhoneToolChip(R.drawable.ic_night_sleep, stringResource(R.string.player_sleep_timer), active = sleepRunning, onWake = onWake) { onOpenDialog(HudDialog.SLEEP_TIMER) }
                if (onRecordThis != null) {
                    PhoneToolChip(
                        R.drawable.ic_night_record,
                        stringResource(if (recordingThis) R.string.recording_stop else R.string.recording_record),
                        active = recordingThis, activeColor = Color(0xFFEF4444), onWake = onWake,
                    ) { onRecordThis() }
                }
                if (onPip != null) {
                    PhoneToolChip(R.drawable.ic_night_pip, stringResource(R.string.player_tool_mini), onWake = onWake) { onPip() }
                }
                PhoneToolChip(
                    R.drawable.ic_night_volume, stringResource(R.string.player_tool_volume),
                    value = stringResource(R.string.player_percent, volume), onWake = onWake,
                ) { onOpenDialog(HudDialog.VOLUME) }
                if (onToggleCompatMode != null) {
                    PhoneToolChip(
                        R.drawable.ic_night_engine, stringResource(R.string.player_tool_engine),
                        value = stringResource(if (compatMode == true) R.string.player_engine_mpv else R.string.player_engine_exo),
                        active = compatMode == true, onWake = onWake,
                    ) { onToggleCompatMode() }
                }
                if (onToggleVodEngine != null) {
                    PhoneToolChip(
                        R.drawable.ic_night_engine, stringResource(R.string.player_tool_engine),
                        value = stringResource(if (vodOnExo == true) R.string.player_engine_exo else R.string.player_engine_mpv),
                        active = vodOnExo == true, onWake = onWake,
                    ) { onToggleVodEngine() }
                }
                if (onAudioMode != null) {
                    PhoneToolChip(R.drawable.ic_night_headphones, stringResource(R.string.player_tool_audio_only), onWake = onWake) { onAudioMode() }
                }
                if (onMultiview != null) {
                    PhoneToolChip(R.drawable.ic_night_multiview, stringResource(R.string.multiview_button), onWake = onWake) { onMultiview() }
                }
                if (onOpenJumpBack != null) {
                    PhoneToolChip(
                        R.drawable.ic_night_catchup,
                        stringResource(if (jumpBackIsArchive) R.string.content_channel_archive else R.string.player_tool_catchup),
                        onWake = onWake,
                    ) { onOpenJumpBack() }
                }
                if (onPreviousChannel != null) {
                    PhoneToolChip(R.drawable.ic_night_history, stringResource(R.string.player_previous_channel), onWake = onWake) { onPreviousChannel() }
                }
                if (onOtherChannels != null) {
                    PhoneToolChip(R.drawable.ic_night_tv, stringResource(R.string.sports_other_channels_count, otherChannelsCount), onWake = onWake) { onOtherChannels() }
                }
                if (onOpenHistoryList != null) {
                    PhoneToolChip(R.drawable.ic_night_clock, stringResource(R.string.content_category_recently_watched), onWake = onWake) { onOpenHistoryList() }
                }
                PhoneToolChip(R.drawable.ic_night_info, stringResource(R.string.player_tool_info), active = infoOn, onWake = onWake) { onInfo() }
                if (infoOn) {
                    PhoneToolChip(R.drawable.ic_night_report, stringResource(R.string.player_tool_report), onWake = onWake) { onReport() }
                }
            }
        }
    }
}

/** Round transport/top button in the Estilo celular palette, with an ic_night_* glyph. */
@Composable
private fun PhoneCircle(iconRes: Int, size: Int, label: String, primary: Boolean = false, onWake: () -> Unit, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .background(if (primary) Color.White else Color(0xFF14263F).copy(alpha = 0.88f))
            .clickable { onWake(); onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(iconRes), null,
            Modifier.size((size * 0.44f).dp),
            colorFilter = ColorFilter.tint(if (primary) Color(0xFF08111F) else Color.White),
        )
    }
}

/** One option in the phone card: glyph, short label, current value when there is one. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhoneToolChip(
    iconRes: Int,
    label: String,
    value: String? = null,
    active: Boolean = false,
    activeColor: Color = Color(0xFF38BDF8),
    badge: Int? = null,
    onWake: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val ink = if (active) Color(0xFF08111F) else Color.White
    Column(
        Modifier.width(72.dp).clip(RoundedCornerShape(14.dp))
            .background(if (active) activeColor else Color(0xFF14263F))
            .combinedClickable(
                onClick = { onWake(); onClick() },
                onLongClick = onLongClick?.let { hold -> { onWake(); hold() } },
            )
            .padding(horizontal = 6.dp, vertical = 9.dp)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Image(painterResource(iconRes), null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(ink))
            if (badge != null) {
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-6).dp)
                        .clip(CircleShape).background(Color(0xFF38BDF8)).padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(badge.toString(), color = Color(0xFF08111F), fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(label, color = ink, fontSize = 11.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        if (value != null) {
            Text(
                value,
                color = if (active) ink.copy(alpha = 0.75f) else Color(0xFF9FB3C8),
                fontSize = 10.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * The card's timeline, mirroring the TV dock's band A: a scrubbable live bar on a catch-up
 * channel, a seek bar on a film, the live badge alone otherwise. Touch version — tap or drag —
 * because the TV bars only answer the D-pad. Position is collected here so the ticking clock
 * redraws this section, not the whole card.
 */
@Composable
private fun PhoneTimelineSection(
    player: PlaybackEngine,
    isLive: Boolean,
    duration: Long,
    onScrubLive: ((Int) -> Unit)?,
    timeshiftOffset: () -> Int?,
    onWake: () -> Unit,
) {
    val muted = Color(0xFF9FB3C8)
    when {
        onScrubLive != null -> {
            val offset = timeshiftOffset() ?: 0
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    PhoneSeekBar(fraction = offsetFrac(offset), label = stringResource(R.string.night_phone_player_seek)) { frac ->
                        onWake(); onScrubLive(phoneLiveScrubDeltaSec(frac, offset))
                    }
                }
                Spacer(Modifier.width(10.dp))
                LiveStateBadge(offset)
            }
            Spacer(Modifier.height(10.dp))
        }
        !isLive && duration > 0 -> {
            val positionMs by player.position.collectAsStateWithLifecycle()
            PhoneSeekBar(
                fraction = (positionMs.toFloat() / duration).coerceIn(0f, 1f),
                label = stringResource(R.string.night_phone_player_seek),
            ) { frac ->
                onWake(); player.seekBy(phoneSeekTargetMs(frac, duration) - positionMs)
            }
            Row(Modifier.fillMaxWidth()) {
                Text(formatTime(positionMs), color = muted, fontSize = 12.sp, maxLines = 1)
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(R.string.player_time_remaining, formatTime((duration - positionMs).coerceAtLeast(0))),
                    color = muted, fontSize = 12.sp, maxLines = 1,
                )
            }
            Spacer(Modifier.height(8.dp))
        }
        isLive -> {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { LiveStateBadge(timeshiftOffset()) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Tap-or-drag bar: [fraction] is where the thumb sits; a release reports the new fraction. */
@Composable
private fun PhoneSeekBar(fraction: Float, label: String, onSeekFraction: (Float) -> Unit) {
    val accent = Color(0xFF38BDF8)
    var preview by remember { mutableStateOf<Float?>(null) }
    val shown = preview ?: fraction
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(28.dp).semantics { contentDescription = label },
        contentAlignment = Alignment.CenterStart,
    ) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val barWidth = maxWidth
        Box(
            Modifier.fillMaxSize()
                .pointerInput(widthPx) {
                    detectTapGestures { offset -> onSeekFraction((offset.x / widthPx).coerceIn(0f, 1f)) }
                }
                .pointerInput(widthPx) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset -> preview = (offset.x / widthPx).coerceIn(0f, 1f) },
                        onDragEnd = { preview?.let(onSeekFraction); preview = null },
                        onDragCancel = { preview = null },
                    ) { change, _ ->
                        preview = (change.position.x / widthPx).coerceIn(0f, 1f)
                        change.consume()
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.25f))) {
                Box(Modifier.fillMaxWidth(shown).height(5.dp).clip(RoundedCornerShape(50)).background(accent))
            }
            Box(
                Modifier.align(Alignment.CenterStart).offset(x = barWidth * shown - 7.dp)
                    .size(14.dp).clip(CircleShape).background(accent),
            )
        }
    }
}

/** Where a tap/drag at [fraction] of the seek bar lands, in ms. Pure, for unit tests. */
internal fun phoneSeekTargetMs(fraction: Float, durationMs: Long): Long =
    if (durationMs <= 0L) 0L else (fraction.coerceIn(0f, 1f) * durationMs).toLong()

/**
 * The live scrub a tap/drag at [fraction] of the timeline asks for, as the delta
 * [PlayerHud]'s onScrubLive expects (+sec = further back, −sec = toward live). Pure.
 */
internal fun phoneLiveScrubDeltaSec(fraction: Float, currentOffsetSec: Int, windowSec: Int = LIVE_WINDOW_SEC): Int {
    val targetOffsetSec = ((1f - fraction.coerceIn(0f, 1f)) * windowSec).roundToInt()
    return targetOffsetSec - currentOffsetSec
}
