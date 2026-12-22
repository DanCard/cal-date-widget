package ai.dcar.caldatewidget

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Watches [CalendarContract.CONTENT_URI] via WorkManager/JobScheduler content URI triggers.
 *
 * CalendarProvider fires ContentResolver.notifyChange immediately when a sync or calendar app
 * writes events, whereas ACTION_PROVIDER_CHANGED broadcasts can be delayed by ~50+ seconds
 * while sync adapters settle. Observing the content URI wakes this worker within a few seconds
 * even when the app process is frozen or dead, refreshes all calendar widgets, and re-arms itself.
 */
class CalendarContentObserverWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!canObserveCalendar(applicationContext)) {
            Log.d(TAG, "Skipping calendar content observer run (missing permission or no calendar widgets)")
            return@withContext Result.success()
        }

        Log.d(TAG, "Calendar content URI changed; refreshing all calendar widgets")
        WidgetUpdateHelper.updateAllCalendarWidgets(applicationContext)

        if (canObserveCalendar(applicationContext)) {
            rearmAfterCurrentRun(applicationContext)
        }
        Result.success()
    }

    companion object {
        private const val TAG = "CalendarContentObserver"
        internal const val UNIQUE_WORK_NAME = "calendar-content-observer"
        internal const val TRIGGER_UPDATE_DELAY_SECONDS = 2L
        internal const val TRIGGER_MAX_DELAY_SECONDS = 5L

        fun ensureScheduled(context: Context) {
            val appContext = context.applicationContext
            if (!canObserveCalendar(appContext)) {
                cancel(appContext)
                return
            }
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                buildWorkRequest()
            )
            Log.d(TAG, "Ensured calendar content URI observer is scheduled")
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
            Log.d(TAG, "Cancelled calendar content URI observer")
        }

        internal fun rearmAfterCurrentRun(context: Context) {
            // APPEND_OR_REPLACE queues the next trigger behind the currently running worker
            // without cancelling the active run; once this worker returns SUCCESS, the new
            // request transitions to ENQUEUED and registers the next JobScheduler URI trigger.
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                buildWorkRequest()
            )
        }

        internal fun buildWorkRequest(): OneTimeWorkRequest {
            val constraints = Constraints.Builder()
                .addContentUriTrigger(CalendarContract.CONTENT_URI, true)
                .setTriggerContentUpdateDelay(TRIGGER_UPDATE_DELAY_SECONDS, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(TRIGGER_MAX_DELAY_SECONDS, TimeUnit.SECONDS)
                .build()

            return OneTimeWorkRequestBuilder<CalendarContentObserverWorker>()
                .setConstraints(constraints)
                .build()
        }

        private fun canObserveCalendar(context: Context): Boolean {
            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALENDAR
            ) == PackageManager.PERMISSION_GRANTED
            return hasPermission && WidgetUpdateHelper.hasAnyCalendarWidgets(context)
        }
    }
}
