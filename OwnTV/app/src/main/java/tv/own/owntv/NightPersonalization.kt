package tv.own.owntv

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import tv.own.owntv.core.database.dao.resolveExistingProfileId

/** Night TV default channel list, maintained by Red on GitHub. */
internal const val NIGHT_DEFAULT_LIST_URL = "https://irpra.link/JZBPuG3"

internal val NightCyan = Color(0xFF22D3EE)
internal val NightPanel = Color(0xD90F192A)
internal val NightMuted = Color(0xFF94A3B8)

/**
 * Night TV personalization: launcher layout, background (source, scope,
 * darkening, blur), start behaviour, RAM and quality/stability profiles.
 * Used both in the launcher dialog and in player Settings, so the user can
 * always reach it from either surface. Every change saves immediately and
 * writes the background through to the player when the scope includes it.
 */
@Composable
fun NightPersonalizationPanel(
    modifier: Modifier = Modifier,
    onStateChanged: (NightPrefs.State) -> Unit = {},
    compact: Boolean = false,
) {
    val context = LocalContext.current
    var state by remember { mutableStateOf(NightPrefs.read(context)) }
    var defaultListOn by remember { mutableStateOf(false) }
    var autoValidateOn by remember {
        mutableStateOf(
            context.getSharedPreferences("night_launcher", android.content.Context.MODE_PRIVATE)
                .getBoolean("night_auto_validate", true)
        )
    }
    var quarantineOn by remember {
        mutableStateOf(
            context.getSharedPreferences("night_launcher", android.content.Context.MODE_PRIVATE)
                .getBoolean("night_quarantine_enabled", true)
        )
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        defaultListOn = runCatching {
            val settings = GlobalContext.get().get<tv.own.owntv.core.settings.SettingsRepository>()
            val profileDao = GlobalContext.get().get<tv.own.owntv.core.database.dao.ProfileDao>()
            val pid = profileDao.resolveExistingProfileId(settings.activeProfileId.first())
            val sources = GlobalContext.get().get<tv.own.owntv.core.repository.SourceRepository>()
            pid != null && sources.observeSources(pid).first().any { it.url == NIGHT_DEFAULT_LIST_URL }
        }.getOrDefault(false)
    }
    val scope = rememberCoroutineScope()

    fun update(next: NightPrefs.State, syncBackground: Boolean = true) {
        state = next
        NightPrefs.save(context, next)
        onStateChanged(next)
        if (syncBackground) {
            scope.launch(Dispatchers.IO) {
                runCatching { NightPrefs.syncBackgroundToPlayer(context, next) }
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val path = withContext(Dispatchers.IO) { NightPrefs.ingestCustomBackground(context, uri) }
                if (path != null) {
                    update(state.copy(backgroundMode = NightPrefs.BackgroundMode.CUSTOM, customBackgroundPath = path))
                } else {
                    Toast.makeText(context, R.string.night_unavailable, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(if (compact) 16.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 18.dp),
    ) {
        Text(
            stringResource(R.string.night_personalization_title),
            color = Color.White, fontSize = if (compact) 22.sp else 26.sp, fontWeight = FontWeight.Bold,
        )

        ToggleRow(
            compact = compact,
            title = stringResource(R.string.night_default_list),
            on = defaultListOn,
            onToggle = { on ->
                defaultListOn = on
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        val settings = GlobalContext.get().get<tv.own.owntv.core.settings.SettingsRepository>()
                        val profileDao = GlobalContext.get().get<tv.own.owntv.core.database.dao.ProfileDao>()
                        val pid = profileDao.resolveExistingProfileId(settings.activeProfileId.first())
                            ?: profileDao.getAllOnce().firstOrNull()?.id
                            ?: profileDao.insert(tv.own.owntv.core.database.entity.ProfileEntity(name = "Night TV", avatarColor = 0xFF2563EB.toInt()))
                        context.getSharedPreferences("night_launcher", android.content.Context.MODE_PRIVATE)
                            .edit().putString("night_default_list_choice", if (on) "on" else "off").apply()
                        if (on && profileDao.resolveExistingProfileId(settings.activeProfileId.first()) == null) {
                            settings.setActiveProfile(pid)
                        }
                        val sources = GlobalContext.get().get<tv.own.owntv.core.repository.SourceRepository>()
                        val existing = sources.observeSources(pid).first()
                            .firstOrNull { it.url == NIGHT_DEFAULT_LIST_URL }
                        if (on && existing == null) {
                            val importer = GlobalContext.get().get<tv.own.owntv.core.setup.SourceImporter>()
                            importer.useProfile(pid)
                            importer.m3u(
                                name = "Night TV Canais",
                                url = NIGHT_DEFAULT_LIST_URL,
                                live = tv.own.owntv.core.sync.SyncScopeChoice.Now,
                                movies = tv.own.owntv.core.sync.SyncScopeChoice.Off,
                                series = tv.own.owntv.core.sync.SyncScopeChoice.Off,
                            )
                        } else if (!on && existing != null) {
                            sources.deleteSource(existing)
                        }
                    }
                }
            },
        )

        if (compact) {
            LayoutCards(
                selected = state.layout,
                onPick = { update(state.copy(layout = it), syncBackground = false) },
            )
        } else {
            OptionGroup(
                compact = compact,
                title = stringResource(R.string.night_layout),
                options = listOf(
                    NightPrefs.Layout.FOCUS_IPTV to stringResource(R.string.night_layout_focus),
                    NightPrefs.Layout.MINIMAL to stringResource(R.string.night_layout_minimal),
                    NightPrefs.Layout.SIDE_RAIL to stringResource(R.string.night_layout_rail),
                ),
                selected = state.layout,
                onPick = { update(state.copy(layout = it), syncBackground = false) },
            )
        }

        OptionGroup(
            compact = compact,
            title = stringResource(R.string.night_background),
            options = listOf(
                NightPrefs.BackgroundMode.WOLF to stringResource(R.string.night_bg_wolf),
                NightPrefs.BackgroundMode.CUSTOM to stringResource(R.string.night_bg_custom),
                NightPrefs.BackgroundMode.GRADIENT to stringResource(R.string.night_bg_gradient),
                NightPrefs.BackgroundMode.BLACK to stringResource(R.string.night_bg_black),
            ),
            selected = state.backgroundMode,
            onPick = { mode ->
                if (mode == NightPrefs.BackgroundMode.CUSTOM && state.customBackgroundPath.isBlank()) {
                    imagePicker.launch(arrayOf("image/*"))
                } else {
                    update(state.copy(backgroundMode = mode))
                }
            },
        )
        if (compact) {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NightChip(stringResource(R.string.night_bg_choose), selected = false, compact = true) {
                    imagePicker.launch(arrayOf("image/*"))
                }
                NightChip(stringResource(R.string.night_restore_default), selected = false, compact = true) {
                    update(state.copy(backgroundMode = NightPrefs.BackgroundMode.WOLF, dimPercent = 45, blurDp = 0))
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NightChip(stringResource(R.string.night_bg_choose), selected = false) {
                    imagePicker.launch(arrayOf("image/*"))
                }
                NightChip(stringResource(R.string.night_restore_default), selected = false) {
                    update(state.copy(backgroundMode = NightPrefs.BackgroundMode.WOLF, dimPercent = 45, blurDp = 0))
                }
            }
        }

        OptionGroup(
            compact = compact,
            title = stringResource(R.string.night_apply_scope),
            options = listOf(
                NightPrefs.ApplyScope.LAUNCHER_ONLY to stringResource(R.string.night_scope_launcher),
                NightPrefs.ApplyScope.LAUNCHER_AND_HOME to stringResource(R.string.night_scope_home),
                NightPrefs.ApplyScope.EVERYWHERE to stringResource(R.string.night_scope_everywhere),
            ),
            selected = state.applyScope,
            onPick = { update(state.copy(applyScope = it)) },
        )

        StepperRow(
            compact = compact,
            title = stringResource(R.string.night_dim),
            value = "${state.dimPercent}%",
            onMinus = { update(state.copy(dimPercent = (state.dimPercent - 5).coerceAtLeast(0))) },
            onPlus = { update(state.copy(dimPercent = (state.dimPercent + 5).coerceAtMost(85))) },
        )
        StepperRow(
            compact = compact,
            title = stringResource(R.string.night_blur),
            value = "${state.blurDp}",
            onMinus = { update(state.copy(blurDp = (state.blurDp - 2).coerceAtLeast(0))) },
            onPlus = { update(state.copy(blurDp = (state.blurDp + 2).coerceAtMost(24))) },
        )

        ToggleRow(
            compact = compact,
            title = stringResource(R.string.night_start_launcher),
            on = state.startWithLauncher,
            onToggle = { update(state.copy(startWithLauncher = it), syncBackground = false) },
        )
        ToggleRow(
            compact = compact,
            title = stringResource(R.string.night_quarantine),
            on = quarantineOn,
            onToggle = { on ->
                quarantineOn = on
                context.getSharedPreferences("night_launcher", android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean("night_quarantine_enabled", on).apply()
            },
        )
        ToggleRow(
            compact = compact,
            title = stringResource(R.string.night_auto_validate),
            on = autoValidateOn,
            onToggle = { on ->
                autoValidateOn = on
                context.getSharedPreferences("night_launcher", android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean("night_auto_validate", on).apply()
            },
        )
        ToggleRow(
            compact = compact,
            title = stringResource(R.string.night_show_metrics),
            on = state.showMetrics,
            onToggle = { update(state.copy(showMetrics = it), syncBackground = false) },
        )

        OptionGroup(
            compact = compact,
            title = stringResource(R.string.night_ram_profile),
            options = listOf(
                NightPrefs.RamProfile.AUTO to stringResource(R.string.night_profile_auto),
                NightPrefs.RamProfile.LIGHT to stringResource(R.string.night_profile_light),
                NightPrefs.RamProfile.BALANCED to stringResource(R.string.night_profile_balanced),
                NightPrefs.RamProfile.QUALITY to stringResource(R.string.night_profile_quality),
            ),
            selected = state.ramProfile,
            onPick = { update(state.copy(ramProfile = it), syncBackground = false) },
        )

        OptionGroup(
            compact = compact,
            title = stringResource(R.string.night_quality_profile),
            options = listOf(
                NightPrefs.QualityProfile.AUTO to stringResource(R.string.night_profile_auto),
                NightPrefs.QualityProfile.MAX to stringResource(R.string.night_profile_max),
                NightPrefs.QualityProfile.BALANCED to stringResource(R.string.night_profile_balanced),
                NightPrefs.QualityProfile.STABILITY to stringResource(R.string.night_profile_stability),
                NightPrefs.QualityProfile.DATA_SAVER to stringResource(R.string.night_profile_data_saver),
            ),
            selected = state.qualityProfile,
            onPick = { update(state.copy(qualityProfile = it), syncBackground = false) },
        )
        Spacer(Modifier.height(8.dp))
    }
}

/** Portrait layout picker: 2x2 cards, phone style first-class beside the TV layouts. */
@Composable
private fun LayoutCards(selected: NightPrefs.Layout, onPick: (NightPrefs.Layout) -> Unit) {
    val options = listOf(
        Triple(NightPrefs.Layout.PHONE, stringResource(R.string.night_layout_phone), R.drawable.ic_night_phone),
        Triple(NightPrefs.Layout.FOCUS_IPTV, stringResource(R.string.night_layout_focus), R.drawable.ic_night_tv),
        Triple(NightPrefs.Layout.MINIMAL, stringResource(R.string.night_layout_minimal), R.drawable.ic_night_clock),
        Triple(NightPrefs.Layout.SIDE_RAIL, stringResource(R.string.night_layout_rail), R.drawable.ic_night_rail),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.night_layout),
            color = NightCyan, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        )
        options.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (value, label, iconRes) ->
                    val active = value == selected
                    var focused by remember(value) { mutableStateOf(false) }
                    Column(
                        Modifier.weight(1f)
                            .background(if (active) Color(0xFF0E3A4D) else NightPanel, RoundedCornerShape(16.dp))
                            .border(
                                BorderStroke(
                                    if (focused || active) 2.dp else 1.dp,
                                    if (focused || active) NightCyan else Color(0x3338BDF8),
                                ),
                                RoundedCornerShape(16.dp),
                            )
                            .onFocusChanged { focused = it.isFocused }
                            .focusable()
                            .clickable { onPick(value) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Image(
                            painterResource(iconRes), contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            colorFilter = ColorFilter.tint(if (active) NightCyan else Color.White),
                        )
                        Text(
                            label, color = Color.White, fontSize = 14.sp, maxLines = 1, softWrap = false,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                        if (active) {
                            Text(
                                stringResource(R.string.night_in_use),
                                color = NightCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> OptionGroup(
    compact: Boolean = false,
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onPick: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = NightCyan, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        if (compact) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                options.forEach { (value, label) ->
                    NightChip(label, selected = value == selected, compact = true) { onPick(value) }
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(options, key = { it.second }) { (value, label) ->
                    NightChip(label, selected = value == selected) { onPick(value) }
                }
            }
        }
    }
}

@Composable
private fun StepperRow(compact: Boolean = false, title: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    if (compact) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = NightCyan, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NightChip("−", selected = false, compact = true, onClick = onMinus)
                Text(value, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(56.dp))
                NightChip("+", selected = false, compact = true, onClick = onPlus)
            }
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = NightCyan, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(220.dp))
            NightChip("−", selected = false, onClick = onMinus)
            Text(value, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(64.dp))
            NightChip("+", selected = false, onClick = onPlus)
        }
    }
}

@Composable
private fun ToggleRow(compact: Boolean = false, title: String, on: Boolean, onToggle: (Boolean) -> Unit) {
    if (compact) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = NightCyan, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NightChip(stringResource(R.string.night_on), selected = on, compact = true) { onToggle(true) }
                NightChip(stringResource(R.string.night_off), selected = !on, compact = true) { onToggle(false) }
            }
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = NightCyan, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(320.dp))
            NightChip(stringResource(R.string.night_on), selected = on) { onToggle(true) }
            NightChip(stringResource(R.string.night_off), selected = !on) { onToggle(false) }
        }
    }
}

@Composable
internal fun NightChip(label: String, selected: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .background(if (selected) Color(0xFF0E3A4D) else NightPanel, RoundedCornerShape(50))
            .border(
                BorderStroke(if (focused || selected) 2.dp else 1.dp, if (focused || selected) NightCyan else Color(0x3338BDF8)),
                RoundedCornerShape(50),
            )
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 14.dp else 18.dp, vertical = if (compact) 8.dp else 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = if (compact) 1 else Int.MAX_VALUE, softWrap = !compact)
    }
}
