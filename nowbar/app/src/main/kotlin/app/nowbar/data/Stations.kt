package app.nowbar.data

import app.nowbar.core.LatLon
import app.nowbar.core.StationCorrection
import app.nowbar.core.StationReport
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor

/** Live airport weather reports (METAR). Only ever a bonus: any failure means no stations. */
object Stations {
    private const val METAR = "https://aviationweather.gov/api/data/metar"
    private const val REACH_LAT_DEG = 0.23
    private const val TIMEOUT_MS = 3_000

    fun near(p: LatLon, nowMs: Long): List<StationReport> = try {
        val reachLon = REACH_LAT_DEG / cos(Math.toRadians(p.lat)).coerceAtLeast(0.1)
        val url = String.format(
            Locale.ROOT, "%s?format=json&bbox=%.1f,%.1f,%.1f,%.1f", METAR,
            down(p.lat - REACH_LAT_DEG), down(p.lon - reachLon), up(p.lat + REACH_LAT_DEG), up(p.lon + reachLon),
        )
        StationCorrection.candidates(parse(httpGet(url, TIMEOUT_MS)), p, nowMs / 1000)
    } catch (e: IOException) {
        emptyList()
    } catch (e: JSONException) {
        emptyList()
    }

    private fun parse(body: String): List<StationReport> {
        if (body.isBlank()) return emptyList()
        val a = JSONArray(body)
        return (0 until a.length()).map { a.getJSONObject(it) }
            .filter { o -> listOf("temp", "elev", "lat", "lon", "obsTime").none { o.isNull(it) } }
            .map { o ->
                StationReport(
                    id = o.getString("icaoId"),
                    point = LatLon(o.getDouble("lat"), o.getDouble("lon")),
                    elevationM = o.getDouble("elev"),
                    tempC = o.getDouble("temp"),
                    epochSec = o.getLong("obsTime"),
                )
            }
    }

    private fun down(deg: Double) = floor(deg * 10) / 10

    private fun up(deg: Double) = ceil(deg * 10) / 10
}
