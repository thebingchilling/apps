package app.nowbar.core

import kotlin.math.abs

data class StationReport(
    val id: String,
    val point: LatLon,
    val elevationM: Double,
    val tempC: Double,
    val epochSec: Long,
)

data class ModelSeries(val elevationM: Double, val hourly: List<WeatherPoint>)

/** Shifts the forecast by how far off it is at the nearest weather station. */
object StationCorrection {
    const val MAX_DISTANCE_M = 25_000.0
    const val MAX_AGE_SEC = 90 * 60L
    const val MAX_ELEVATION_GAP_M = 150.0
    const val CANDIDATES = 3

    // Tuned on 848 station pairs, each predicted from its neighbour: mean error 0.87 to 0.75 °C.
    private const val WEIGHT = 0.75
    private const val ZERO_WEIGHT_M = 50_000.0
    private const val FADE_SEC = 3 * 3600.0
    private const val IMPLAUSIBLE_C = 10.0

    fun candidates(reports: List<StationReport>, at: LatLon, nowSec: Long): List<StationReport> = reports
        .filter { nowSec - it.epochSec <= MAX_AGE_SEC && Geo.distanceMeters(it.point, at) <= MAX_DISTANCE_M }
        .sortedByDescending { it.epochSec }
        .distinctBy { it.id }
        .sortedBy { Geo.distanceMeters(it.point, at) }
        .take(CANDIDATES)

    fun offset(at: LatLon, elevationM: Double, stations: List<Pair<StationReport, ModelSeries>>): Double {
        val (report, model) = stations
            .filter { abs(it.first.elevationM - elevationM) <= MAX_ELEVATION_GAP_M }
            .minByOrNull { Geo.distanceMeters(it.first.point, at) } ?: return 0.0
        val modelled = ForecastResolver.tempAt(model.hourly, report.epochSec) ?: return 0.0
        val error = report.tempC - modelled
        if (abs(error) > IMPLAUSIBLE_C) return 0.0
        return error * WEIGHT * (1 - Geo.distanceMeters(report.point, at) / ZERO_WEIGHT_M)
    }

    fun apply(point: WeatherPoint, offsetC: Double, nowSec: Long): WeatherPoint {
        val fade = 1 - ((point.epochSec - nowSec).coerceAtLeast(0) / FADE_SEC).coerceAtMost(1.0)
        return point.copy(tempC = point.tempC + offsetC * fade)
    }
}
