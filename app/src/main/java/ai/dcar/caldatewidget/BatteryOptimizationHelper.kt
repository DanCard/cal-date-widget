package ai.dcar.caldatewidget

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.Button

/**
 * Play-policy-safe helper that surfaces a shortcut to this app's Android App Info screen
 * (where users can set Battery to Unrestricted) whenever battery optimization is active.
 *
 * Deliberately avoids `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and uses
 * [Settings.ACTION_APPLICATION_DETAILS_SETTINGS], which requires no special permissions.
 */
object BatteryOptimizationHelper {

    private const val TAG = "BatteryOptimization"

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun buildAppBatterySettingsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
    }

    fun openBatterySettings(context: Context): Boolean {
        return try {
            context.startActivity(buildAppBatterySettingsIntent(context))
            true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "App details settings unavailable; trying battery optimization list", e)
            try {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                true
            } catch (fallbackError: ActivityNotFoundException) {
                Log.w(TAG, "Battery optimization settings unavailable", fallbackError)
                false
            }
        }
    }

    fun bind(container: View?, button: Button?) {
        if (container == null || button == null) return
        updateVisibility(container)
        button.setOnClickListener {
            openBatterySettings(container.context)
        }
    }

    fun updateVisibility(container: View?) {
        if (container == null) return
        container.visibility = if (isIgnoringBatteryOptimizations(container.context)) {
            View.GONE
        } else {
            View.VISIBLE
        }
    }
}
