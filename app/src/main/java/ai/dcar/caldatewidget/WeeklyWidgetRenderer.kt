package ai.dcar.caldatewidget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Calendar

object WeeklyWidgetRenderer {

    private const val TAG = "CalendarImageGenerator"

    fun draw(context: Context, appWidgetId: Int, size: WidgetColumnRenderer.WidgetSize): Bitmap {
        try {
            Log.d(TAG, "Starting drawWeeklyCalendar for ID: $appWidgetId")
            val prefsManager = PrefsManager(context)
            val settings = prefsManager.loadSettings(appWidgetId)

            val bitmap = Bitmap.createBitmap(size.widthPx, size.heightPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            WidgetColumnRenderer.drawBackground(canvas, settings)

            if (!WidgetColumnRenderer.hasCalendarPermission(context)) {
                WidgetColumnRenderer.drawPermissionRequired(canvas, size, settings, context)
                return bitmap
            }

            val paints = WidgetRenderingHelper.createPaints(settings)

            val todayMillis = WidgetColumnRenderer.startOfDayMillis()
            val startMillis = WeeklyDisplayLogic.getStartDate(Calendar.getInstance(), settings.weekStartDay)

            val dm = context.resources.displayMetrics
            val heightDp = size.heightPx / dm.density
            val weeks = WeeklyDisplayLogic.weeksToShow(settings.twoLineModeEnabled, heightDp)

            val totalDays = 7 * weeks
            val todayIndexInWeek = WidgetColumnRenderer.daysBetween(startMillis, todayMillis).coerceIn(0, 6)

            val globalDayMillisList = (0 until totalDays).map { globalIdx ->
                val w = globalIdx / 7
                val i = globalIdx % 7
                val baseEffective = WeeklyDisplayLogic.getEffectiveDayMillis(startMillis, i, todayIndexInWeek)
                WeeklyDisplayLogic.addDays(baseEffective, w * 7)
            }

            val allEvents = WidgetColumnRenderer.fetchAndFilterEvents(context, settings, startMillis, totalDays + 7)
            val bandHeight = size.heightPx / weeks
            val now = System.currentTimeMillis()
            val timeFormat = SimpleDateFormat.getTimeInstance(SimpleDateFormat.SHORT)

            // Shared lensing profile: every band uses the same column widths (with the 2.0x
            // spike at today's weekday) so the vertical separators of the stacked weeks line up.
            // The empty-column shrink is decided across ALL weeks so a weekday is only narrowed
            // when it is empty in every week — keeping the grid aligned. For weeks == 1 this is
            // identical to the previous per-band computeAdjustedWeights call.
            // Drop today's 2.0x emphasis spike when today itself is empty — otherwise the
            // empty-column shrink (x0.35) leaves an empty today (2.0*0.35=0.70) wider than its
            // empty neighbors (~0.21), so "no events" paradoxically reads as the widest column.
            val todayHasEvents = allEvents.any {
                WeeklyDisplayLogic.shouldDisplayEventOnDay(
                    it, todayMillis, WeeklyDisplayLogic.addDays(todayMillis, 1)
                )
            }
            val sharedBaseWeights = WeeklyDisplayLogic.getColumnWeights(todayIndexInWeek, 7, todayHasEvents)
            val sharedWeights = WidgetColumnRenderer.computeAlignedAdjustedWeights(
                allEvents, sharedBaseWeights, globalDayMillisList, weeks
            )
            Log.d(
                TAG,
                "weekly weights: todayIndex=$todayIndexInWeek todayHasEvents=$todayHasEvents " +
                    "weeks=$weeks base=${sharedBaseWeights.joinToString { "%.2f".format(it) }} " +
                    "final=${sharedWeights.joinToString { "%.2f".format(it) }}"
            )

            for (w in 0 until weeks) {
                val rowDayMillisList = globalDayMillisList.subList(w * 7, (w + 1) * 7)

                // Only band 0 has the real "today" for highlighting / past-event scaling; band 1
                // shows next week, so it gets -1. (Width is driven by sharedWeights, not this.)
                val rowTodayIndex = if (w == 0) todayIndexInWeek else -1

                val config = WidgetColumnRenderer.ColumnRenderConfig(
                    pastEventScaleFactor = 0.7f,
                    useCompressDeclinedMaxLines = true,
                    useTimeScaleForPast = false,
                    widgetTag = "Weekly"
                )

                WidgetColumnRenderer.renderDayColumns(
                    canvas, size.widthPx, bandHeight, paints, settings, allEvents,
                    sharedWeights, rowTodayIndex, rowDayMillisList, config, timeFormat, now,
                    topOffset = (w * bandHeight).toFloat()
                ) { _, dayMillis, isToday, currentX, colWidth, top ->
                    drawDayHeader(canvas, paints, dayMillis, isToday, currentX, colWidth, top)
                }
            }

            if (!WidgetColumnRenderer.hasAnyDisplayedEvents(allEvents, globalDayMillisList)) {
                WidgetColumnRenderer.drawEmptyCalendarState(canvas, size.widthPx, size.heightPx, paints)
            }

            return bitmap
        } catch (e: Exception) {
            Log.e(TAG, "Error drawing weekly widget", e)
            return WidgetColumnRenderer.createErrorBitmap(e, size.widthPx, size.heightPx, context)
        }
    }

    internal fun drawDayHeader(
        canvas: Canvas,
        paints: WidgetRenderingHelper.PaintBundle,
        dayMillis: Long,
        isToday: Boolean,
        currentX: Float,
        colWidth: Float,
        topOffset: Float = 0f
    ) {
        if (isToday) {
            paints.dayHeaderPaint.color = Color.YELLOW
            paints.dayHeaderPaint.isFakeBoldText = true
        } else {
            paints.dayHeaderPaint.color = Color.LTGRAY
            paints.dayHeaderPaint.isFakeBoldText = false
        }
        val baseHeaderSize = WeeklyDisplayLogic.getHeaderTextSize(colWidth, isToday)
        paints.dayHeaderPaint.textSize = baseHeaderSize

        val header = WeeklyDisplayLogic.chooseHeaderText(colWidth, dayMillis) { text ->
            paints.dayHeaderPaint.measureText(text)
        }
        paints.dayHeaderPaint.textSize = baseHeaderSize * header.scale

        canvas.drawText(
            header.text,
            currentX + colWidth / 2,
            WidgetColumnRenderer.verticallyCenterBaseline(paints.dayHeaderPaint, topOffset + WidgetColumnRenderer.CONTENT_TOP / 2f),
            paints.dayHeaderPaint
        )
    }
}
