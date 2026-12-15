package app.nowbar.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import app.nowbar.data.ForecastCache
import app.nowbar.data.LocationTracker
import app.nowbar.data.SettingsStore
import app.nowbar.data.TravelStore
import app.nowbar.work.Scheduler

/**
 * The widget. onUpdate runs hourly (updatePeriodMillis), which redraws from the cached
 * forecast with no network, so the temperature follows the hourly forecast between fetches.
 */
class NowbarWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { WidgetUpdater.update(context, mgr, it) }
        Scheduler.ensureBackup(context)
        // Watchdog: refresh only if the backup timer has clearly been missed (e.g. app was asleep).
        val oldest = ids.toList().mapNotNull {
            ForecastCache.load(context, WidgetUpdater.settings(context, it).locationKey)?.fetchedAtMs
        }.minOrNull()
        val intervalMin = TravelStore.backupIntervalMin(context).takeIf { it > 0 } ?: 60L
        val limitMs = (intervalMin + 30) * 60_000L
        if (oldest == null || System.currentTimeMillis() - oldest > limitMs) {
            Scheduler.refreshNow(context, "watchdog")
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, mgr: AppWidgetManager, id: Int, newOptions: Bundle) {
        WidgetUpdater.update(context, mgr, id) // resized
    }

    override fun onEnabled(context: Context) {
        LocationTracker.start(context)
        Scheduler.ensureBackup(context)
        Scheduler.refreshNow(context, "first widget")
    }

    override fun onDisabled(context: Context) {
        Scheduler.cancelAll(context)
        LocationTracker.stop(context)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        ids.forEach { SettingsStore.delete(context, it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) {
            Scheduler.refreshNow(context, "tap")
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_REFRESH = "app.nowbar.action.REFRESH"
    }
}
