package app.nowbar.work

import android.content.Context
import android.os.PowerManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.nowbar.core.Fix
import app.nowbar.core.LatLon
import app.nowbar.core.TravelRules
import app.nowbar.data.ForecastCache
import app.nowbar.data.LocationMode
import app.nowbar.data.LocationTracker
import app.nowbar.data.OpenMeteo
import app.nowbar.data.PlaceName
import app.nowbar.data.PlaceNamer
import app.nowbar.data.SettingsStore
import app.nowbar.data.TravelStore
import app.nowbar.data.WidgetSettings
import app.nowbar.widget.RefreshIndicator
import app.nowbar.widget.WidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Calendar

class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        val widgets = WidgetUpdater.widgetIds(ctx).associateWith { SettingsStore.load(ctx) }
        if (widgets.isEmpty()) {
            Scheduler.cancelAll(ctx)
            return@withContext Result.success()
        }
        val now = System.currentTimeMillis()

        val targets = linkedMapOf<String, Pair<LatLon, PlaceName?>>()
        val usesDevice = widgets.values.any { it.locationMode == LocationMode.DEVICE || it.fixedPlace == null }
        if (usesDevice) {
            LocationTracker.start(ctx) // re-register; harmless if already registered
            val fix: Fix? = LocationTracker.currentFix(ctx, now)
            if (fix != null) {
                targets[WidgetSettings.DEVICE_KEY] = fix.point to PlaceNamer.name(ctx, fix.point)
            }
        } else {
            LocationTracker.stop(ctx)
        }
        widgets.values.forEach { s ->
            val place = s.fixedPlace
            if (s.locationMode == LocationMode.FIXED && place != null) {
                targets[s.locationKey] = LatLon(place.lat, place.lon) to place.place
            }
        }

        var failed = false
        for ((key, target) in targets) {
            val (point, name) = target
            try {
                ForecastCache.save(ctx, key, OpenMeteo.forecast(point.lat, point.lon, name, now))
            } catch (e: IOException) {
                failed = true
            } catch (e: org.json.JSONException) {
                failed = true
            }
        }

        RefreshIndicator.stop(ctx)
        WidgetUpdater.updateAll(ctx)
        adjustBackupInterval(ctx, now)

        if (failed && runAttemptCount < 3) Result.retry() else Result.success()
    }

    private fun adjustBackupInterval(ctx: Context, now: Long) {
        val moving = TravelRules.isMoving(TravelStore.previous(ctx), TravelStore.latest(ctx), now)
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val saver = ctx.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        Scheduler.setBackupInterval(ctx, TravelRules.backupIntervalMinutes(moving, hour, saver))
    }

    companion object {
        const val KEY_REASON = "reason"
    }
}
