package app.nowbar.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

data class Fix(
    val lat: Double,
    val lon: Double,
    val timeMs: Long,
    val accuracyM: Double = UNKNOWN_ACCURACY_M,
) {
    val point: LatLon get() = LatLon(lat, lon)

    companion object {
        const val UNKNOWN_ACCURACY_M = 5_000.0
    }
}

object Geo {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun distanceMeters(a: LatLon, b: LatLon): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    fun gridKey(p: LatLon, step: Double = 0.05): String {
        val lat = (p.lat / step).roundToInt()
        val lon = (p.lon / step).roundToInt()
        return "$lat:$lon"
    }
}
