package ai.dcar.caldatewidget

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * WorkManager worker for midnight date rollovers and periodic date-change watchdog checks.
 * Refreshes all active widgets whenever the local date has advanced since the last full refresh,
 * and re-arms the next midnight alarm and worker.
 */
class MidnightRefreshWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val forceRefresh = inputData.getBoolean(MidnightRefreshScheduler.KEY_FORCE_REFRESH, false)
        try {
            MidnightRefreshScheduler.refreshWidgetsIfNeeded(
                context = applicationContext,
                forceRefresh = forceRefresh,
                rearmFromWorker = true
            )
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Midnight refresh worker failed", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "MidnightRefreshWorker"
    }
}
