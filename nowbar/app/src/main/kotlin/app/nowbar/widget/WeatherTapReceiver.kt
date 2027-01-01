package app.nowbar.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import androidx.core.content.edit
import app.nowbar.work.RefreshWorker
import app.nowbar.work.Scheduler

class WeatherTapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // With TalkBack a double tap is one activation, so asking for two would be asking for four.
        val touchExploration = context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        if (touchExploration || isSecondTap(context, id)) {
            if (RefreshIndicator.isOn(context)) return // another request would restart the running one
            if (RefreshIndicator.start(context)) {
                WidgetUpdater.updateAll(context)
                Scheduler.endSpinnerLater(context)
            }
            Scheduler.refreshNow(context, RefreshWorker.DOUBLE_TAP)
        }
    }

    // RemoteViews report single clicks only; stored, as each tap may start a fresh process.
    private fun isSecondTap(context: Context, id: Int): Boolean {
        val prefs = context.getSharedPreferences(TAPS, Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val last = prefs.getLong(id.toString(), Long.MIN_VALUE)
        val second = last != Long.MIN_VALUE && now - last in 0..DOUBLE_TAP_MS
        prefs.edit { putLong(id.toString(), if (second) Long.MIN_VALUE else now) }
        return second
    }

    companion object {
        private const val DOUBLE_TAP_MS = 700L
        private const val TAPS = "weather_taps"

        fun intent(context: Context, widgetId: Int): Intent =
            Intent(context, WeatherTapReceiver::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)

        fun forget(context: Context, ids: IntArray) =
            context.getSharedPreferences(TAPS, Context.MODE_PRIVATE).edit { ids.forEach { remove(it.toString()) } }
    }
}
