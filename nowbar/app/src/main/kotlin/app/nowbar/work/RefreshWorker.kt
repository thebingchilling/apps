package app.nowbar.work

import android.content.Context
import android.os.PowerManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.nowbar.core.Fix
import app.nowbar.core.LatLon
import app.nowbar.core.PlaceName
import app.nowbar.core.TravelRules
import app.nowbar.data.ForecastCache
import app.nowbar.data.LocationMode
import app.nowbar.data.LocationTracker
import app.nowbar.data.OpenMeteo
import app.nowbar.data.PlaceNamer
import app.nowbar.data.SettingsStore
import app.nowbar.data.Stations
import app.nowbar.data.TravelStore
import app.nowbar.data.WidgetSettings
import app.nowbar.widget.RefreshIndicator
import app.nowbar.widget.WidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
        var naming: Job? = null
        val usesDevice = widgets.values.any { it.locationMode == LocationMode.DEVICE || it.fixedPlace == null }
        if (usesDevice) {
            LocationTracker.start(ctx) // re-register; harmless if already registered
            val fix: Fix? = LocationTracker.currentFix(ctx, now, forceNew = inputData.getString(KEY_REASON) == DOUBLE_TAP)
            if (fix != null) {
                targets[WidgetSettings.DEVICE_KEY] = fix.point to null // the widget reads the device's name from its own cache
                naming = launch { PlaceNamer.updateDevice(ctx, fix) }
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
                val stations = Stations.near(point, now)
                ForecastCache.save(ctx, key, OpenMeteo.forecast(point.lat, point.lon, name, now, stations))
            } catch (e: IOException) {
                failed = true
            } catch (e: org.json.JSONException) {
                failed = true
            }
        }

        naming?.join()
        ForecastCache.keepOnly(ctx, setOf(WidgetSettings.DEVICE_KEY, SettingsStore.load(ctx).locationKey))
        RefreshIndicator.stop(ctx)
        Scheduler.cancelEndSpinner(ctx)
        WidgetUpdater.updateAll(ctx)
        adjustBackupInterval(ctx)

        if (failed && runAttemptCount < 3) Result.retry() else Result.success()
    }

    private fun adjustBackupInterval(ctx: Context) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val saver = ctx.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        Scheduler.setBackupInterval(ctx, TravelRules.backupIntervalMinutes(hour, saver))
    }

    companion object {
        const val KEY_REASON = "reason"
        const val DOUBLE_TAP = "double tap"
        const val SETTINGS = "settings"
    }
}

class EndSpinnerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        RefreshIndicator.stop(applicationContext)
        WidgetUpdater.updateAll(applicationContext)
        return Result.success()
    }
}

class PlaceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val fix = TravelStore.latest(applicationContext)
        if (fix != null && PlaceNamer.updateDevice(applicationContext, fix) != null) {
            WidgetUpdater.updateAll(applicationContext)
        }
        Result.success()
    }
}
