package app.nowbar.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

/** A location fix with the time it was taken (epoch millis). */
data class Fix(val lat: Double, val lon: Double, val timeMs: Long) {
    val point: LatLon get() = LatLon(lat, lon)
}

object Geo {
    private const val EARTH_RADIUS_M = 6_371_000.0

    /** Great-circle distance in metres (haversine). */
    fun distanceMeters(a: LatLon, b: LatLon): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /**
     * Key for a grid cell of about 5 km x 5 km (lat/lon rounded to 0.05 degrees).
     * Place names are cached per cell so nearby moves don't geocode again.
     */
    fun gridKey(p: LatLon): String {
        val lat = (p.lat / 0.05).roundToInt()
        val lon = (p.lon / 0.05).roundToInt()
        return "$lat:$lon"
    }
}
