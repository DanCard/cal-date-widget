package ai.dcar.caldatewidget

import android.content.Context
import android.graphics.Color

class PrefsManager(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "ai.dcar.caldatewidget.prefs"
        private const val KEY_PREFIX = "widget_"

        const val DEFAULT_DATE_FORMAT = "EEE d"
        const val DEFAULT_TEXT_COLOR = Color.WHITE
        const val DEFAULT_SHADOW_COLOR = Color.BLACK
        const val DEFAULT_BG_COLOR = Color.TRANSPARENT
        const val DEFAULT_DAILY_AUTO_ADVANCE_CUTOFF_MINUTE_OF_DAY = 18 * 60
        /** Previous default (15:00). Widgets still storing it are moved to the new default once. */
        internal const val LEGACY_DAILY_AUTO_ADVANCE_CUTOFF_MINUTE_OF_DAY = 15 * 60
        internal const val KEY_CUTOFF_DEFAULT_MIGRATED = "migration_auto_advance_cutoff_1800"
        private const val CUTOFF_KEY_SUFFIX = "_daily_auto_advance_cutoff"
        private const val ENABLED_KEY_SUFFIX = "_daily_auto_advance_enabled"
        internal const val KEY_ENABLED_DEFAULT_MIGRATED = "migration_auto_advance_enabled_v1"
        /** New daily widgets start with auto-advance off; users opt in from settings. */
        const val DEFAULT_DAILY_AUTO_ADVANCE_ENABLED = false
        val DEFAULT_DAY_NUMBER_COLOR = Color.parseColor("#FFEB3B") // yellow, matches widget icon
    }

    init {
        migrateLegacyAutoAdvanceCutoff()
        migrateAutoAdvanceEnabledForExistingWidgets()
    }

    /**
     * Auto-advance used to be always on. It now defaults to off for new widgets, but widgets that
     * existed before this setting keep their current behavior: one-time pass writes `enabled = true`
     * for every widget that already has saved settings (identified by its stored cutoff key).
     */
    private fun migrateAutoAdvanceEnabledForExistingWidgets() {
        if (prefs.getBoolean(KEY_ENABLED_DEFAULT_MIGRATED, false)) return
        val editor = prefs.edit()
        for (key in prefs.all.keys) {
            if (key.startsWith(KEY_PREFIX) && key.endsWith(CUTOFF_KEY_SUFFIX)) {
                val enabledKey = key.removeSuffix(CUTOFF_KEY_SUFFIX) + ENABLED_KEY_SUFFIX
                if (!prefs.contains(enabledKey)) editor.putBoolean(enabledKey, true)
            }
        }
        editor.putBoolean(KEY_ENABLED_DEFAULT_MIGRATED, true).apply()
    }

    /**
     * Saving settings writes the cutoff for every widget, so changing the default alone would not
     * reach existing widgets. One-time pass: any widget still storing the old 15:00 default moves to
     * the new default. (Users who deliberately chose exactly 15:00 are moved too — accepted trade-off.)
     */
    private fun migrateLegacyAutoAdvanceCutoff() {
        if (prefs.getBoolean(KEY_CUTOFF_DEFAULT_MIGRATED, false)) return
        val editor = prefs.edit()
        for ((key, value) in prefs.all) {
            if (key.startsWith(KEY_PREFIX) && key.endsWith(CUTOFF_KEY_SUFFIX) &&
                value == LEGACY_DAILY_AUTO_ADVANCE_CUTOFF_MINUTE_OF_DAY
            ) {
                editor.putInt(key, DEFAULT_DAILY_AUTO_ADVANCE_CUTOFF_MINUTE_OF_DAY)
            }
        }
        editor.putBoolean(KEY_CUTOFF_DEFAULT_MIGRATED, true).apply()
    }

    data class WidgetSettings(
        val dateFormat: String = DEFAULT_DATE_FORMAT,
        val textColor: Int = DEFAULT_TEXT_COLOR,
        val shadowColor: Int = DEFAULT_SHADOW_COLOR,
        val bgColor: Int = DEFAULT_BG_COLOR,
        val weekStartDay: Int = 2, // Default Monday
        val startTimeColor: Int = Color.parseColor("#ccccff"),
        val startTimeShadowColor: Int = Color.BLACK,
        val showDeclinedEvents: Boolean = false,
        val showAmPm: Boolean = false,
        val selectedCalendarIds: Set<Long> = emptySet(),
        val dailyAutoAdvanceCutoffMinuteOfDay: Int = DEFAULT_DAILY_AUTO_ADVANCE_CUTOFF_MINUTE_OF_DAY,
        val twoLineModeEnabled: Boolean = false,
        val dayNumberColor: Int = DEFAULT_DAY_NUMBER_COLOR,
        val dailyAutoAdvanceEnabled: Boolean = DEFAULT_DAILY_AUTO_ADVANCE_ENABLED
    )

    fun saveSettings(widgetId: Int, settings: WidgetSettings) {
        prefs.edit().apply {
            putString("${KEY_PREFIX}${widgetId}_format", settings.dateFormat)
            putInt("${KEY_PREFIX}${widgetId}_text_color", settings.textColor)
            putInt("${KEY_PREFIX}${widgetId}_shadow_color", settings.shadowColor)
            putInt("${KEY_PREFIX}${widgetId}_bg_color", settings.bgColor)
            putInt("${KEY_PREFIX}${widgetId}_week_start", settings.weekStartDay)
            putInt("${KEY_PREFIX}${widgetId}_start_time_color", settings.startTimeColor)
            putInt("${KEY_PREFIX}${widgetId}_start_time_shadow", settings.startTimeShadowColor)
            putBoolean("${KEY_PREFIX}${widgetId}_show_declined", settings.showDeclinedEvents)
            putBoolean("${KEY_PREFIX}${widgetId}_show_ampm", settings.showAmPm)
            putStringSet("${KEY_PREFIX}${widgetId}_calendars", settings.selectedCalendarIds.map { it.toString() }.toSet())
            putInt("${KEY_PREFIX}${widgetId}_daily_auto_advance_cutoff", settings.dailyAutoAdvanceCutoffMinuteOfDay)
            putBoolean("${KEY_PREFIX}${widgetId}_two_line_mode", settings.twoLineModeEnabled)
            putInt("${KEY_PREFIX}${widgetId}_day_number_color", settings.dayNumberColor)
            putBoolean("${KEY_PREFIX}${widgetId}$ENABLED_KEY_SUFFIX", settings.dailyAutoAdvanceEnabled)
            apply()
        }
    }

    fun loadSettings(widgetId: Int): WidgetSettings {
        val format = prefs.getString("${KEY_PREFIX}${widgetId}_format", DEFAULT_DATE_FORMAT) ?: DEFAULT_DATE_FORMAT
        val textColor = prefs.getInt("${KEY_PREFIX}${widgetId}_text_color", DEFAULT_TEXT_COLOR)
        val shadowColor = prefs.getInt("${KEY_PREFIX}${widgetId}_shadow_color", DEFAULT_SHADOW_COLOR)
        val bgColor = prefs.getInt("${KEY_PREFIX}${widgetId}_bg_color", DEFAULT_BG_COLOR)
        val weekStart = prefs.getInt("${KEY_PREFIX}${widgetId}_week_start", 2)
        val startTimeColor = prefs.getInt("${KEY_PREFIX}${widgetId}_start_time_color", Color.parseColor("#ccccff"))
        val startTimeShadowColor = prefs.getInt("${KEY_PREFIX}${widgetId}_start_time_shadow", Color.BLACK)
        val showDeclined = prefs.getBoolean("${KEY_PREFIX}${widgetId}_show_declined", false)
        val showAmPm = prefs.getBoolean("${KEY_PREFIX}${widgetId}_show_ampm", false)
        val selectedCalendarIds = prefs.getStringSet("${KEY_PREFIX}${widgetId}_calendars", emptySet())
            ?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()
        val dailyAutoAdvanceCutoff = prefs.getInt(
            "${KEY_PREFIX}${widgetId}_daily_auto_advance_cutoff",
            DEFAULT_DAILY_AUTO_ADVANCE_CUTOFF_MINUTE_OF_DAY
        ).coerceIn(0, (24 * 60) - 1)
        val twoLineMode = prefs.getBoolean("${KEY_PREFIX}${widgetId}_two_line_mode", false)
        val dayNumberColor = prefs.getInt("${KEY_PREFIX}${widgetId}_day_number_color", DEFAULT_DAY_NUMBER_COLOR)
        val autoAdvanceEnabled = prefs.getBoolean(
            "${KEY_PREFIX}${widgetId}$ENABLED_KEY_SUFFIX",
            DEFAULT_DAILY_AUTO_ADVANCE_ENABLED
        )

        return WidgetSettings(
            format,
            textColor,
            shadowColor,
            bgColor,
            weekStart,
            startTimeColor,
            startTimeShadowColor,
            showDeclined,
            showAmPm,
            selectedCalendarIds,
            dailyAutoAdvanceCutoff,
            twoLineMode,
            dayNumberColor,
            autoAdvanceEnabled
        )
    }

    fun deleteSettings(widgetId: Int) {
        prefs.edit().apply {
            remove("${KEY_PREFIX}${widgetId}_format")
            remove("${KEY_PREFIX}${widgetId}_text_color")
            remove("${KEY_PREFIX}${widgetId}_shadow_color")
            remove("${KEY_PREFIX}${widgetId}_bg_color")
            remove("${KEY_PREFIX}${widgetId}_week_start")
            remove("${KEY_PREFIX}${widgetId}_start_time_color")
            remove("${KEY_PREFIX}${widgetId}_start_time_shadow")
            remove("${KEY_PREFIX}${widgetId}_show_declined")
            remove("${KEY_PREFIX}${widgetId}_show_ampm")
            remove("${KEY_PREFIX}${widgetId}_calendars")
            remove("${KEY_PREFIX}${widgetId}_daily_auto_advance_cutoff")
            remove("${KEY_PREFIX}${widgetId}_two_line_mode")
            remove("${KEY_PREFIX}${widgetId}_day_number_color")
            remove("${KEY_PREFIX}${widgetId}$ENABLED_KEY_SUFFIX")
            apply()
        }
    }
}
