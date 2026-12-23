package app.nowbar.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.nowbar.core.TravelRules
import app.nowbar.data.TravelStore
import app.nowbar.widget.RefreshIndicator
import java.util.concurrent.TimeUnit

object Scheduler {
    private const val REFRESH_NOW = "nowbar-refresh-now"
    private const val RENAME = "nowbar-rename"
    private const val END_SPINNER = "nowbar-end-spinner"
    private const val BACKUP = "nowbar-backup"

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    // Needs a network, so a refresh asked for offline runs when the phone is back online.
    fun refreshNow(context: Context, reason: String) {
        val request = OneTimeWorkRequestBuilder<RefreshWorker>()
            .setConstraints(online)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(workDataOf(RefreshWorker.KEY_REASON to reason))
            .build()
        // A refresh already under way may settle for a recent fix, or have read the old settings.
        val replace = reason == RefreshWorker.DOUBLE_TAP || reason == RefreshWorker.SETTINGS
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(REFRESH_NOW, policy, request)
    }

    // No network needed: this is for the refresh that lost its connection.
    fun endSpinnerLater(context: Context) {
        val request = OneTimeWorkRequestBuilder<EndSpinnerWorker>()
            .setInitialDelay(RefreshIndicator.MAX_MS, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(END_SPINNER, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancelEndSpinner(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(END_SPINNER)
    }

    fun renamePlace(context: Context) {
        val request = OneTimeWorkRequestBuilder<PlaceWorker>().setConstraints(online).build()
        WorkManager.getInstance(context).enqueueUniqueWork(RENAME, ExistingWorkPolicy.REPLACE, request)
    }

    fun ensureBackup(context: Context) {
        val minutes = TravelStore.backupIntervalMin(context).takeIf { it > 0 }
            ?: TravelRules.INTERVAL_DAY_MIN
        enqueueBackup(context, minutes, ExistingPeriodicWorkPolicy.KEEP)
    }

    fun setBackupInterval(context: Context, minutes: Long) {
        if (TravelStore.backupIntervalMin(context) == minutes) return
        enqueueBackup(context, minutes, ExistingPeriodicWorkPolicy.UPDATE)
    }

    private fun enqueueBackup(context: Context, minutes: Long, policy: ExistingPeriodicWorkPolicy) {
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(minutes, TimeUnit.MINUTES)
            .setConstraints(online)
            .setInputData(workDataOf(RefreshWorker.KEY_REASON to "backup"))
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(BACKUP, policy, request)
        TravelStore.setBackupIntervalMin(context, minutes)
    }

    fun cancelAll(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(REFRESH_NOW)
        wm.cancelUniqueWork(RENAME)
        wm.cancelUniqueWork(END_SPINNER)
        wm.cancelUniqueWork(BACKUP)
        TravelStore.setBackupIntervalMin(context, 0)
    }
}
