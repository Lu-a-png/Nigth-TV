package tv.own.owntv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import tv.own.owntv.ui.components.OwnTVIcon

/*
 * Phone portrait screens, part 3 (items 6, 7, 8, 11, 12): Settings categories, Playlists,
 * the launcher Ajustes cards, profile/PIN and Recordings/Downloads. Same dark-card/chip
 * style as NightPhoneScreens.kt. Every composable here is only composed behind
 * isNightPhonePortrait() (or the launcher's identical phone-portrait test); TV, landscape
 * and the other layouts never reach them. Data arrives as plain rows built by the existing
 * screens, so every callback is the one the TV screen already used — nothing is re-implemented.
 */

private val P3Bg = Color(0xFF0A1424)
private val P3Card = Color(0xFF14263F)
private val P3CardSoft = Color(0xFF101C30)
private val P3Accent = Color(0xFF38BDF8)
private val P3Amber = Color(0xFFF59E0B)
private val P3Danger = Color(0xFFF87171)
private val P3Muted = Color(0xFF9FB3C8)
private val P3OnAccent = Color(0xFF08111F)

/** PIN dots to draw for [entered] digits: at least the 4-digit minimum, never past the 6-digit cap. */
internal fun nightPhonePinDots(entered: Int): Int = maxOf(4, entered).coerceAtMost(6)

/** A PIN can be sent at 4–6 digits — the same rule the TV PinDialog's OK button uses. */
internal fun nightPhonePinCanSubmit(entered: Int): Boolean = entered in 4..6

/** One tappable action chip (update, edit, delete, …) built by the owning screen. */
internal data class PhoneActionData(
    val label: String,
    val iconRes: Int,
    val danger: Boolean = false,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@Composable
private fun P3Icon(iconRes: Int, tint: Color, size: Int = 22, description: String? = null) {
    Image(
        painterResource(iconRes), description, Modifier.size(size.dp),
        colorFilter = ColorFilter.tint(tint),
    )
}

@Composable
private fun P3Title(
    title: String,
    iconRes: Int,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
    ) {
        if (onBack != null) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f))
                    .clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) { P3Icon(R.drawable.ic_night_back, Color.White, 20, stringResource(R.string.common_back)) }
            Spacer(Modifier.width(10.dp))
        }
        P3Icon(iconRes, P3Accent, 26)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            androidx.tv.material3.Text(
                title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                androidx.tv.material3.Text(
                    subtitle, color = P3Muted, fontSize = 13.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun P3Chip(
    label: String,
    selected: Boolean = false,
    iconRes: Int? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = when {
        selected -> P3Accent
        danger -> P3Danger.copy(alpha = 0.16f)
        else -> Color.White.copy(alpha = 0.12f)
    }
    val fg = when {
        selected -> P3OnAccent
        danger -> P3Danger
        else -> Color.White
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(bg)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 13.dp, vertical = 9.dp),
    ) {
        if (iconRes != null) {
            P3Icon(iconRes, fg, 16)
            Spacer(Modifier.width(6.dp))
        }
        androidx.tv.material3.Text(
            label, color = fg, fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1, softWrap = false,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun P3ActionChips(actions: List<PhoneActionData>) {
    if (actions.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        actions.forEach { action ->
            P3Chip(action.label, action.selected, action.iconRes, action.danger, action.enabled, action.onClick)
        }
    }
}

@Composable
private fun P3Switch(on: Boolean) {
    Box(
        Modifier.width(52.dp).height(30.dp).clip(RoundedCornerShape(999.dp))
            .background(if (on) P3Accent else Color.White.copy(alpha = 0.18f))
            .padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(Color.White))
    }
}

@Composable
private fun P3SearchField(query: String, onQuery: (String) -> Unit, placeholderRes: Int) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.10f))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        P3Icon(R.drawable.ic_night_search, P3Muted, 18)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                androidx.tv.material3.Text(
                    stringResource(placeholderRes), color = P3Muted, fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query, onValueChange = onQuery, singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                cursorBrush = SolidColor(P3Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(28.dp).clip(CircleShape).clickable { onQuery("") },
                contentAlignment = Alignment.Center,
            ) { P3Icon(R.drawable.ic_night_close, P3Muted, 16, stringResource(R.string.common_cancel)) }
        }
    }
}

