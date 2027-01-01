package ai.dcar.caldatewidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat

object WidgetUpdateHelper {

    private const val TAG = "WidgetUpdateHelper"

    // RemoteViews rejects a size map with more entries than this.
    private const val MAX_SIZED_VIEWS = 16

    fun updateWeeklyWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        isRefreshing: Boolean = false
    ) {
        pushViews(context, appWidgetManager, appWidgetId) { size ->
            buildWeeklyViews(context, appWidgetId, size, isRefreshing)
        }
    }

    fun updateDailyWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        isRefreshing: Boolean = false
    ) {
        pushViews(context, appWidgetManager, appWidgetId) { size ->
            buildDailyViews(context, appWidgetId, size, isRefreshing)
        }
        DailyAutoAdvanceScheduler.scheduleNextRefresh(context, appWidgetId)
    }

    fun hasAnyCalendarWidgets(context: Context): Boolean {
        val dailyIds = WidgetRefreshCoordinator.getWidgetIdsForProvider(context, DailyWidgetProvider::class.java)
        if (dailyIds.isNotEmpty()) return true
        val weeklyIds = WidgetRefreshCoordinator.getWidgetIdsForProvider(context, WeeklyWidgetProvider::class.java)
        return weeklyIds.isNotEmpty()
    }

    fun hasAnyWidgets(context: Context): Boolean {
        val dateIds = WidgetRefreshCoordinator.getWidgetIdsForProvider(context, DateWidgetProvider::class.java)
        if (dateIds.isNotEmpty()) return true
        return hasAnyCalendarWidgets(context)
    }

    fun updateAllDateWidgets(context: Context) {
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val dateIds = WidgetRefreshCoordinator.getWidgetIdsForProvider(context, DateWidgetProvider::class.java)
        for (id in dateIds) {
            try {
                DateWidgetProvider.updateAppWidget(context, appWidgetManager, id)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating date widget $id", e)
            }
        }
    }

    fun updateAllWidgets(context: Context) {
        updateAllDateWidgets(context)
        updateAllCalendarWidgets(context)
    }

    /**
     * Updates all bound Daily and Weekly widgets, optionally updating a specific widget first
     * so the widget the user just interacted with reflects changes with minimal delay.
     */
    fun updateAllCalendarWidgets(
        context: Context,
        priorityWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
        priorityWidgetType: String? = null,
        isRefreshing: Boolean = false
    ) {
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val updatedIds = mutableSetOf<Int>()

        if (priorityWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID && priorityWidgetType != null) {
            try {
                when (priorityWidgetType) {
                    "DAILY" -> updateDailyWidget(context, appWidgetManager, priorityWidgetId, isRefreshing)
                    "WEEKLY" -> updateWeeklyWidget(context, appWidgetManager, priorityWidgetId, isRefreshing)
                }
                updatedIds.add(priorityWidgetId)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating priority widget $priorityWidgetId ($priorityWidgetType)", e)
            }
        }

        val dailyIds = WidgetRefreshCoordinator.getWidgetIdsForProvider(context, DailyWidgetProvider::class.java)
        for (id in dailyIds) {
            if (id in updatedIds) continue
            try {
                updateDailyWidget(context, appWidgetManager, id, isRefreshing)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating daily widget $id", e)
            }
        }

        val weeklyIds = WidgetRefreshCoordinator.getWidgetIdsForProvider(context, WeeklyWidgetProvider::class.java)
        for (id in weeklyIds) {
            if (id in updatedIds) continue
            try {
                updateWeeklyWidget(context, appWidgetManager, id, isRefreshing)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating weekly widget $id", e)
            }
        }
    }

    /**
     * Supplies one view per size the launcher reports, so the host can show the right bitmap for
     * the current layout and swap instantly on rotate or fold, without waking this app.
     */
    private fun pushViews(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        buildViews: (WidgetColumnRenderer.WidgetSize) -> RemoteViews
    ) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            val sizes = WidgetColumnRenderer.reportedSizesDp(appWidgetManager.getAppWidgetOptions(appWidgetId))
                .take(MAX_SIZED_VIEWS)
            if (sizes.size > 1) {
                try {
                    val mapping = sizes.associateWith { buildViews(WidgetColumnRenderer.toWidgetSize(context, it)) }
                    appWidgetManager.updateAppWidget(appWidgetId, RemoteViews(mapping))
                    return
                } catch (e: RuntimeException) {
                    // The system caps a widget's total bitmap memory, and several large bitmaps
                    // can exceed it. One bitmap for the current layout still fits.
                    Log.w(TAG, "Widget $appWidgetId: per-size update failed, using a single size", e)
                }
            }
        }
        val size = WidgetColumnRenderer.calculateWidgetSize(context, appWidgetManager, appWidgetId)
        appWidgetManager.updateAppWidget(appWidgetId, buildViews(size))
    }

    internal fun buildWeeklyViews(
        context: Context,
        appWidgetId: Int,
        size: WidgetColumnRenderer.WidgetSize,
        isRefreshing: Boolean = false
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_weekly)

        // Draw Bitmap (Heavy Operation)
        val bitmap = CalendarImageGenerator.drawWeeklyCalendar(context, appWidgetId, size)
        views.setImageViewBitmap(R.id.weekly_canvas, bitmap)
        views.setViewVisibility(R.id.refreshing_banner, if (isRefreshing) View.VISIBLE else View.GONE)

        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED

        // Config Intent
        val configIntent = Intent(context, WeeklyConfigActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            data = android.net.Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
        }
        val configPendingIntent = PendingIntent.getActivity(
            context, appWidgetId, configIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.weekly_config_btn, configPendingIntent)

        // Widget Click Intent
        val pendingIntent = if (hasPermission) {
            // opens calendar and schedules delayed refresh
            val clickIntent = Intent(context, WidgetClickReceiver::class.java).apply {
                action = WidgetClickReceiver.ACTION_WIDGET_CLICK
                putExtra(WidgetClickReceiver.EXTRA_WIDGET_ID, appWidgetId)
                putExtra(WidgetClickReceiver.EXTRA_WIDGET_TYPE, "WEEKLY")
            }
            PendingIntent.getBroadcast(
                context, appWidgetId, clickIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            // Redirect to config activity to grant permission
            configPendingIntent
        }
        views.setOnClickPendingIntent(R.id.weekly_canvas, pendingIntent)

        return views
    }

    internal fun buildDailyViews(
        context: Context,
        appWidgetId: Int,
        size: WidgetColumnRenderer.WidgetSize,
        isRefreshing: Boolean = false
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_daily)

        // Draw Bitmap (Heavy Operation)
        val bitmap = CalendarImageGenerator.drawDailyCalendar(context, appWidgetId, size)
        views.setImageViewBitmap(R.id.daily_canvas, bitmap)
        views.setViewVisibility(R.id.refreshing_banner, if (isRefreshing) View.VISIBLE else View.GONE)

        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED

        // Config Intent
        val configIntent = Intent(context, DailyConfigActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            data = android.net.Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
        }
        val configPendingIntent = PendingIntent.getActivity(
            context, appWidgetId, configIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.daily_config_btn, configPendingIntent)

        // Widget Click Intent
        val pendingIntent = if (hasPermission) {
            // opens calendar and schedules delayed refresh
            val clickIntent = Intent(context, WidgetClickReceiver::class.java).apply {
                action = WidgetClickReceiver.ACTION_WIDGET_CLICK
                putExtra(WidgetClickReceiver.EXTRA_WIDGET_ID, appWidgetId)
                putExtra(WidgetClickReceiver.EXTRA_WIDGET_TYPE, "DAILY")
            }
            PendingIntent.getBroadcast(
                context, appWidgetId, clickIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            // Redirect to config activity to grant permission
            configPendingIntent
        }
        views.setOnClickPendingIntent(R.id.daily_canvas, pendingIntent)

        return views
    }
}
