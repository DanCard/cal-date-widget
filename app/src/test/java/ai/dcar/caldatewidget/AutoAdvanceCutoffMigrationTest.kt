package ai.dcar.caldatewidget

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class AutoAdvanceCutoffMigrationTest {

    private lateinit var context: Context
    private val prefs get() = context.getSharedPreferences("ai.dcar.caldatewidget.prefs", Context.MODE_PRIVATE)

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        prefs.edit().clear().commit()
    }

    @Test
    fun `default cutoff is 6 PM`() {
        assertEquals(18 * 60, PrefsManager.DEFAULT_DAILY_AUTO_ADVANCE_CUTOFF_MINUTE_OF_DAY)
        assertEquals(18 * 60, PrefsManager(context).loadSettings(42).dailyAutoAdvanceCutoffMinuteOfDay)
    }

    @Test
    fun `widgets storing the old 3 PM default move to the new default`() {
        prefs.edit().putInt("widget_7_daily_auto_advance_cutoff", 15 * 60).commit()

        val settings = PrefsManager(context).loadSettings(7)

        assertEquals(18 * 60, settings.dailyAutoAdvanceCutoffMinuteOfDay)
    }

    @Test
    fun `custom cutoffs are left alone`() {
        prefs.edit().putInt("widget_8_daily_auto_advance_cutoff", 20 * 60 + 30).commit()

        assertEquals(20 * 60 + 30, PrefsManager(context).loadSettings(8).dailyAutoAdvanceCutoffMinuteOfDay)
    }

    @Test
    fun `migration runs only once so a later explicit 3 PM choice sticks`() {
        prefs.edit().putInt("widget_9_daily_auto_advance_cutoff", 15 * 60).commit()
        PrefsManager(context) // runs migration

        val manager = PrefsManager(context)
        manager.saveSettings(9, manager.loadSettings(9).copy(dailyAutoAdvanceCutoffMinuteOfDay = 15 * 60))

        assertEquals(15 * 60, PrefsManager(context).loadSettings(9).dailyAutoAdvanceCutoffMinuteOfDay)
    }

    @Test
    fun `new widgets start with auto-advance disabled`() {
        assertEquals(false, PrefsManager(context).loadSettings(50).dailyAutoAdvanceEnabled)
    }

    @Test
    fun `existing widgets keep auto-advance enabled after upgrade`() {
        // Pre-update widget: has saved settings (cutoff key) but no enabled key.
        prefs.edit().putInt("widget_11_daily_auto_advance_cutoff", 20 * 60).commit()

        assertEquals(true, PrefsManager(context).loadSettings(11).dailyAutoAdvanceEnabled)
    }

    @Test
    fun `widgets placed after the upgrade start disabled`() {
        prefs.edit().putInt("widget_12_daily_auto_advance_cutoff", 15 * 60).commit()
        val manager = PrefsManager(context) // upgrade runs here

        manager.saveSettings(13, PrefsManager.WidgetSettings())

        assertEquals(true, PrefsManager(context).loadSettings(12).dailyAutoAdvanceEnabled)
        assertEquals(false, PrefsManager(context).loadSettings(13).dailyAutoAdvanceEnabled)
    }

    @Test
    fun `turning auto-advance off persists across upgrades`() {
        prefs.edit().putInt("widget_14_daily_auto_advance_cutoff", 15 * 60).commit()
        val manager = PrefsManager(context)
        manager.saveSettings(14, manager.loadSettings(14).copy(dailyAutoAdvanceEnabled = false))

        assertEquals(false, PrefsManager(context).loadSettings(14).dailyAutoAdvanceEnabled)
    }

    @Test
    fun `deleteSettings removes the enabled flag`() {
        val manager = PrefsManager(context)
        manager.saveSettings(15, PrefsManager.WidgetSettings(dailyAutoAdvanceEnabled = true))
        manager.deleteSettings(15)

        assertEquals(false, prefs.contains("widget_15_daily_auto_advance_enabled"))
    }
}
