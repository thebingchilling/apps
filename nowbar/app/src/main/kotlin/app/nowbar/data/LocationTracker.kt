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
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.nowbar.core.Fix
import app.nowbar.core.TravelRules
import app.nowbar.widget.LocationUpdateReceiver
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

object LocationTracker {
    private const val UPDATE_INTERVAL_MS = 15 * 60_000L
    private const val SAMPLE_MS = 8_000L
    private const val MIN_DISTANCE_M = 150f

    fun hasLocation(context: Context) = granted(context, Manifest.permission.ACCESS_COARSE_LOCATION) ||
        hasPreciseLocation(context)

    fun hasPreciseLocation(context: Context) = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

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
        // Must be mutable: the location provider adds the fix as an extra.
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    @SuppressLint("MissingPermission") // checked by hasLocation()
    fun start(context: Context) {
        if (!hasLocation(context)) return
        val pi = pendingIntent(context)
        runCatching {
            if (hasPlayServices(context)) {
                val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, UPDATE_INTERVAL_MS)
                    .setMinUpdateIntervalMillis(UPDATE_INTERVAL_MS / 3)
                    .setMinUpdateDistanceMeters(MIN_DISTANCE_M)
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

    @SuppressLint("MissingPermission") // checked by hasLocation()
    suspend fun currentFix(context: Context, nowMs: Long, forceNew: Boolean): Fix? {
        val recent = TravelStore.latest(context)
        val precise = hasPreciseLocation(context)
        if (!forceNew && recent != null && TravelRules.canReuse(recent, nowMs, precise)) return recent
        if (!hasLocation(context)) return recent

        val sampled = forceNew && precise && hasPlayServices(context)
        if (sampled) sample(context)?.let { return TravelStore.record(context, it) }

        // GPS has just had its chance, so settle for a quick cell or Wi-Fi fix.
        val highAccuracy = forceNew && !sampled
        val waitMs = if (sampled) 4_000L else 20_000L
        val loc: Location? = withTimeoutOrNull(waitMs + 5_000) {
            if (hasPlayServices(context)) {
                val client = LocationServices.getFusedLocationProviderClient(context)
                val req = CurrentLocationRequest.Builder()
                    .setPriority(
                        if (highAccuracy) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                    )
                    .setMaxUpdateAgeMillis(if (highAccuracy) 0L else TravelRules.REUSE_FIX_MS)
                    .setDurationMillis(waitMs)
                    .build()
                client.getCurrentLocation(req, null).awaitOrNull()
                    ?: client.lastLocation.awaitOrNull()
            } else {
                val lm = context.getSystemService(LocationManager::class.java)
                val provider = when {
                    forceNew && precise && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ->
                        LocationManager.GPS_PROVIDER
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                    else -> LocationManager.PASSIVE_PROVIDER
                }
                suspendCancellableCoroutine<Location?> { cont ->
                    val signal = CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    lm.getCurrentLocation(provider, signal, context.mainExecutor) { cont.resume(it) }
                } ?: lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)
            }
        }
        if (loc == null) return recent
        return TravelStore.record(context, toFix(loc))
    }

    // Between tall buildings a single reading can land a street away.
    private suspend fun sample(context: Context): Fix? {
        val fixes = mutableListOf<Fix>()
        withTimeoutOrNull(SAMPLE_MS) {
            highAccuracy(context).firstOrNull {
                fixes += toFix(it)
                TravelRules.enoughSamples(fixes)
            }
        }
        return TravelRules.merge(fixes)
    }

    @SuppressLint("MissingPermission") // checked by currentFix()
    private fun highAccuracy(context: Context): Flow<Location> = callbackFlow {
        val client = LocationServices.getFusedLocationProviderClient(context)
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1_000L)
            .setMaxUpdateAgeMillis(0)
            .build()
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.locations.forEach { trySend(it) }
            }
        }
        client.requestLocationUpdates(request, callback, Looper.getMainLooper()).addOnFailureListener { close() }
        awaitClose { client.removeLocationUpdates(callback) }
    }

    // Cached and batched fixes can be hours old, so date them by when they were measured.
    fun toFix(loc: Location): Fix {
        val ageMs = (SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos).coerceAtLeast(0) / 1_000_000
        val accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else Fix.UNKNOWN_ACCURACY_M
        return Fix(loc.latitude, loc.longitude, System.currentTimeMillis() - ageMs, accuracy)
    }

    private suspend fun <T> Task<T>.awaitOrNull(): T? = suspendCancellableCoroutine { cont ->
        addOnCompleteListener { t -> cont.resume(if (t.isSuccessful) t.result else null) }
    }
}
