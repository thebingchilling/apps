package app.nowbar.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import androidx.core.content.IntentCompat
import app.nowbar.core.TravelRules
import app.nowbar.data.ForecastCache
import app.nowbar.data.LocationTracker
import app.nowbar.data.TravelStore
import app.nowbar.data.WidgetSettings
import app.nowbar.work.Scheduler
import com.google.android.gms.location.LocationResult

class LocationUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val loc = extract(intent) ?: return
        val fix = TravelStore.record(context, LocationTracker.toFix(loc))
        val weatherPoint = ForecastCache.load(context, WidgetSettings.DEVICE_KEY)?.point
        if (TravelRules.shouldRefresh(weatherPoint, fix.point)) {
            Scheduler.refreshNow(context, "moved")
        } else {
            WidgetUpdater.updateAll(context) // the "≈ far away" check may have changed
            if (TravelRules.shouldRename(ForecastCache.devicePlace(context)?.first?.point, fix.point)) {
                Scheduler.renamePlace(context)
            }
        }
    }

    private fun extract(intent: Intent): Location? {
        if (LocationResult.hasResult(intent)) return LocationResult.extractResult(intent)?.lastLocation
        IntentCompat.getParcelableExtra(intent, LocationManager.KEY_LOCATION_CHANGED, Location::class.java)
            ?.let { return it }
        return IntentCompat.getParcelableArrayListExtra(intent, LocationManager.KEY_LOCATIONS, Location::class.java)
            ?.lastOrNull()
    }
}

// Fused location requests do not survive a reboot.
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (WidgetUpdater.widgetIds(context).isEmpty()) return
        when (intent.action) {
            Intent.ACTION_TIMEZONE_CHANGED -> {
                WidgetUpdater.updateAll(context)
                Scheduler.refreshNow(context, "timezone")
            }
            // Also sent when the 12/24-hour setting changes, which AM/PM depends on.
            Intent.ACTION_TIME_CHANGED -> WidgetUpdater.updateAll(context)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                LocationTracker.start(context)
                Scheduler.ensureBackup(context)
                WidgetUpdater.updateAll(context)
                Scheduler.refreshNow(context, "boot")
            }
        }
    }
}
