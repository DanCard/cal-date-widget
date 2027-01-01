package ai.dcar.caldatewidget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Keeps Date, Daily, and Weekly widgets rolled over to the current local date across midnight,
 * Doze mode, reboots, and OEM battery throttling without requiring exact-alarm permissions.
 *
 * Uses three complementary layers:
 *  1. An inexact Doze-capable [AlarmManager.setAndAllowWhileIdle] RTC_WAKEUP alarm targeting
 *     the explicit [MidnightRefreshReceiver] shortly after local midnight (no special permission).
 *  2. A [WorkManager] one-time midnight [MidnightRefreshWorker] that persists across reboots.
 *  3. A lightweight [WorkManager] periodic watchdog that checks whether the local date changed
 *     since the last full refresh and only re-renders widgets if midnight was somehow missed.
 */
object MidnightRefreshScheduler {

    private const val TAG = "MidnightRefresh"
    private const val PREFS_NAME = "ai.dcar.caldatewidget.midnight_state"
    private const val KEY_LAST_REFRESH_DATE = "last_refresh_date"

    internal const val ACTION_MIDNIGHT_REFRESH = "ai.dcar.caldatewidget.ACTION_MIDNIGHT_REFRESH"
    internal const val UNIQUE_MIDNIGHT_WORK_NAME = "widget-midnight-refresh"
    internal const val UNIQUE_WATCHDOG_WORK_NAME = "widget-date-watchdog"
    internal const val KEY_FORCE_REFRESH = "force_refresh"

    /** Small buffer past 00:00:00 so minor clock jitter never wakes on the previous day. */
    internal const val MIDNIGHT_BUFFER_MILLIS = 5_000L
    private const val ALARM_REQUEST_CODE = 9001

    /**
     * Returns the epoch millis for the next local midnight plus [MIDNIGHT_BUFFER_MILLIS].
     * Uses calendar day stepping so 23-hour / 25-hour DST transition days land on true local midnight.
     */
    fun nextMidnightMillis(
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis + MIDNIGHT_BUFFER_MILLIS
    }

    fun localDateKey(
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        sdf.timeZone = timeZone
        return sdf.format(Date(nowMillis))
    }

    fun lastRefreshedDate(context: Context): String? {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_REFRESH_DATE, null)
    }

    internal fun recordRefreshedDate(context: Context, dateKey: String) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_REFRESH_DATE, dateKey)
            .apply()
    }

    /**
     * Ensures midnight alarm, midnight WorkManager job, and periodic watchdog are armed
     * when at least one widget is active, or cancels them when all widgets have been removed.
     */
    fun ensureScheduled(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val appContext = context.applicationContext
        if (!WidgetUpdateHelper.hasAnyWidgets(appContext)) {
            cancel(appContext)
            return
        }
        scheduleAlarm(appContext, nowMillis)
        if (WorkManager.isInitialized()) {
            val workManager = WorkManager.getInstance(appContext)
            workManager.enqueueUniqueWork(
                UNIQUE_MIDNIGHT_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                buildMidnightWorkRequest(nowMillis)
            )
            workManager.enqueueUniquePeriodicWork(
                UNIQUE_WATCHDOG_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                buildWatchdogWorkRequest()
            )
        }
    }

    /**
     * Replaces the midnight alarm and midnight WorkManager job with a fresh schedule for the
     * next local midnight (e.g. after a midnight rollover or a time/timezone change).
     *
     * Pass [rearmFromWorker] = true when called from inside [MidnightRefreshWorker] so
     * [ExistingWorkPolicy.APPEND_OR_REPLACE] chains the next run without cancelling the active one.
     */
    fun scheduleNextMidnight(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
        rearmFromWorker: Boolean = false
    ) {
        val appContext = context.applicationContext
        if (!WidgetUpdateHelper.hasAnyWidgets(appContext)) {
            cancel(appContext)
            return
        }
        scheduleAlarm(appContext, nowMillis)
        if (WorkManager.isInitialized()) {
            val workManager = WorkManager.getInstance(appContext)
            val policy = if (rearmFromWorker) {
                ExistingWorkPolicy.APPEND_OR_REPLACE
            } else {
                ExistingWorkPolicy.REPLACE
            }
            workManager.enqueueUniqueWork(
                UNIQUE_MIDNIGHT_WORK_NAME,
                policy,
                buildMidnightWorkRequest(nowMillis)
            )
            workManager.enqueueUniquePeriodicWork(
                UNIQUE_WATCHDOG_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                buildWatchdogWorkRequest()
            )
        }
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        alarmManager?.cancel(buildAlarmPendingIntent(appContext))
        if (WorkManager.isInitialized()) {
            val workManager = WorkManager.getInstance(appContext)
            workManager.cancelUniqueWork(UNIQUE_MIDNIGHT_WORK_NAME)
            workManager.cancelUniqueWork(UNIQUE_WATCHDOG_WORK_NAME)
        }
        Log.d(TAG, "Cancelled midnight refresh alarm and workers")
    }

    /**
     * Refreshes all bound widgets when [forceRefresh] is true or when the current local date
     * differs from the last full refresh date, then ensures the next midnight is scheduled.
     *
     * @return true if a widget refresh was executed, false if skipped because today was already refreshed
     */
    fun refreshWidgetsIfNeeded(
        context: Context,
        forceRefresh: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        rearmFromWorker: Boolean = false
    ): Boolean {
        val appContext = context.applicationContext
        if (!WidgetUpdateHelper.hasAnyWidgets(appContext)) {
            cancel(appContext)
            return false
        }

        val todayKey = localDateKey(nowMillis, timeZone)
        val lastKey = lastRefreshedDate(appContext)
        val refreshed = if (forceRefresh || lastKey != todayKey) {
            Log.d(TAG, "Refreshing all widgets (force=$forceRefresh, lastDate=$lastKey, today=$todayKey)")
            WidgetUpdateHelper.updateAllWidgets(appContext)
            recordRefreshedDate(appContext, todayKey)
            true
        } else {
            Log.d(TAG, "Skipping redundant refresh; already refreshed for $todayKey")
            false
        }

        scheduleNextMidnight(appContext, nowMillis, rearmFromWorker = rearmFromWorker)
        return refreshed
    }

    private fun scheduleAlarm(context: Context, nowMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val triggerAtMillis = nextMidnightMillis(nowMillis)
        val pendingIntent = buildAlarmPendingIntent(context)
        try {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            Log.d(TAG, "Scheduled midnight alarm for $triggerAtMillis (in ${(triggerAtMillis - nowMillis) / 1000}s)")
        } catch (e: SecurityException) {
            Log.w(TAG, "setAndAllowWhileIdle failed; falling back to inexact alarm", e)
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
    }

    internal fun buildAlarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MidnightRefreshReceiver::class.java).apply {
            action = ACTION_MIDNIGHT_REFRESH
        }
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    internal fun buildMidnightWorkRequest(nowMillis: Long = System.currentTimeMillis()): OneTimeWorkRequest {
        val delayMillis = (nextMidnightMillis(nowMillis) - nowMillis).coerceAtLeast(0L)
        return OneTimeWorkRequestBuilder<MidnightRefreshWorker>()
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(KEY_FORCE_REFRESH to false))
            .build()
    }

    internal fun buildWatchdogWorkRequest(): PeriodicWorkRequest {
        return PeriodicWorkRequestBuilder<MidnightRefreshWorker>(1, TimeUnit.HOURS)
            .setInitialDelay(1, TimeUnit.HOURS)
            .setInputData(workDataOf(KEY_FORCE_REFRESH to false))
            .build()
    }
}
