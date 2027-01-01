package ai.dcar.caldatewidget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatteryOptimizationHelperTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @Test
    fun `buildAppBatterySettingsIntent targets this package app details screen`() {
        val intent = BatteryOptimizationHelper.buildAppBatterySettingsIntent(context)

        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals(Uri.fromParts("package", context.packageName, null), intent.data)
    }

    @Test
    fun `date config shows battery button when optimized and opens app details on click`() {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(context.packageName, false)

        val intent = Intent(context, ConfigActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 42)
        }

        ActivityScenario.launch<ConfigActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val container = activity.findViewById<View>(R.id.battery_optimization_container)
                val button = activity.findViewById<Button>(R.id.btn_battery_optimization)

                assertEquals(View.VISIBLE, container.visibility)

                button.performClick()

                val started = shadowOf(activity).nextStartedActivity
                assertNotNull("Expected settings activity to launch", started)
                assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
                assertEquals(Uri.fromParts("package", activity.packageName, null), started.data)
            }
        }
    }

    @Test
    fun `date config hides battery section when app is already unrestricted`() {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(context.packageName, true)

        val intent = Intent(context, ConfigActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 43)
        }

        ActivityScenario.launch<ConfigActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val container = activity.findViewById<View>(R.id.battery_optimization_container)
                assertEquals(View.GONE, container.visibility)
            }
        }
    }

    @Test
    fun `weekly config also wires battery section visibility to battery optimization state`() {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(context.packageName, false)

        val intent = Intent(context, WeeklyConfigActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 44)
        }

        ActivityScenario.launch<WeeklyConfigActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val container = activity.findViewById<View>(R.id.battery_optimization_container)
                assertEquals(View.VISIBLE, container.visibility)

                shadowOf(powerManager).setIgnoringBatteryOptimizations(context.packageName, true)
                BatteryOptimizationHelper.updateVisibility(container)
                assertEquals(View.GONE, container.visibility)
            }
        }
    }
}
