package app.nowbar.core

import kotlin.math.roundToInt

/** One weather reading: an hourly forecast point or the "current" observation. */
data class WeatherPoint(val epochSec: Long, val tempC: Double, val code: Int, val isDay: Boolean)

/** Everything one fetch returns, cached so the widget can keep going offline. */
data class Forecast(
    val lat: Double,
    val lon: Double,
    val place: String?,
    val fetchedAtMs: Long,
    val current: WeatherPoint,
    val hourly: List<WeatherPoint>,
    val todayMaxC: Double?,
    val todayMinC: Double?,
) {
    val point: LatLon get() = LatLon(lat, lon)
}

enum class Quality { FRESH, STALE, ESTIMATED, MISSING }

data class Reading(
    val tempC: Double?,
    val code: Int?,
    val isDay: Boolean,
    val quality: Quality,
)

enum class TempUnit { CELSIUS, FAHRENHEIT }

object ForecastResolver {
    const val HOUR_MS = 60 * 60 * 1000L
    const val CURRENT_VALID_MS = 45 * 60 * 1000L
    const val STALE_AFTER_MS = 2 * HOUR_MS
    const val ESTIMATE_LIMIT_MS = 6 * HOUR_MS
    const val MAX_AGE_MS = 12 * HOUR_MS
    const val FAR_AWAY_M = 25_000.0

    /**
     * Picks what to show right now from a cached forecast, without any network.
     *
     * - Uses the "current" reading for 45 min, then the hourly forecast for the current hour.
     * - STALE (shown with a dot) once the fetch is over 2 h old.
     * - ESTIMATED (shown with "≈") when the forecast window has run out, or the device is
     *   now over 25 km from where the forecast was fetched.
     * - MISSING ("--°") when estimated for over 6 h, or anything is over 12 h old.
     *
     * [deviceFix] is the latest known device position, or null for a fixed city.
     */
    fun resolve(forecast: Forecast?, nowMs: Long, deviceFix: LatLon?): Reading {
        if (forecast == null) return missing()
        val age = nowMs - forecast.fetchedAtMs
        if (age > MAX_AGE_MS) return missing()

        val current = forecast.current
        val point = if (nowMs - current.epochSec * 1000 < CURRENT_VALID_MS) {
            current
        } else {
            forecast.hourly.lastOrNull { it.epochSec * 1000 <= nowMs } ?: current
        }

        val lastPointSec = forecast.hourly.lastOrNull()?.epochSec ?: current.epochSec
        val windowEndMs = lastPointSec * 1000 + HOUR_MS
        val far = deviceFix != null && Geo.distanceMeters(forecast.point, deviceFix) > FAR_AWAY_M
        val estimated = far || nowMs > windowEndMs

        if (estimated && age > ESTIMATE_LIMIT_MS) return missing()

        val quality = when {
            estimated -> Quality.ESTIMATED
            age > STALE_AFTER_MS -> Quality.STALE
            else -> Quality.FRESH
        }
        return Reading(point.tempC, point.code, point.isDay, quality)
    }

    fun convert(tempC: Double, unit: TempUnit): Int = when (unit) {
        TempUnit.CELSIUS -> tempC.roundToInt()
        TempUnit.FAHRENHEIT -> (tempC * 9.0 / 5.0 + 32.0).roundToInt()
    }

    /** "7°", "7°·" (stale), "≈7°" (estimated) or "--°" (missing). */
    fun format(reading: Reading, unit: TempUnit): String {
        val t = reading.tempC ?: return "--°"
        val v = convert(t, unit)
        return when (reading.quality) {
            Quality.FRESH -> "$v°"
            Quality.STALE -> "$v°·"
            Quality.ESTIMATED -> "≈$v°"
            Quality.MISSING -> "--°"
        }
    }

    private fun missing() = Reading(null, null, true, Quality.MISSING)
}
