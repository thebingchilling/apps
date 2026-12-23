package app.nowbar.data

import app.nowbar.core.Forecast
import app.nowbar.core.LatLon
import app.nowbar.core.ModelSeries
import app.nowbar.core.PlaceName
import app.nowbar.core.StationCorrection
import app.nowbar.core.StationReport
import app.nowbar.core.WeatherPoint
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

object OpenMeteo {
    private const val FORECAST = "https://api.open-meteo.com/v1/forecast"
    private const val GEOCODE = "https://geocoding-api.open-meteo.com/v1/search"

    fun forecast(
        lat: Double, lon: Double, place: PlaceName?, nowMs: Long, stations: List<StationReport>,
    ): Forecast {
        val at = LatLon(lat, lon)
        val points = listOf(at) + stations.map { it.point }
        val url = FORECAST + "?latitude=" + points.joinToString(",") { coordinate(it.lat) } +
            "&longitude=" + points.joinToString(",") { coordinate(it.lon) } +
            "&current=temperature_2m,weather_code,is_day" +
            "&hourly=temperature_2m,weather_code,is_day" +
            "&daily=temperature_2m_max,temperature_2m_min" +
            "&past_hours=2&forecast_hours=13&forecast_days=1&timezone=auto&timeformat=unixtime"
        val body = httpGet(url)
        // One place comes back as an object, several as an array.
        val all = if (stations.isEmpty()) listOf(JSONObject(body)) else JSONArray(body).let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }
        }
        val o = all.first()
        val c = o.getJSONObject("current")
        val current = WeatherPoint(
            c.getLong("time"),
            c.getDouble("temperature_2m"),
            c.optInt("weather_code", 3),
            c.optInt("is_day", 1) == 1,
        )
        val models = all.drop(1).map { ModelSeries(it.optDouble("elevation"), hourly(it)) }
        val offset = StationCorrection.offset(at, o.optDouble("elevation"), stations.zip(models))
        val d = o.optJSONObject("daily")
        return Forecast(
            lat = lat,
            lon = lon,
            place = place?.full,
            placeShort = place?.short,
            fetchedAtMs = nowMs,
            current = StationCorrection.apply(current, offset, nowMs / 1000),
            hourly = hourly(o).map { StationCorrection.apply(it, offset, nowMs / 1000) },
            todayMaxC = d?.optJSONArray("temperature_2m_max")?.firstDouble(),
            todayMinC = d?.optJSONArray("temperature_2m_min")?.firstDouble(),
        )
    }

    // ~100 m: enough to get the ground height right, no more precise than that for privacy.
    private fun coordinate(deg: Double) = String.format(Locale.ROOT, "%.3f", deg)

    private fun hourly(o: JSONObject): List<WeatherPoint> {
        val h = o.optJSONObject("hourly") ?: return emptyList()
        val times = h.getJSONArray("time")
        val temps = h.getJSONArray("temperature_2m")
        val codes = h.getJSONArray("weather_code")
        val days = h.optJSONArray("is_day")
        return (0 until times.length()).filterNot { temps.isNull(it) }.map { i ->
            WeatherPoint(
                times.getLong(i),
                temps.getDouble(i),
                if (codes.isNull(i)) 3 else codes.getInt(i),
                days == null || days.optInt(i, 1) == 1,
            )
        }
    }

    data class Place(val name: String, val region: String, val detail: String, val lat: Double, val lon: Double)

    fun searchPlaces(query: String, language: String = Locale.getDefault().language): List<Place> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val o = JSONObject(httpGet("$GEOCODE?name=$q&count=10&language=$language&format=json"))
        val results = o.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).map { i ->
            val r = results.getJSONObject(i)
            Place(
                name = r.getString("name"),
                region = r.optString("admin1"),
                detail = listOf(r.optString("admin1"), r.optString("country"))
                    .filter { it.isNotBlank() }.joinToString(", "),
                lat = r.getDouble("latitude"),
                lon = r.getDouble("longitude"),
            )
        }
    }

    private fun JSONArray.firstDouble(): Double? =
        if (length() > 0 && !isNull(0)) getDouble(0) else null
}
