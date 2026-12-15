package app.nowbar.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import app.nowbar.core.Fix
import app.nowbar.widget.LocationUpdateReceiver
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Low-power location: network (cell + Wi-Fi) only, never GPS.
 *
 * Uses Google Play Services' fused provider when present: PRIORITY_LOW_POWER, at most every
 * 15 min and only after moving 3 km, batched, delivered to a PendingIntent so the app needn't
 * be running. It also picks up fixes other apps (e.g. Maps) already asked for, at no extra cost.
 * Falls back to LocationManager's passive provider without Play Services.
 */
object LocationTracker {
    private const val UPDATE_INTERVAL_MS = 15 * 60_000L
    private const val MIN_DISTANCE_M = 3_000f
    private const val MAX_DELAY_MS = 30 * 60_000L
    private const val REUSE_FIX_MS = 10 * 60_000L

    fun hasLocation(context: Context) = granted(context, Manifest.permission.ACCESS_COARSE_LOCATION) ||
        granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasBackgroundLocation(context: Context) =
        granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    private fun granted(context: Context, p: String) =
        ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    private fun hasPlayServices(context: Context) = runCatching {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
    }.getOrDefault(false)

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        1,
        Intent(context, LocationUpdateReceiver::class.java),
        // Mutable: the location provider adds the fix as an extra.
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    /** Starts (or re-registers) passive low-power updates. Safe to call repeatedly. */
    @SuppressLint("MissingPermission") // checked by hasLocation()
    fun start(context: Context) {
        if (!hasLocation(context)) return
        val pi = pendingIntent(context)
        runCatching {
            if (hasPlayServices(context)) {
                val request = LocationRequest.Builder(Priority.PRIORITY_LOW_POWER, UPDATE_INTERVAL_MS)
                    .setMinUpdateIntervalMillis(UPDATE_INTERVAL_MS / 3)
                    .setMinUpdateDistanceMeters(MIN_DISTANCE_M)
                    .setMaxUpdateDelayMillis(MAX_DELAY_MS)
                    .build()
                LocationServices.getFusedLocationProviderClient(context).requestLocationUpdates(request, pi)
            } else {
                val lm = context.getSystemService(LocationManager::class.java)
                lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, UPDATE_INTERVAL_MS, MIN_DISTANCE_M, pi)
            }
        }
    }

    fun stop(context: Context) {
        val pi = pendingIntent(context)
        runCatching {
            if (hasPlayServices(context)) {
                LocationServices.getFusedLocationProviderClient(context).removeLocationUpdates(pi)
            } else {
                context.getSystemService(LocationManager::class.java).removeUpdates(pi)
            }
        }
    }

    /**
     * A position for a weather refresh: a fix from the last 10 min if we have one, else a
     * one-shot balanced (network) request, else the last known position.
     */
    @SuppressLint("MissingPermission") // checked by hasLocation()
    suspend fun currentFix(context: Context, nowMs: Long): Fix? {
        val recent = TravelStore.latest(context)
        if (recent != null && nowMs - recent.timeMs < REUSE_FIX_MS) return recent
        if (!hasLocation(context)) return recent

        val loc: Location? = withTimeoutOrNull(25_000) {
            if (hasPlayServices(context)) {
                val client = LocationServices.getFusedLocationProviderClient(context)
                val req = CurrentLocationRequest.Builder()
                    .setPriority(Priority.PRIORITY_BALANCED_POWER_ACCURACY)
                    .setMaxUpdateAgeMillis(15 * 60_000L)
                    .setDurationMillis(20_000L)
                    .build()
                client.getCurrentLocation(req, null).awaitOrNull()
                    ?: client.lastLocation.awaitOrNull()
            } else {
                val lm = context.getSystemService(LocationManager::class.java)
                val provider = if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    LocationManager.NETWORK_PROVIDER
                } else LocationManager.PASSIVE_PROVIDER
                suspendCancellableCoroutine<Location?> { cont ->
                    val signal = CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    lm.getCurrentLocation(provider, signal, context.mainExecutor) { cont.resume(it) }
                } ?: lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)
            }
        }
        if (loc == null) return recent
        val fix = Fix(loc.latitude, loc.longitude, nowMs)
        TravelStore.record(context, fix)
        return fix
    }

    private suspend fun <T> Task<T>.awaitOrNull(): T? = suspendCancellableCoroutine { cont ->
        addOnCompleteListener { t -> cont.resume(if (t.isSuccessful) t.result else null) }
    }
}
