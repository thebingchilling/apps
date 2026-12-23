package app.nowbar.core

import kotlin.math.abs
import kotlin.math.roundToInt

data class WeatherPoint(val epochSec: Long, val tempC: Double, val code: Int, val isDay: Boolean)

data class Forecast(
    val lat: Double,
    val lon: Double,
    val place: String?,
    val fetchedAtMs: Long,
    val current: WeatherPoint,
    val hourly: List<WeatherPoint>,
    val placeShort: String? = null,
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
    const val LOST_AFTER_MS = 2 * HOUR_MS
    const val FAR_AWAY_M = 25_000.0

    fun resolve(forecast: Forecast?, nowMs: Long, deviceFix: Fix?): Reading {
        if (forecast == null) return missing()
        val age = nowMs - forecast.fetchedAtMs
        if (age > MAX_AGE_MS) return missing()

        val current = forecast.current
        val point = if (nowMs - current.epochSec * 1000 < CURRENT_VALID_MS) {
            current
        } else {
            forecast.hourly.minByOrNull { abs(it.epochSec * 1000 - nowMs) } ?: current
        }
        val temps = listOf(current) + forecast.hourly.filter { it.epochSec > current.epochSec }
        val tempC = tempAt(temps, nowMs / 1000) ?: current.tempC

        val lastPointSec = forecast.hourly.lastOrNull()?.epochSec ?: current.epochSec
        val windowEndMs = lastPointSec * 1000 + HOUR_MS
        val far = deviceFix != null && Geo.distanceMeters(forecast.point, deviceFix.point) > FAR_AWAY_M
        val lost = deviceFix != null && forecast.fetchedAtMs - deviceFix.timeMs > LOST_AFTER_MS
        val estimated = far || lost || nowMs > windowEndMs

        if (estimated && age > ESTIMATE_LIMIT_MS) return missing()

        val quality = when {
            estimated -> Quality.ESTIMATED
            age > STALE_AFTER_MS -> Quality.STALE
            else -> Quality.FRESH
        }
        return Reading(tempC, point.code, point.isDay, quality)
    }

    fun tempAt(points: List<WeatherPoint>, epochSec: Long): Double? {
        val before = points.lastOrNull { it.epochSec <= epochSec } ?: return points.firstOrNull()?.tempC
        val after = points.firstOrNull { it.epochSec > epochSec } ?: return before.tempC
        val share = (epochSec - before.epochSec).toDouble() / (after.epochSec - before.epochSec)
        return before.tempC + (after.tempC - before.tempC) * share
    }

    fun convert(tempC: Double, unit: TempUnit): Int = when (unit) {
        TempUnit.CELSIUS -> tempC.roundToInt()
        TempUnit.FAHRENHEIT -> (tempC * 9.0 / 5.0 + 32.0).roundToInt()
    }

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