@Composable
private fun P3Empty(text: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        androidx.tv.material3.Text(text, color = P3Muted, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}

// ---------------------------------------------------------------------------------------------
// Item 6 — Settings: 2×2 category cards, compact title+control rows inside.
// ---------------------------------------------------------------------------------------------

/** One Settings row, resolved by SettingsScreen from its RootRow + RowExtra. */
internal data class PhoneSettingRowData(
    val key: String,
    val icon: OwnTVIcon,
    val title: String,
    val desc: String? = null,
    val heading: String? = null,
    /** Switch state, or null when the row is not a switch. */
    val switchOn: Boolean? = null,
    /** Value text for a choice/opens/action row. */
    val chip: String? = null,
    val chevron: Boolean = false,
    /** Segmented options + selected index; tapping one calls [onStep] with the distance. */
    val segmented: Pair<List<String>, Int>? = null,
    /** Stepper value text; the −/+ buttons call [onStep] with −1/+1. */
    val stepper: String? = null,
    val pinned: Boolean = false,
    val customValue: (@Composable () -> Unit)? = null,
    val onStep: ((Int) -> Unit)? = null,
    val onLongClick: (() -> Unit)? = null,
    val onClick: () -> Unit,
)

/** One Settings category card + its page. [custom] replaces [rows] for the groups whose rows
 *  are another screen's composable (Video player groups, Profile, Watching extras). */
internal data class PhoneSettingGroupData(
    val title: String,
    val summary: String,
    val iconRes: Int,
    val countLabel: String,
    val rows: List<PhoneSettingRowData> = emptyList(),
    val emptyText: String? = null,
    val customTop: (@Composable ColumnScope.() -> Unit)? = null,
    val custom: (@Composable ColumnScope.() -> Unit)? = null,
    /** The custom page brings its own header/sheet (a reused Stage page): no title, no scroll wrapper. */
    val customOwnHeader: Boolean = false,
)

/** One Settings search result. */
internal data class PhoneSearchRowData(
    val group: String,
    val title: String,
    val chip: String?,
    val onClick: () -> Unit,
)

/**
 * Settings in portrait: search on top, the twelve categories as 2-column cards, and inside a
 * category the compact rows (or the group's own existing page in the same scroll). Quick is
 * the first card like every other — a shortcut, never the only home of an option.
 */
@Composable
internal fun NightPhoneSettings(
    groups: List<PhoneSettingGroupData>,
    openGroup: Int?,
    onOpenGroup: (Int?) -> Unit,
    searchQuery: String,
    onSearchQuery: (String) -> Unit,
    searching: Boolean,
    searchRows: List<PhoneSearchRowData>,
    searchHint: String,
    searchEmpty: String,
    onExitSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().background(P3Bg)) {
        // Title + search live outside the when: typing swaps grid for results, and a field
        // that remounts mid-typing loses focus and closes the keyboard after one letter.
        if (searching || openGroup == null) {
            P3Title(
                stringResource(R.string.common_nav_settings), R.drawable.ic_night_gear,
                subtitle = if (searching) null else stringResource(R.string.night_phone_settings_hint),
                onBack = if (searching) onExitSearch else null,
            )
            P3SearchField(searchQuery, onSearchQuery, R.string.night_phone_settings_search)
        }
        when {
            searching -> {
                when {
                    searchQuery.isBlank() -> P3Empty(searchHint)
                    searchRows.isEmpty() -> P3Empty(searchEmpty)
                    else -> LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        items(searchRows, key = { it.group + "|" + it.title }) { row ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(P3Card).clickable { row.onClick() }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    androidx.tv.material3.Text(
                                        row.group, color = P3Muted, fontSize = 12.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    androidx.tv.material3.Text(
                                        row.title, color = Color.White, fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (!row.chip.isNullOrBlank()) {
                                    androidx.tv.material3.Text(
                                        row.chip, color = P3Accent, fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold, maxLines = 1,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                P3Icon(R.drawable.ic_night_chevron, P3Muted, 18)
                            }
                        }
                    }
                }
            }
            openGroup == null -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(groups.indices.toList(), key = { it }) { index ->
                        val group = groups[index]
                        Column(
                            Modifier.fillMaxWidth().heightIn(min = 132.dp)
                                .clip(RoundedCornerShape(18.dp)).background(P3Card)
                                .clickable { onOpenGroup(index) }.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                Modifier.size(44.dp).clip(CircleShape)
                                    .background(P3Accent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center,
                            ) { P3Icon(group.iconRes, P3Accent, 24) }
                            androidx.tv.material3.Text(
                                group.title, color = Color.White, fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold, maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (group.summary.isNotBlank()) {
                                androidx.tv.material3.Text(
                                    group.summary, color = P3Muted, fontSize = 12.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            androidx.tv.material3.Text(
                                group.countLabel, color = P3Accent, fontSize = 12.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1,
                            )
                        }
                    }
                }
            }
            else -> {
                val group = groups.getOrNull(openGroup) ?: groups.first()
                BackHandler { onOpenGroup(null) }
                if (group.customOwnHeader && group.custom != null) {
                    Column(Modifier.weight(1f).fillMaxWidth()) { group.custom.invoke(this) }
                } else {
                P3Title(group.title, group.iconRes, subtitle = group.countLabel, onBack = { onOpenGroup(null) })
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    group.customTop?.invoke(this)
                    when {
                        group.custom != null -> group.custom.invoke(this)
                        group.rows.isEmpty() -> P3Empty(group.emptyText.orEmpty())
                        else -> group.rows.forEach { row ->
                            row.heading?.let { heading ->
                                androidx.tv.material3.Text(
                                    heading.uppercase(), color = P3Muted, fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            PhoneSettingRow(row)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun PhoneSettingRow(row: PhoneSettingRowData) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(P3Card)
            .combinedClickable(onClick = row.onClick, onLongClick = row.onLongClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OwnTVIcon(row.icon, P3Muted, Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.tv.material3.Text(
                        row.title, color = Color.White, fontSize = 15.sp,
                        fontWeight = FontWeight.Bold, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    if (row.pinned) {
                        Spacer(Modifier.width(6.dp))
                        P3Icon(
                            R.drawable.ic_night_star, P3Amber, 14,
                            stringResource(R.string.night_phone_pinned),
                        )
                    }
                }
                if (!row.desc.isNullOrBlank()) {
                    androidx.tv.material3.Text(
                        row.desc, color = P3Muted, fontSize = 12.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            when {
                row.switchOn != null -> P3Switch(row.switchOn)
                row.stepper != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    P3Chip("−", enabled = row.onStep != null) { row.onStep?.invoke(-1) }
                    androidx.tv.material3.Text(
                        row.stepper, color = P3Accent, fontSize = 14.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    P3Chip("+", enabled = row.onStep != null) { row.onStep?.invoke(1) }
                }
                row.segmented == null && row.customValue == null -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!row.chip.isNullOrBlank()) {
                        androidx.tv.material3.Text(
                            row.chip, color = P3Accent, fontSize = 13.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (row.chevron) {
                        Spacer(Modifier.width(4.dp))
                        P3Icon(R.drawable.ic_night_chevron, P3Muted, 18)
                    }
                }
            }
        }
        row.segmented?.let { (options, selected) ->
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                options.forEachIndexed { index, label ->
                    P3Chip(label, selected = index == selected) {
                        if (index != selected) row.onStep?.invoke(index - selected)
                    }
                }
            }
        }
        row.customValue?.invoke()
    }
}

/** Long-press menu of a Settings row: pin/unpin to Quick and reorder inside Quick. */
@Composable
internal fun NightPhonePinMenu(
    title: String,
    pinned: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onPinToggle: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler { onDismiss() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable { onDismiss() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(20.dp))
                .background(P3Card).clickable(enabled = false) {}.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            androidx.tv.material3.Text(
                title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            P3ActionChips(
                listOfNotNull(
                    PhoneActionData(
                        stringResource(
                            if (pinned) R.string.night_phone_unpin_from_quick
                            else R.string.night_phone_pin_to_quick,
                        ),
                        R.drawable.ic_night_star, selected = pinned,
                    ) { onPinToggle(); onDismiss() },
                    if (canMoveUp) PhoneActionData(
                        stringResource(R.string.night_phone_move_up), R.drawable.ic_night_chevron,
                    ) { onMoveUp(); onDismiss() } else null,
                    if (canMoveDown) PhoneActionData(
                        stringResource(R.string.night_phone_move_down), R.drawable.ic_night_chevron,
                    ) { onMoveDown(); onDismiss() } else null,
                    PhoneActionData(stringResource(R.string.common_cancel), R.drawable.ic_night_close) {
                        onDismiss()
                    },
                ),
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Item 7 — Playlists: cards with type/count/last update, actions, and the portrait form.
// ---------------------------------------------------------------------------------------------

/** One playlist (or WebDAV server) card, resolved by ManageSourcesScreen. */
internal data class PhoneSourceCardData(
    val id: Long,
    val name: String,
    /** Type + list-type badge, e.g. "Xtream · Geral". */
    val typeLine: String,
    /** Content counts, expiry, auto-refresh — whatever the TV row's line says. */
    val detailLine: String,
    /** "Synced …", "Never updated", syncing %, deleting… */
    val statusLine: String,
    val isDefault: Boolean,
    val actions: List<PhoneActionData>,
)

/**
 * Playlists in portrait: add on top, one dark card per playlist with its type, counts and
 * last update, and every action the TV panel offers as wrapping chips (update/cancel, edit,
 * info, clean names, make default, sign out, delete). WebDAV servers ride along at the end.
 */
@Composable
internal fun NightPhoneSources(
    sources: List<PhoneSourceCardData>,
    webdav: List<PhoneSourceCardData>,
    emptyText: String,
    onAdd: () -> Unit,
    onAddWebdav: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().background(P3Bg)) {
        P3Title(
            stringResource(R.string.settings_playlists), R.drawable.ic_night_list,
            subtitle = stringResource(R.string.night_phone_sources_hint), onBack = onBack,
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(999.dp)).background(P3Accent)
                    .clickable { onAdd() }.padding(vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    P3Icon(R.drawable.ic_night_plus, P3OnAccent, 18)
                    Spacer(Modifier.width(7.dp))
                    androidx.tv.material3.Text(
                        stringResource(R.string.settings_sources_add), color = P3OnAccent,
                        fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    )
                }
            }
            P3Chip(
                stringResource(R.string.settings_sources_add_webdav),
                iconRes = R.drawable.ic_night_server,
            ) { onAddWebdav() }
        }
        if (sources.isEmpty() && webdav.isEmpty()) {
            P3Empty(emptyText)
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(sources, key = { "src_${it.id}" }) { source -> PhoneSourceCard(source) }
                items(webdav, key = { "dav_${it.id}" }) { server -> PhoneSourceCard(server) }
            }
        }
    }
}

@Composable
private fun PhoneSourceCard(source: PhoneSourceCardData) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(P3Card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(P3Accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) { P3Icon(R.drawable.ic_night_list, P3Accent, 24) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                androidx.tv.material3.Text(
                    source.name, color = Color.White, fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                androidx.tv.material3.Text(
                    source.typeLine, color = P3Accent, fontSize = 13.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (source.isDefault) {
                P3Chip(
                    stringResource(R.string.night_phone_source_active), selected = true,
                    iconRes = R.drawable.ic_night_star,
                ) {}
            }
        }
        if (source.detailLine.isNotBlank()) {
            androidx.tv.material3.Text(
                source.detailLine, color = P3Muted, fontSize = 13.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (source.statusLine.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                P3Icon(R.drawable.ic_night_clock, P3Muted, 15)
                Spacer(Modifier.width(6.dp))
                androidx.tv.material3.Text(
                    source.statusLine, color = P3Muted, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        P3ActionChips(source.actions)
    }
}

/** Add a source, portrait: the same Remote/Manual choice as the TV chooser, as two cards. */
@Composable
internal fun NightPhoneAddSourceChooser(
    onRemote: () -> Unit,
    onManual: () -> Unit,
    onLocalFile: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().background(P3Bg)) {
        P3Title(
            stringResource(R.string.setup_add_source), R.drawable.ic_night_plus,
            subtitle = stringResource(R.string.night_phone_source_add_hint), onBack = onBack,
        )
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PhoneChoiceCard(
                iconRes = R.drawable.ic_night_phone,
                title = stringResource(R.string.setup_from_phone),
                desc = stringResource(R.string.night_phone_source_remote_hint),
                onClick = onRemote,
            )
            PhoneChoiceCard(
                iconRes = R.drawable.ic_night_edit,
                title = stringResource(R.string.settings_add_type_here),
                desc = stringResource(R.string.night_phone_source_manual_hint),
                onClick = onManual,
            )
            PhoneChoiceCard(
                iconRes = R.drawable.ic_night_folder,
                title = stringResource(R.string.setup_local_file),
                desc = stringResource(R.string.night_phone_source_local_hint),
                onClick = onLocalFile,
            )
        }
    }
}

@Composable
private fun PhoneChoiceCard(iconRes: Int, title: String, desc: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(P3Card)
            .clickable { onClick() }.padding(18.dp),
    ) {
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(P3Accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) { P3Icon(iconRes, P3Accent, 28) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            androidx.tv.material3.Text(
                title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            androidx.tv.material3.Text(
                desc, color = P3Muted, fontSize = 13.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        P3Icon(R.drawable.ic_night_chevron, P3Muted, 20)
    }
}

/** One text field of the portrait source form. */
internal data class PhoneFormFieldData(
    val label: String,
    val value: String,
    val onChange: (String) -> Unit,
    val placeholder: String = "",
    val password: Boolean = false,
    val keyboardType: KeyboardType = KeyboardType.Text,
    val error: String? = null,
)

/** One switch row of the portrait source form. */
internal data class PhoneFormToggleData(
    val label: String,
    val desc: String? = null,
    val on: Boolean,
    val onToggle: () -> Unit,
)

/** One "label … value ›" row of the portrait source form (auto-refresh, device preset, …). */
internal data class PhoneFormChoiceData(
    val label: String,
    val desc: String? = null,
    val value: String? = null,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/** One section-scope row (Live/Movies/Series: Now/Later/Off) as wrapping chips. */
internal data class PhoneFormScopeData(
    val label: String,
    val options: List<String>,
    val selected: Int,
    val onSelect: (Int) -> Unit,
)

/**
 * The add/edit playlist form in portrait: type chips that wrap, fields stacked, toggles and
 * scope chips, and the submit button pinned at the bottom so it is never below the fold.
 * All state and callbacks stay in AddSourceScreen; [extra] is the Jellyfin field block,
 * reused as-is inside the same scroll.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NightPhoneSourceForm(
    title: String,
    onBack: () -> Unit,
    kindLabels: List<String>,
    kindSelected: Int,
    onKind: ((Int) -> Unit)?,
    topAction: PhoneActionData? = null,
    fields: List<PhoneFormFieldData> = emptyList(),
    fieldActions: List<PhoneActionData> = emptyList(),
    optionalHeading: String? = null,
    optionalFields: List<PhoneFormFieldData> = emptyList(),
    choices: List<PhoneFormChoiceData> = emptyList(),
    toggles: List<PhoneFormToggleData> = emptyList(),
    scopeHeading: String? = null,
    scopePresetLabels: List<String> = emptyList(),
    scopePresetSelected: Int = -1,
    onScopePreset: ((Int) -> Unit)? = null,
    scopes: List<PhoneFormScopeData> = emptyList(),
    submitLabel: String,
    submitEnabled: Boolean,
    onSubmit: () -> Unit,
    showSubmit: Boolean = true,
    modifier: Modifier = Modifier,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Column(modifier.fillMaxSize().background(P3Bg)) {
        P3Title(title, R.drawable.ic_night_list, onBack = onBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (kindLabels.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    kindLabels.forEachIndexed { index, label ->
                        P3Chip(
                            label, selected = index == kindSelected,
                            enabled = onKind != null,
                        ) { onKind?.invoke(index) }
                    }
                }
            }
            topAction?.let { P3ActionChips(listOf(it)) }
            fields.forEach { PhoneFormField(it) }
            P3ActionChips(fieldActions)
            extra?.invoke(this)
            if (optionalFields.isNotEmpty() || choices.isNotEmpty() || toggles.isNotEmpty()) {
                optionalHeading?.let { PhoneFormHeading(it) }
                optionalFields.forEach { PhoneFormField(it) }
                choices.forEach { PhoneFormChoice(it) }
                toggles.forEach { PhoneFormToggle(it) }
            }
            if (scopes.isNotEmpty()) {
                scopeHeading?.let { PhoneFormHeading(it) }
                if (scopePresetLabels.isNotEmpty() && onScopePreset != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        scopePresetLabels.forEachIndexed { index, label ->
                            P3Chip(label, selected = index == scopePresetSelected) {
                                onScopePreset(index)
                            }
                        }
                    }
                }
                scopes.forEach { scope ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(P3Card).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        androidx.tv.material3.Text(
                            scope.label, color = Color.White, fontSize = 15.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            scope.options.forEachIndexed { index, label ->
                                P3Chip(label, selected = index == scope.selected) {
                                    scope.onSelect(index)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (showSubmit) {
            Column(Modifier.fillMaxWidth().background(P3CardSoft).padding(16.dp)) {
                if (!submitEnabled) {
                    androidx.tv.material3.Text(
                        stringResource(R.string.night_phone_form_required), color = P3Muted,
                        fontSize = 13.sp, modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                        .background(if (submitEnabled) P3Accent else Color.White.copy(alpha = 0.14f))
                        .clickable(enabled = submitEnabled) { onSubmit() }
                        .padding(vertical = 15.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.tv.material3.Text(
                        submitLabel,
                        color = if (submitEnabled) P3OnAccent else P3Muted,
                        fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneFormHeading(text: String) {
    androidx.tv.material3.Text(
        text.uppercase(), color = P3Muted, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.padding(top = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PhoneFormField(field: PhoneFormFieldData) {
    var shown by remember(field.label) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.tv.material3.Text(
                field.label, color = P3Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (field.password && field.value.isNotEmpty()) {
                P3Chip(stringResource(if (shown) R.string.common_hide else R.string.common_show)) {
                    shown = !shown
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(P3Card)
                .padding(horizontal = 14.dp, vertical = 14.dp),
        ) {
            if (field.value.isEmpty()) {
                androidx.tv.material3.Text(
                    field.placeholder, color = P3Muted.copy(alpha = 0.7f), fontSize = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = field.value, onValueChange = field.onChange, singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                cursorBrush = SolidColor(P3Accent),
                visualTransformation = if (field.password && !shown) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (field.password && field.keyboardType == KeyboardType.Text) {
                        KeyboardType.Password
                    } else {
                        field.keyboardType
                    },
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = if (field.password) false else null,
                ),
                keyboardActions = KeyboardActions(onDone = { }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        field.error?.let { error ->
            androidx.tv.material3.Text(error, color = P3Danger, fontSize = 13.sp)
        }
    }
}

@Composable
private fun PhoneFormChoice(choice: PhoneFormChoiceData) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(P3Card)
            .alpha(if (choice.enabled) 1f else 0.45f)
            .clickable(enabled = choice.enabled) { choice.onClick() }
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Column(Modifier.weight(1f)) {
            androidx.tv.material3.Text(
                choice.label, color = Color.White, fontSize = 15.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!choice.desc.isNullOrBlank()) {
                androidx.tv.material3.Text(
                    choice.desc, color = P3Muted, fontSize = 12.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!choice.value.isNullOrBlank()) {
            androidx.tv.material3.Text(
                choice.value, color = P3Accent, fontSize = 13.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(4.dp))
        }
        P3Icon(R.drawable.ic_night_chevron, P3Muted, 18)
    }
}

@Composable
private fun PhoneFormToggle(toggle: PhoneFormToggleData) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(P3Card)
            .clickable { toggle.onToggle() }.padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Column(Modifier.weight(1f)) {
            androidx.tv.material3.Text(
                toggle.label, color = Color.White, fontSize = 15.sp,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (!toggle.desc.isNullOrBlank()) {
                androidx.tv.material3.Text(
                    toggle.desc, color = P3Muted, fontSize = 12.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        P3Switch(toggle.on)
    }
}

// ---------------------------------------------------------------------------------------------
// Item 8 — Launcher Ajustes: Personalizar / DNS / Wi-Fi / Configurações as tappable cards.
// ---------------------------------------------------------------------------------------------

/**
 * The launcher's Ajustes dialog in portrait: 2-column cards with icons instead of plain rows.
 * Same destinations as before, plus Recordings/Downloads (item 12's route into the existing
 * Downloads section, unreachable on the phone until now) and Android settings full-width.
 */
@Composable
internal fun NightPhoneLauncherSettings(
    onPersonalize: () -> Unit,
    onDns: () -> Unit,
    onWifi: () -> Unit,
    onPlayerSettings: () -> Unit,
    onDownloads: () -> Unit,
    onSettings: () -> Unit,
    onSystemSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(P3Bg)
                .verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                P3Icon(R.drawable.ic_night_gear, P3Accent, 24)
                Spacer(Modifier.width(10.dp))
                androidx.tv.material3.Text(
                    stringResource(R.string.night_phone_settings), color = Color.White,
                    fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f)).clickable { onDismiss() },
                    contentAlignment = Alignment.Center,
                ) {
                    P3Icon(
                        R.drawable.ic_night_close, Color.White, 18,
                        stringResource(R.string.common_cancel),
                    )
                }
            }
            val cards = listOf(
                Triple(
                    R.drawable.ic_night_palette, R.string.night_personalize,
                    R.string.night_phone_personalize_hint,
                ) to onPersonalize,
                Triple(
                    R.drawable.ic_night_globe, R.string.night_dns, R.string.night_phone_dns_hint,
                ) to onDns,
                Triple(
                    R.drawable.ic_night_wifi, R.string.night_wifi, R.string.night_phone_wifi_hint,
                ) to onWifi,
                Triple(
                    R.drawable.ic_night_series, R.string.night_phone_player,
                    R.string.night_phone_player_settings_hint,
                ) to onPlayerSettings,
                Triple(
                    R.drawable.ic_night_download, R.string.night_phone_recordings,
                    R.string.night_phone_launcher_downloads_hint,
                ) to onDownloads,
                Triple(
                    R.drawable.ic_night_gear, R.string.common_nav_settings,
                    R.string.night_phone_all_settings_hint,
                ) to onSettings,
            )
            // Six cards, two columns, one fixed height: no ragged rows, no hole at the end.
            // Each card keeps its own icon colour (approved example).
            val cardTints = listOf(
                Color(0xFFF472B6), // Personalizar: palette pink
                Color(0xFF22D3EE), // DNS: globe cyan
                Color(0xFF38BDF8), // Wi-Fi: blue
                Color(0xFFA78BFA), // Player: purple
                Color(0xFF34D399), // Gravações: green
                Color(0xFF9CA3AF), // Configurações: gray
            )
            cards.chunked(2).forEachIndexed { rowIndex, rowCards ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    rowCards.forEachIndexed { colIndex, (card, action) ->
                        val tint = cardTints[rowIndex * 2 + colIndex]
                        Column(
                            Modifier.weight(1f).height(138.dp)
                                .clip(RoundedCornerShape(18.dp)).background(P3Card)
                                .clickable { action() }.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(
                                Modifier.size(42.dp).clip(CircleShape)
                                    .background(tint.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center,
                            ) { P3Icon(card.first, tint, 23) }
                            androidx.tv.material3.Text(
                                stringResource(card.second), color = Color.White, fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            androidx.tv.material3.Text(
                                stringResource(card.third), color = P3Muted, fontSize = 12.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .background(P3Card).clickable { onSystemSettings() }.padding(16.dp),
            ) {
                P3Icon(R.drawable.ic_night_phone, P3Accent, 26)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    androidx.tv.material3.Text(
                        stringResource(R.string.night_system_settings), color = Color.White,
                        fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    androidx.tv.material3.Text(
                        stringResource(R.string.night_phone_system_settings_hint),
                        color = P3Muted, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                P3Icon(R.drawable.ic_night_chevron, P3Muted, 20)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Item 11 — Profile gate + PIN: avatar, name, dots and a big numeric keypad.
// ---------------------------------------------------------------------------------------------

/** One profile tile of the portrait gate; [avatar] is the existing OwnTVAvatar. */
internal data class PhoneProfileData(
    val id: Long,
    val name: String,
    val kids: Boolean,
    val locked: Boolean,
    val avatar: @Composable () -> Unit,
    val onClick: () -> Unit,
)

/** "Who's watching?" in portrait: profile cards in a 3-column grid, add card last. */
@Composable
internal fun NightPhoneProfileGate(
    profiles: List<PhoneProfileData>,
    onAddProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().background(P3Bg)) {
        P3Title(stringResource(R.string.profiles_gate_title), R.drawable.ic_night_user)
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(profiles, key = { it.id }) { profile ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(P3Card)
                        .clickable { profile.onClick() }.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        profile.avatar()
                        if (profile.locked) {
                            Box(
                                Modifier.size(24.dp).clip(CircleShape).background(P3Bg),
                                contentAlignment = Alignment.Center,
                            ) {
                                P3Icon(
                                    R.drawable.ic_night_lock, P3Amber, 14,
                                    stringResource(R.string.night_phone_profile_locked),
                                )
                            }
                        }
                    }
                    androidx.tv.material3.Text(
                        profile.name, color = Color.White, fontSize = 15.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    )
                    if (profile.kids) {
                        androidx.tv.material3.Text(
                            stringResource(R.string.profiles_kids_badge), color = P3Accent,
                            fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                        )
                    }
                }
            }
            item(key = "add_profile") {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(P3CardSoft)
                        .clickable { onAddProfile() }.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        Modifier.size(72.dp).clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.10f)),
                        contentAlignment = Alignment.Center,
                    ) { P3Icon(R.drawable.ic_night_plus, P3Muted, 32) }
                    androidx.tv.material3.Text(
                        stringResource(R.string.profiles_add), color = P3Muted, fontSize = 15.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/**
 * PIN entry in portrait: full opaque screen (nothing protected shows behind it), avatar and
 * name when the door is a profile, dots instead of digits, and a big numeric keypad.
 * Digits live in plain remember — rotating clears them rather than parking a PIN in saved
 * state. OK is enabled at 4–6 digits, exactly like the TV dialog; the caller keeps owning
 * verification, attempt limits and wrong/wait wording through [title]/[subtitle].
 */
@Composable
internal fun NightPhonePin(
    title: String,
    subtitle: String? = null,
    avatar: (@Composable () -> Unit)? = null,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pin by remember { mutableStateOf("") }
    BackHandler { onDismiss() }
    Column(
        modifier.fillMaxSize().background(P3Bg).verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f))
                    .clickable { onDismiss() },
                contentAlignment = Alignment.Center,
            ) { P3Icon(R.drawable.ic_night_back, Color.White, 20, stringResource(R.string.common_back)) }
            Spacer(Modifier.weight(1f))
            P3Icon(R.drawable.ic_night_lock, P3Accent, 24)
        }
        if (avatar != null) avatar()
        androidx.tv.material3.Text(
            title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        androidx.tv.material3.Text(
            subtitle ?: stringResource(R.string.night_phone_pin_hint), color = P3Muted,
            fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            repeat(nightPhonePinDots(pin.length)) { index ->
                Box(
                    Modifier.size(16.dp).clip(CircleShape)
                        .background(if (index < pin.length) P3Accent else Color.White.copy(alpha = 0.18f)),
                )
            }
        }
        val keys = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
        )
        keys.forEach { rowKeys ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                rowKeys.forEach { digit -> PhonePinKey(digit) { if (pin.length < 6) pin += digit } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier.size(76.dp).clip(CircleShape).clickable { onDismiss() },
                contentAlignment = Alignment.Center,
            ) {
                androidx.tv.material3.Text(
                    stringResource(R.string.common_cancel), color = P3Muted, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                )
            }
            PhonePinKey("0") { if (pin.length < 6) pin += "0" }
            Box(
                Modifier.size(76.dp).clip(CircleShape)
                    .alpha(if (pin.isEmpty()) 0.35f else 1f)
                    .clickable(enabled = pin.isNotEmpty()) { pin = pin.dropLast(1) },
                contentAlignment = Alignment.Center,
            ) {
                P3Icon(
                    R.drawable.ic_night_backspace, Color.White, 28,
                    stringResource(R.string.night_phone_pin_delete),
                )
            }
        }
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                .background(
                    if (nightPhonePinCanSubmit(pin.length)) P3Accent
                    else Color.White.copy(alpha = 0.14f),
                )
                .clickable(enabled = nightPhonePinCanSubmit(pin.length)) { onSubmit(pin) }
                .padding(vertical = 15.dp),
            contentAlignment = Alignment.Center,
        ) {
            androidx.tv.material3.Text(
                stringResource(R.string.common_ok),
                color = if (nightPhonePinCanSubmit(pin.length)) P3OnAccent else P3Muted,
                fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
            )
        }
    }
}

@Composable
private fun PhonePinKey(digit: String, onClick: () -> Unit) {
    Box(
        Modifier.size(76.dp).clip(CircleShape).background(P3Card).clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        androidx.tv.material3.Text(
            digit, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Item 12 — Recordings/Downloads: size, date, progress, tap to play, delete when it exists.
// ---------------------------------------------------------------------------------------------

/** One tab chip of the portrait Downloads screen. */
internal data class PhoneTabData(
    val label: String,
    val count: Int,
    val selected: Boolean,
    val onClick: () -> Unit,
)

/** One recording/download card, resolved by DownloadsScreen from the existing ViewModels. */
internal data class PhoneFileItemData(
    val key: String,
    val title: String,
    /** Channel/year/season + size + date, already joined. */
    val line: String,
    val status: String,
    val statusDanger: Boolean = false,
    /** 0–1 while downloading/recording, null when there is nothing to measure. */
    val progress: Float? = null,
    val posterUrl: String? = null,
    val actions: List<PhoneActionData> = emptyList(),
    /** Tap to play; null when the file cannot play (scheduled, missing, still downloading). */
    val onPlay: (() -> Unit)? = null,
)

/**
 * Recordings/Downloads in portrait: Gravações/Filmes/Séries chips, the folder/servers/watch
 * tools as wrapping chips, then grouped cards with size, date and progress. Tapping a ready
 * card plays it; every other action the TV row offers is a chip on the card.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NightPhoneDownloads(
    tabs: List<PhoneTabData>,
    tools: List<PhoneActionData>,
    storageLine: String?,
    warningLine: String?,
    groups: List<Pair<String, List<PhoneFileItemData>>>,
    emptyText: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().background(P3Bg)) {
        P3Title(
            stringResource(R.string.content_downloads_title), R.drawable.ic_night_download,
            subtitle = storageLine ?: stringResource(R.string.night_phone_downloads_hint),
        )
        if (!warningLine.isNullOrBlank()) {
            androidx.tv.material3.Text(
                warningLine, color = P3Amber, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            tabs.forEach { tab ->
                P3Chip("${tab.label} ${tab.count}", selected = tab.selected) { tab.onClick() }
            }
        }
        if (tools.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
                P3ActionChips(tools)
            }
        }
        if (groups.all { it.second.isEmpty() }) {
            P3Empty(emptyText)
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                groups.forEach { (label, items) ->
                    if (items.isNotEmpty()) {
                        item(key = "hdr_$label") {
                            androidx.tv.material3.Text(
                                label.uppercase(), color = P3Muted, fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        items(items, key = { it.key }) { item -> PhoneFileCard(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneFileCard(item: PhoneFileItemData) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(P3Card)
            .then(if (item.onPlay != null) Modifier.clickable { item.onPlay.invoke() } else Modifier)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(56.dp).height(72.dp).clip(RoundedCornerShape(10.dp))
                    .background(P3Bg),
                contentAlignment = Alignment.Center,
            ) {
                if (!item.posterUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.posterUrl, contentDescription = null,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    P3Icon(R.drawable.ic_night_movies, P3Muted, 26)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                androidx.tv.material3.Text(
                    item.title, color = Color.White, fontSize = 15.sp,
                    fontWeight = FontWeight.Bold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.line.isNotBlank()) {
                    androidx.tv.material3.Text(
                        item.line, color = P3Muted, fontSize = 12.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.status.isNotBlank()) {
                    androidx.tv.material3.Text(
                        item.status,
                        color = if (item.statusDanger) P3Danger else P3Accent,
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.onPlay != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(P3Accent),
                    contentAlignment = Alignment.Center,
                ) { P3Icon(R.drawable.ic_night_play, P3OnAccent, 22) }
            }
        }
        item.progress?.let { progress ->
            Box(
                Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.15f)),
            ) {
                Box(
                    Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight()
                        .background(P3Accent),
                )
            }
        }
        P3ActionChips(item.actions)
    }
}
