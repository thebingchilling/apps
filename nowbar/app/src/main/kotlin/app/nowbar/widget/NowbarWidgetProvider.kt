package app.nowbar.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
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
        val taps = context.getSharedPreferences(TAPS, Context.MODE_PRIVATE).edit()
        ids.forEach {
            SettingsStore.delete(context, it)
            taps.remove(it.toString())
        }
        taps.apply()
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_WEATHER_TAP) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            if (isSecondTap(context, id)) Scheduler.refreshNow(context, "double tap")
            return
        }
        super.onReceive(context, intent)
    }

    // RemoteViews report single clicks only; stored, as each tap may start a fresh process.
    private fun isSecondTap(context: Context, id: Int): Boolean {
        val prefs = context.getSharedPreferences(TAPS, Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val last = prefs.getLong(id.toString(), Long.MIN_VALUE)
        val second = last != Long.MIN_VALUE && now - last in 0..DOUBLE_TAP_MS
        prefs.edit().putLong(id.toString(), if (second) Long.MIN_VALUE else now).apply()
        return second
    }

    companion object {
        const val ACTION_WEATHER_TAP = "app.nowbar.action.WEATHER_TAP"
        private const val DOUBLE_TAP_MS = 700L
        private const val TAPS = "weather_taps"
    }
}
