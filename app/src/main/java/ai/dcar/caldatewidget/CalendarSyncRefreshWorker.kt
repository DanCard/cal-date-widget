package ai.dcar.caldatewidget

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CalendarContract
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * Handles manual "Refresh" taps from widget settings.
 *
 * [ContentResolver.requestSync] runs asynchronously, so rendering immediately after calling it
 * reads stale data from CalendarProvider. This worker:
 *  1. Registers a live [ContentObserver] on [CalendarContract.CONTENT_URI] before requesting sync.
 *  2. Requests an immediate expedited sync of the calendar authority.
 *  3. Renders the widgets immediately with a visible "Widget refreshing..." banner so the user
 *     sees live feedback even if they immediately tap Back to the home screen.
 *  4. Re-renders and clears the banner as soon as synced changes land (debounced) or when the
 *     banner timeout elapses, then continues watching briefly for multi-account sequential syncs.
 */
class CalendarSyncRefreshWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val priorityWidgetId = inputData.getInt(KEY_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val priorityWidgetType = inputData.getString(KEY_WIDGET_TYPE)
        val watchTimeoutMs = inputData.getLong(KEY_WATCH_TIMEOUT_MS, DEFAULT_WATCH_TIMEOUT_MS)
        val bannerTimeoutMs = inputData.getLong(KEY_BANNER_TIMEOUT_MS, DEFAULT_BANNER_TIMEOUT_MS)
        val quietAfterChangeMs = inputData.getLong(KEY_QUIET_AFTER_CHANGE_MS, DEFAULT_QUIET_AFTER_CHANGE_MS)
        val debounceMs = inputData.getLong(KEY_DEBOUNCE_MS, DEFAULT_DEBOUNCE_MS)

        val generation = activeGeneration.incrementAndGet()
        val hasPermission = ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            Log.d(TAG, "READ_CALENDAR missing; updating widget without sync watch")
            WidgetUpdateHelper.updateAllCalendarWidgets(
                applicationContext,
                priorityWidgetId,
                priorityWidgetType,
                isRefreshing = false
            )
            return@withContext Result.success()
        }

        val changes = Channel<Unit>(Channel.CONFLATED)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                changes.trySend(Unit)
            }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                changes.trySend(Unit)
            }
        }

        var observerRegistered = false
        var bannerActive = false

        try {
            try {
                applicationContext.contentResolver.registerContentObserver(
                    CalendarContract.CONTENT_URI,
                    true,
                    observer
                )
                observerRegistered = true
            } catch (e: SecurityException) {
                Log.w(TAG, "Failed to register calendar ContentObserver", e)
            }

            requestCalendarSync()
            setProgress(workDataOf(KEY_IS_REFRESHING to true))
            bannerActive = true

            WidgetUpdateHelper.updateAllCalendarWidgets(
                applicationContext,
                priorityWidgetId,
                priorityWidgetType,
                isRefreshing = true
            )

            watchForCalendarChanges(
                changes = changes,
                watchTimeoutMs = watchTimeoutMs,
                bannerTimeoutMs = bannerTimeoutMs,
                quietAfterChangeMs = quietAfterChangeMs,
                debounceMs = debounceMs
            ) { clearingBanner ->
                if (clearingBanner) {
                    bannerActive = false
                    setProgress(workDataOf(KEY_IS_REFRESHING to false))
                }
                Log.d(TAG, "Re-rendering calendar widgets after sync update (clearingBanner=$clearingBanner)")
                WidgetUpdateHelper.updateAllCalendarWidgets(
                    applicationContext,
                    priorityWidgetId,
                    priorityWidgetType,
                    isRefreshing = false
                )
            }

            Result.success()
        } finally {
            if (observerRegistered) {
                try {
                    applicationContext.contentResolver.unregisterContentObserver(observer)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to unregister calendar ContentObserver", e)
                }
            }
            changes.close()

            if (bannerActive && activeGeneration.get() == generation) {
                withContext(NonCancellable) {
                    Log.d(TAG, "Clearing refreshing banner in finally for generation=$generation")
                    WidgetUpdateHelper.updateAllCalendarWidgets(
                        applicationContext,
                        priorityWidgetId,
                        priorityWidgetType,
                        isRefreshing = false
                    )
                }
            }

            CalendarContentObserverWorker.ensureScheduled(applicationContext)
        }
    }

    companion object {
        private const val TAG = "CalendarSyncRefresh"
        internal const val UNIQUE_WORK_NAME = "calendar-sync-refresh"
        internal const val KEY_WIDGET_ID = "appWidgetId"
        internal const val KEY_WIDGET_TYPE = "type"
        internal const val KEY_IS_REFRESHING = "isRefreshing"
        internal const val KEY_WATCH_TIMEOUT_MS = "watchTimeoutMs"
        internal const val KEY_BANNER_TIMEOUT_MS = "bannerTimeoutMs"
        internal const val KEY_QUIET_AFTER_CHANGE_MS = "quietAfterChangeMs"
        internal const val KEY_DEBOUNCE_MS = "debounceMs"

        internal const val DEFAULT_WATCH_TIMEOUT_MS = 12_000L
        internal const val DEFAULT_BANNER_TIMEOUT_MS = 5_000L
        internal const val DEFAULT_QUIET_AFTER_CHANGE_MS = 4_000L
        internal const val DEFAULT_DEBOUNCE_MS = 350L
        internal const val DEFAULT_MAX_DEBOUNCE_MS = 1_000L

        private val activeGeneration = AtomicLong(0L)

        fun enqueue(
            context: Context,
            priorityWidgetId: Int,
            priorityWidgetType: String
        ) {
            val inputData = Data.Builder()
                .putInt(KEY_WIDGET_ID, priorityWidgetId)
                .putString(KEY_WIDGET_TYPE, priorityWidgetType)
                .build()

            val workRequest = OneTimeWorkRequestBuilder<CalendarSyncRefreshWorker>()
                .setInputData(inputData)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                workRequest
            )
            Log.d(TAG, "Enqueued sync refresh for widget=$priorityWidgetId type=$priorityWidgetType")
        }

        internal fun requestCalendarSync() {
            val extras = Bundle().apply {
                putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
                putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
            }
            // Null account requests a sync for every account providing this authority.
            ContentResolver.requestSync(null, CalendarContract.AUTHORITY, extras)
        }

        /**
         * Watches [changes] for CalendarProvider updates after a manual sync request.
         *
         * Invokes [onRefresh] with `clearingBanner = true` on the first debounced change burst,
         * or after [bannerTimeoutMs] if no changes arrive (so the banner always clears). After
         * receiving a change, continues listening for up to [quietAfterChangeMs] of inactivity
         * (bounded by [watchTimeoutMs]) so sequential multi-account syncs also trigger refreshes.
         */
        internal suspend fun watchForCalendarChanges(
            changes: ReceiveChannel<Unit>,
            watchTimeoutMs: Long = DEFAULT_WATCH_TIMEOUT_MS,
            bannerTimeoutMs: Long = DEFAULT_BANNER_TIMEOUT_MS,
            quietAfterChangeMs: Long = DEFAULT_QUIET_AFTER_CHANGE_MS,
            debounceMs: Long = DEFAULT_DEBOUNCE_MS,
            maxDebounceMs: Long = DEFAULT_MAX_DEBOUNCE_MS,
            clockMs: () -> Long = { SystemClock.elapsedRealtime() },
            onRefresh: suspend (clearingBanner: Boolean) -> Unit
        ) {
            val startTime = clockMs()
            val deadline = startTime + watchTimeoutMs
            val bannerDeadline = startTime + bannerTimeoutMs.coerceAtMost(watchTimeoutMs)

            var bannerCleared = false
            var hasReceivedChange = false

            while (true) {
                val now = clockMs()
                val remainingTotal = deadline - now
                if (remainingTotal <= 0L) break

                val waitMs = when {
                    !bannerCleared -> (bannerDeadline - now).coerceAtLeast(0L)
                    hasReceivedChange -> minOf(remainingTotal, quietAfterChangeMs)
                    else -> remainingTotal
                }

                val receiveResult = if (waitMs > 0L) {
                    withTimeoutOrNull(waitMs) { changes.receiveCatching() }
                } else {
                    null
                }

                if (receiveResult != null) {
                    if (receiveResult.isClosed) break

                    // Coalesce rapid sync writes into a single widget re-render.
                    val debounceDeadline = minOf(deadline, clockMs() + maxDebounceMs)
                    while (true) {
                        val remainingDebounce = minOf(debounceMs, debounceDeadline - clockMs())
                        if (remainingDebounce <= 0L) break
                        val more = withTimeoutOrNull(remainingDebounce) { changes.receiveCatching() }
                        if (more == null || more.isClosed) break
                    }

                    hasReceivedChange = true
                    val clearingBanner = !bannerCleared
                    bannerCleared = true
                    onRefresh(clearingBanner)
                } else if (!bannerCleared) {
                    bannerCleared = true
                    onRefresh(true)
                } else {
                    break
                }
            }
        }
    }
}
