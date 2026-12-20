package tv.own.owntv

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Night TV's own preferences: launcher layout, background, and the quality/RAM
 * profiles. Kept in the same SharedPreferences file the first Night launcher
 * used ("night_launcher") so favorites and a previously picked wallpaper
 * survive the upgrade. The player-side background itself lives in
 * SettingsRepository (Glass & background); [syncBackgroundToPlayer] writes
 * through to it so both surfaces show the same picture.
 */
object NightPrefs {
    const val EXTRA_OPEN_PLAYER = "night_open_player"
    const val EXTRA_OPEN_SECTION = "night_open_section"

    enum class Layout { FOCUS_IPTV, MINIMAL, SIDE_RAIL, PHONE }
    enum class BackgroundMode { WOLF, CUSTOM, GRADIENT, BLACK }
    enum class ApplyScope { LAUNCHER_ONLY, LAUNCHER_AND_HOME, EVERYWHERE }
    enum class RamProfile { AUTO, LIGHT, BALANCED, QUALITY }
    enum class QualityProfile { AUTO, MAX, BALANCED, STABILITY, DATA_SAVER }

    data class State(
        val startWithLauncher: Boolean = true,
        val layout: Layout = Layout.FOCUS_IPTV,
        val backgroundMode: BackgroundMode = BackgroundMode.WOLF,
        val applyScope: ApplyScope = ApplyScope.LAUNCHER_AND_HOME,
        val dimPercent: Int = 45,
        val blurDp: Int = 0,
        val showMetrics: Boolean = true,
        val ramProfile: RamProfile = RamProfile.AUTO,
        val qualityProfile: QualityProfile = QualityProfile.AUTO,
        val customBackgroundPath: String = "",
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences("night_launcher", Context.MODE_PRIVATE)

    fun read(context: Context): State {
        val p = prefs(context)
        fun <T : Enum<T>> enumOf(key: String, values: Array<T>, fallback: T): T =
            values.firstOrNull { it.name == p.getString(key, null) } ?: fallback
        // Migration: the first launcher stored only a wallpaper URI. If one is
        // set and no mode was ever chosen, that picture is the custom background.
        val legacyWallpaper = p.getString("wallpaper_uri", null).orEmpty()
        val mode = if (p.contains("bg_mode")) {
            enumOf("bg_mode", BackgroundMode.entries.toTypedArray(), BackgroundMode.WOLF)
        } else if (legacyWallpaper.isNotBlank()) {
            BackgroundMode.CUSTOM
        } else {
            BackgroundMode.WOLF
        }
        // Default layout depends on the device: phone style on a phone,
        // Foco IPTV on TV. A stored non-default layout from before the
        // explicit-choice flag existed was a real pick, so it wins; a stored
        // Foco IPTV without the flag may just be the old default being saved
        // along with another setting, so the device default still applies.
        val storedLayout = enumOf("layout", Layout.entries.toTypedArray(), Layout.FOCUS_IPTV)
        val layout = when {
            p.getBoolean("layout_chosen", false) -> storedLayout
            storedLayout != Layout.FOCUS_IPTV -> storedLayout
            isTelevision(context) -> Layout.FOCUS_IPTV
            else -> Layout.PHONE
        }
        return State(
            startWithLauncher = p.getBoolean("start_with_launcher", true),
            layout = layout,
            backgroundMode = mode,
            applyScope = enumOf("apply_scope", ApplyScope.entries.toTypedArray(), ApplyScope.LAUNCHER_AND_HOME),
            dimPercent = p.getInt("bg_dim", 45).coerceIn(0, 85),
            blurDp = p.getInt("bg_blur", 0).coerceIn(0, 24),
            showMetrics = p.getBoolean("show_metrics", true),
            ramProfile = enumOf("ram_profile", RamProfile.entries.toTypedArray(), RamProfile.AUTO),
            qualityProfile = enumOf("quality_profile", QualityProfile.entries.toTypedArray(), QualityProfile.AUTO),
            customBackgroundPath = p.getString("custom_bg_path", "").orEmpty()
                .ifBlank { legacyWallpaper },
        )
    }

    fun save(context: Context, state: State) {
        prefs(context).edit()
            .putBoolean("start_with_launcher", state.startWithLauncher)
            .putString("layout", state.layout.name)
            .putBoolean("layout_chosen", true)
            .putString("bg_mode", state.backgroundMode.name)
            .putString("apply_scope", state.applyScope.name)
            .putInt("bg_dim", state.dimPercent.coerceIn(0, 85))
            .putInt("bg_blur", state.blurDp.coerceIn(0, 24))
            .putBoolean("show_metrics", state.showMetrics)
            .putString("ram_profile", state.ramProfile.name)
            .putString("quality_profile", state.qualityProfile.name)
            .putString("custom_bg_path", state.customBackgroundPath)
            .apply()
    }

    private fun isTelevision(context: Context): Boolean {
        val uiMode = context.getSystemService(android.app.UiModeManager::class.java)
        return uiMode?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            context.packageManager.hasSystemFeature("android.software.leanback")
    }

    fun isInitialized(context: Context): Boolean = prefs(context).contains("bg_mode")

    /**
     * Copies a picked image into app-private storage so the background
     * survives permission expiry, USB removal and source deletion.
     * Returns the stored file path, or null on failure.
     */
    fun ingestCustomBackground(context: Context, uri: Uri): String? = runCatching {
        val dir = File(context.filesDir, "night_backgrounds").apply { mkdirs() }
        val dest = File(dir, "custom_${System.currentTimeMillis()}.jpg")
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        dir.listFiles()?.filter { it != dest }?.forEach { runCatching { it.delete() } }
        dest.absolutePath
    }.getOrNull()

    /** The bundled wolf background as a file, for the player's picture background. */
    fun wolfBackgroundFile(context: Context): File {
        val dir = File(context.filesDir, "night_backgrounds").apply { mkdirs() }
        val dest = File(dir, "night_wolf.jpg")
        if (!dest.exists() || dest.length() == 0L) {
            context.resources.openRawResource(R.drawable.night_background).use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return dest
    }

    /**
     * Writes the chosen background through to the player's Glass & background
     * settings when the scope includes the player. A fresh timestamped copy
     * is used because the player's ingest wipes its backgrounds folder and
     * its settings flow deduplicates identical paths.
     */
    suspend fun syncBackgroundToPlayer(context: Context, state: State) {
        if (state.applyScope == ApplyScope.LAUNCHER_ONLY) return
        val settings = org.koin.core.context.GlobalContext.get()
            .get<tv.own.owntv.core.settings.SettingsRepository>()
        when (state.backgroundMode) {
            BackgroundMode.WOLF, BackgroundMode.CUSTOM -> {
                val source = if (state.backgroundMode == BackgroundMode.WOLF) {
                    wolfBackgroundFile(context)
                } else {
                    File(state.customBackgroundPath).takeIf { it.exists() } ?: wolfBackgroundFile(context)
                }
                val dir = File(context.filesDir, "backgrounds").apply { mkdirs() }
                val dest = File(dir, "background_${System.currentTimeMillis()}.jpg")
                source.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
                settings.setNewBackgroundPicture(dest.absolutePath)
                settings.setBackgroundDim(state.dimPercent)
                settings.setBackgroundBlur((state.blurDp * 100 / 24).coerceIn(0, 100))
            }
            BackgroundMode.GRADIENT ->
                settings.setBackgroundStyle(tv.own.owntv.core.theme.BackgroundStyle.STAGE)
            BackgroundMode.BLACK ->
                settings.setBackgroundStyle(tv.own.owntv.core.theme.BackgroundStyle.PLAIN)
        }
    }
}

/** One-shot navigation requests from the Night launcher into player settings pages. */
object NightNavigation {
    @Volatile var pendingSettingsTab: String? = null
    @Volatile var fromLauncher: Boolean = false
    @Volatile var pendingMovieDetailId: Long? = null
}
