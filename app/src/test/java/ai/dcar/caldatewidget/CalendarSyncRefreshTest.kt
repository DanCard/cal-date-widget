package ai.dcar.caldatewidget

import android.Manifest
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Context
import android.provider.CalendarContract
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CalendarSyncRefreshTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setup() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @Test
    fun `watchForCalendarChanges refreshes and clears banner after debounced sync change`() = runBlocking {
        // Given
        val changes = Channel<Unit>(Channel.CONFLATED)
        val refreshes = mutableListOf<Boolean>()
        var now = 0L

        // When
        val job = launch {
            CalendarSyncRefreshWorker.watchForCalendarChanges(
                changes = changes,
                watchTimeoutMs = 1_500L,
                bannerTimeoutMs = 600L,
                quietAfterChangeMs = 150L,
                debounceMs = 40L,
                maxDebounceMs = 200L,
                clockMs = { now }
            ) { clearingBanner ->
                refreshes.add(clearingBanner)
            }
        }

        delay(20L)
        now = 20L
        changes.trySend(Unit)
        delay(10L)
        now = 30L
        changes.trySend(Unit)
        delay(10L)
        now = 40L
        changes.trySend(Unit)

        delay(80L)
        now = 120L
        assertEquals(listOf(true), refreshes)

        delay(200L)
        now = 320L
        job.join()

        // Then
        assertEquals(listOf(true), refreshes)
    }

    @Test
    fun `watchForCalendarChanges handles sequential multi-account sync updates`() = runBlocking {
        // Given
        val changes = Channel<Unit>(Channel.CONFLATED)
        val refreshes = mutableListOf<Boolean>()
        var now = 0L

        // When
        val job = launch {
            CalendarSyncRefreshWorker.watchForCalendarChanges(
                changes = changes,
                watchTimeoutMs = 2_000L,
                bannerTimeoutMs = 800L,
                quietAfterChangeMs = 200L,
                debounceMs = 30L,
                maxDebounceMs = 150L,
                clockMs = { now }
            ) { clearingBanner ->
                refreshes.add(clearingBanner)
            }
        }

        delay(20L)
        now = 20L
        changes.trySend(Unit)
        delay(80L)
        now = 100L
        assertEquals(listOf(true), refreshes)

        // Second account finishes syncing within quietAfterChangeMs
        changes.trySend(Unit)
        delay(80L)
        now = 180L
        assertEquals(listOf(true, false), refreshes)

        delay(250L)
        now = 430L
        job.join()

        // Then
        assertEquals(listOf(true, false), refreshes)
    }

    @Test
    fun `watchForCalendarChanges clears banner on timeout then still catches late sync`() = runBlocking {
        // Given
        val changes = Channel<Unit>(Channel.CONFLATED)
        val refreshes = mutableListOf<Boolean>()

        // When
        val job = launch {
            CalendarSyncRefreshWorker.watchForCalendarChanges(
                changes = changes,
                watchTimeoutMs = 500L,
                bannerTimeoutMs = 80L,
                quietAfterChangeMs = 100L,
                debounceMs = 25L,
                maxDebounceMs = 100L,
                clockMs = { System.currentTimeMillis() }
            ) { clearingBanner ->
                refreshes.add(clearingBanner)
            }
        }

        // Wait past bannerTimeoutMs so banner clears via timeout fallback
        delay(130L)
        assertEquals(listOf(true), refreshes)

        // Late sync lands before watchTimeoutMs
        changes.trySend(Unit)
        delay(180L)
        job.join()

        // Then
        assertEquals(listOf(true, false), refreshes)
    }

    @Test
    fun `watchForCalendarChanges exits cleanly when channel closes`() = runBlocking {
        // Given
        val changes = Channel<Unit>(Channel.CONFLATED)
        val refreshes = mutableListOf<Boolean>()

        // When
        val job = launch {
            CalendarSyncRefreshWorker.watchForCalendarChanges(
                changes = changes,
                watchTimeoutMs = 5_000L,
                bannerTimeoutMs = 2_000L,
                quietAfterChangeMs = 1_000L,
                debounceMs = 50L,
                clockMs = { System.currentTimeMillis() }
            ) { clearingBanner ->
                refreshes.add(clearingBanner)
            }
        }

        delay(20L)
        changes.close()
        job.join()

        // Then
        assertTrue(refreshes.isEmpty())
    }

    @Test
    fun `buildDailyViews toggles refreshing banner visibility`() {
        // Given
        val size = WidgetColumnRenderer.WidgetSize(300, 300)
        val parent = FrameLayout(context)

        // When
        val refreshingView = WidgetUpdateHelper.buildDailyViews(context, 101, size, isRefreshing = true)
            .apply(context, parent)
        val idleView = WidgetUpdateHelper.buildDailyViews(context, 101, size, isRefreshing = false)
            .apply(context, parent)

        // Then
        assertEquals(View.VISIBLE, refreshingView.findViewById<View>(R.id.refreshing_banner).visibility)
        assertEquals(View.GONE, idleView.findViewById<View>(R.id.refreshing_banner).visibility)
    }

    @Test
    fun `buildWeeklyViews toggles refreshing banner visibility`() {
        // Given
        val size = WidgetColumnRenderer.WidgetSize(500, 300)
        val parent = FrameLayout(context)

        // When
        val refreshingView = WidgetUpdateHelper.buildWeeklyViews(context, 102, size, isRefreshing = true)
            .apply(context, parent)
        val idleView = WidgetUpdateHelper.buildWeeklyViews(context, 102, size, isRefreshing = false)
            .apply(context, parent)

        // Then
        assertEquals(View.VISIBLE, refreshingView.findViewById<View>(R.id.refreshing_banner).visibility)
        assertEquals(View.GONE, idleView.findViewById<View>(R.id.refreshing_banner).visibility)
    }

    @Test
    fun `CalendarContentObserverWorker buildWorkRequest observes CalendarContract CONTENT_URI descendants`() {
        // Given / When
        val request = CalendarContentObserverWorker.buildWorkRequest()
        val constraints = request.workSpec.constraints

        // Then
        assertEquals(1, constraints.contentUriTriggers.size)
        val trigger = constraints.contentUriTriggers.first()
        assertEquals(CalendarContract.CONTENT_URI, trigger.uri)
        assertTrue(trigger.isTriggeredForDescendants)
        assertEquals(2_000L, constraints.contentTriggerUpdateDelayMillis)
        assertEquals(5_000L, constraints.contentTriggerMaxDelayMillis)
    }

    @Test
    fun `CalendarContentObserverWorker ensureScheduled skips without permission or widgets`() {
        // Given
        val workManager = WorkManager.getInstance(context)

        // When
        CalendarContentObserverWorker.ensureScheduled(context)
        val infos = workManager.getWorkInfosForUniqueWork(CalendarContentObserverWorker.UNIQUE_WORK_NAME).get()

        // Then
        assertTrue(infos.isEmpty() || infos.all { it.state.isFinished })
    }

    @Test
    fun `CalendarContentObserverWorker ensureScheduled enqueues observer when permission and widget exist`() {
        // Given
        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CALENDAR)
        val appWidgetManager = AppWidgetManager.getInstance(context)
        shadowOf(appWidgetManager).createWidgets(DailyWidgetProvider::class.java, R.layout.widget_daily, 1)

        // When
        CalendarContentObserverWorker.ensureScheduled(context)
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(CalendarContentObserverWorker.UNIQUE_WORK_NAME)
            .get()

        // Then
        assertTrue(infos.any { it.state == WorkInfo.State.ENQUEUED })
    }

    @Test
    fun `CalendarContentObserverWorker doWork rearms observer after refreshing`() = runBlocking {
        // Given
        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CALENDAR)
        val appWidgetManager = AppWidgetManager.getInstance(context)
        shadowOf(appWidgetManager).createWidgets(DailyWidgetProvider::class.java, R.layout.widget_daily, 1)
        val worker = TestListenableWorkerBuilder<CalendarContentObserverWorker>(context).build()

        // When
        val result = worker.doWork()
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(CalendarContentObserverWorker.UNIQUE_WORK_NAME)
            .get()

        // Then
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)
        assertFalse(infos.isEmpty())
        assertTrue(infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED })
    }
}
