package ai.dcar.caldatewidget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Explicit receiver for midnight rollover alarms and system lifecycle broadcasts that invalidate
 * alarms or change local time (boot, app update, time/timezone changes).
 */
class MidnightRefreshReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val forceRefresh = when (action) {
            MidnightRefreshScheduler.ACTION_MIDNIGHT_REFRESH -> false
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED -> true
            else -> return
        }

        Log.d(TAG, "Received action=$action (forceRefresh=$forceRefresh)")
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope.launch {
            try {
                MidnightRefreshScheduler.refreshWidgetsIfNeeded(
                    context = appContext,
                    forceRefresh = forceRefresh
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error handling $action", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "MidnightRefreshReceiver"
    }
}
