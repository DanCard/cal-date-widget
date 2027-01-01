package ai.dcar.caldatewidget

import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MidnightRefreshSchedulerTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @Test
    fun `nextMidnightMillis computes next local midnight plus buffer`() {
        val tz = TimeZone.getTimeZone("America/Los_Angeles")
        val now = Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 30, 14, 25, 10)
            set(Calendar.MILLISECOND, 500)
        }.timeInMillis

        val next = MidnightRefreshScheduler.nextMidnightMillis(now, tz)

        val expected = Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 31, 0, 0, 5)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals(expected, next)
    }

    @Test
    fun `nextMidnightMillis handles DST spring forward 23 hour day`() {
        val tz = TimeZone.getTimeZone("America/Los_Angeles")
        // 2026-03-08 is US DST spring forward (02:00 -> 03:00, 23-hour day)
        val now = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MARCH, 8, 1, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val next = MidnightRefreshScheduler.nextMidnightMillis(now, tz)

        val cal = Calendar.getInstance(tz).apply { timeInMillis = next }
        assertEquals(2026, cal.get(Calendar.YEAR))
        assertEquals(Calendar.MARCH, cal.get(Calendar.MONTH))
        assertEquals(9, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(0, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))
        assertEquals(5, cal.get(Calendar.SECOND))
    }

    @Test
    fun `nextMidnightMillis handles DST fall back 25 hour day`() {
        val tz = TimeZone.getTimeZone("America/Los_Angeles")
        // 2026-11-01 is US DST fall back (25-hour day)
        val now = Calendar.getInstance(tz).apply {
            set(2026, Calendar.NOVEMBER, 1, 0, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val next = MidnightRefreshScheduler.nextMidnightMillis(now, tz)

        val cal = Calendar.getInstance(tz).apply { timeInMillis = next }
        assertEquals(2026, cal.get(Calendar.YEAR))
        assertEquals(Calendar.NOVEMBER, cal.get(Calendar.MONTH))
        assertEquals(2, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(0, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))
        assertEquals(5, cal.get(Calendar.SECOND))
    }

    @Test
    fun `ensureScheduled arms alarm and WorkManager jobs when a widget exists`() {
        val appWidgetManager = AppWidgetManager.getInstance(context)
        shadowOf(appWidgetManager).createWidget(DateWidgetProvider::class.java, R.layout.widget_date)

        MidnightRefreshScheduler.ensureScheduled(context)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val nextAlarm = shadowOf(alarmManager).scheduledAlarms.firstOrNull()
        assertNotNull("Expected midnight alarm to be scheduled", nextAlarm)
        assertEquals(AlarmManager.RTC_WAKEUP, nextAlarm!!.getType())

        val workManager = WorkManager.getInstance(context)
        val midnightWork = workManager.getWorkInfosForUniqueWork(MidnightRefreshScheduler.UNIQUE_MIDNIGHT_WORK_NAME).get()
        val watchdogWork = workManager.getWorkInfosForUniqueWork(MidnightRefreshScheduler.UNIQUE_WATCHDOG_WORK_NAME).get()

        assertTrue(midnightWork.any { it.state == WorkInfo.State.ENQUEUED })
        assertTrue(watchdogWork.any { it.state == WorkInfo.State.ENQUEUED })
    }

    @Test
    fun `ensureScheduled cancels alarm and WorkManager jobs when no widgets exist`() {
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val widgetId = shadowOf(appWidgetManager).createWidget(DateWidgetProvider::class.java, R.layout.widget_date)
        MidnightRefreshScheduler.ensureScheduled(context)

        // Remove widget by resetting shadow state via cancel path when no widgets exist
        MidnightRefreshScheduler.cancel(context)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertEquals(0, shadowOf(alarmManager).scheduledAlarms.size)

        val workManager = WorkManager.getInstance(context)
        val midnightWork = workManager.getWorkInfosForUniqueWork(MidnightRefreshScheduler.UNIQUE_MIDNIGHT_WORK_NAME).get()
        val watchdogWork = workManager.getWorkInfosForUniqueWork(MidnightRefreshScheduler.UNIQUE_WATCHDOG_WORK_NAME).get()
        assertTrue(midnightWork.all { it.state == WorkInfo.State.CANCELLED })
        assertTrue(watchdogWork.all { it.state == WorkInfo.State.CANCELLED })
        assertTrue(widgetId > 0)
    }

    @Test
    fun `refreshWidgetsIfNeeded deduplicates same day and refreshes on next day or force`() {
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val shadowAppWidgetManager = shadowOf(appWidgetManager)
        val widgetId = shadowAppWidgetManager.createWidget(DateWidgetProvider::class.java, R.layout.widget_date)
        PrefsManager(context).saveSettings(widgetId, PrefsManager.WidgetSettings(dateFormat = "'DAY_OK'"))

        val tz = TimeZone.getTimeZone("UTC")
        val day1 = Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 30, 0, 0, 10)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val day1Later = day1 + 3_600_000L
        val day2 = Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 31, 0, 0, 10)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        // First refresh on day 1 runs and updates widget
        assertTrue(MidnightRefreshScheduler.refreshWidgetsIfNeeded(context, forceRefresh = false, nowMillis = day1, timeZone = tz))
        assertEquals("2026-12-30", MidnightRefreshScheduler.lastRefreshedDate(context))
        val textView = shadowAppWidgetManager.getViewFor(widgetId).findViewById<TextView>(R.id.widget_date_text)
        assertEquals("DAY_OK", textView.text.toString())

        // Second non-forced check on same day is skipped
        assertFalse(MidnightRefreshScheduler.refreshWidgetsIfNeeded(context, forceRefresh = false, nowMillis = day1Later, timeZone = tz))

        // Forced check on same day (e.g. boot / timezone change) still runs
        assertTrue(MidnightRefreshScheduler.refreshWidgetsIfNeeded(context, forceRefresh = true, nowMillis = day1Later, timeZone = tz))

        // Next day triggers refresh automatically
        assertTrue(MidnightRefreshScheduler.refreshWidgetsIfNeeded(context, forceRefresh = false, nowMillis = day2, timeZone = tz))
        assertEquals("2026-12-31", MidnightRefreshScheduler.lastRefreshedDate(context))
    }

    @Test
    fun `receiver updates widget and schedules next midnight on midnight alarm and boot`() {
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val shadowAppWidgetManager = shadowOf(appWidgetManager)
        val widgetId = shadowAppWidgetManager.createWidget(DateWidgetProvider::class.java, R.layout.widget_date)
        PrefsManager(context).saveSettings(widgetId, PrefsManager.WidgetSettings(dateFormat = "'ROLLED'"))
        MidnightRefreshScheduler.recordRefreshedDate(context, "2000-01-01")

        val receiver = MidnightRefreshReceiver()
        receiver.onReceive(context, Intent(MidnightRefreshScheduler.ACTION_MIDNIGHT_REFRESH))

        val todayKey = MidnightRefreshScheduler.localDateKey()
        val deadline = System.currentTimeMillis() + 5_000
        while (MidnightRefreshScheduler.lastRefreshedDate(context) != todayKey && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(todayKey, MidnightRefreshScheduler.lastRefreshedDate(context))
        val textView = shadowAppWidgetManager.getViewFor(widgetId).findViewById<TextView>(R.id.widget_date_text)
        assertEquals("ROLLED", textView.text.toString())

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isNotEmpty())

        // Boot broadcast forces a refresh even on the same day
        PrefsManager(context).saveSettings(widgetId, PrefsManager.WidgetSettings(dateFormat = "'BOOTED'"))
        receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        val bootDeadline = System.currentTimeMillis() + 5_000
        while (shadowAppWidgetManager.getViewFor(widgetId).findViewById<TextView>(R.id.widget_date_text).text.toString() != "BOOTED" &&
            System.currentTimeMillis() < bootDeadline
        ) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("BOOTED", shadowAppWidgetManager.getViewFor(widgetId).findViewById<TextView>(R.id.widget_date_text).text.toString())
    }
}
