package app.nowbar.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import app.nowbar.core.TravelRules
import app.nowbar.data.ForecastCache
import app.nowbar.data.LocationTracker
import app.nowbar.data.SettingsStore
import app.nowbar.data.TravelStore
import app.nowbar.work.Scheduler

class NowbarWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { WidgetUpdater.update(context, mgr, it) }
        Scheduler.ensureBackup(context)
        // Only when the backup timer has clearly been missed, e.g. the app was put to sleep.
        val oldest = ForecastCache.load(context, SettingsStore.load(context).locationKey)?.fetchedAtMs
        val intervalMin = TravelStore.backupIntervalMin(context).takeIf { it > 0 } ?: TravelRules.INTERVAL_DAY_MIN
        val limitMs = (intervalMin + 10) * 60_000L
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
        WeatherTapReceiver.forget(context, ids)
    }
}
