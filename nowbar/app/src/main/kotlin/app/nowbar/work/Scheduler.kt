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
import java.util.concurrent.TimeUnit

/**
 * All background work goes through WorkManager. No exact alarms, no foreground service.
 * Every request needs a network connection, so a refresh asked for while offline (e.g. on a
 * flight) simply runs once the phone is back online.
 */
object Scheduler {
    private const val REFRESH_NOW = "nowbar-refresh-now"
    private const val BACKUP = "nowbar-backup"

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun refreshNow(context: Context, reason: String) {
        val request = OneTimeWorkRequestBuilder<RefreshWorker>()
            .setConstraints(online)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(workDataOf(RefreshWorker.KEY_REASON to reason))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(REFRESH_NOW, ExistingWorkPolicy.KEEP, request)
    }

    /** Makes sure the backup refresh exists, without changing its interval. */
    fun ensureBackup(context: Context) {
        val minutes = TravelStore.backupIntervalMin(context).takeIf { it > 0 }
            ?: TravelRules.INTERVAL_STATIONARY_MIN
        enqueueBackup(context, minutes, ExistingPeriodicWorkPolicy.KEEP)
    }

    /** Sets the backup interval (30 / 60 / 120 min); only touches WorkManager if it changed. */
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
        wm.cancelUniqueWork(BACKUP)
        TravelStore.setBackupIntervalMin(context, 0)
    }
}
