package app.nowbar.data

import app.nowbar.core.Forecast
import app.nowbar.core.WeatherPoint
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** Open-Meteo (free, no API key). One request gets current, the next 12 hours, and today's high/low. */
object OpenMeteo {
    private const val FORECAST = "https://api.open-meteo.com/v1/forecast"
    private const val GEOCODE = "https://geocoding-api.open-meteo.com/v1/search"

    /** Always fetched in °C; converted for display. Throws IOException when offline. */
    fun forecast(lat: Double, lon: Double, place: String?, nowMs: Long): Forecast {
        val url = String.format(
            Locale.ROOT,
            "%s?latitude=%.2f&longitude=%.2f" + // ~1 km: enough for weather, less precise for privacy
                "&current=temperature_2m,weather_code,is_day" +
                "&hourly=temperature_2m,weather_code,is_day" +
                "&daily=temperature_2m_max,temperature_2m_min" +
                "&forecast_hours=13&forecast_days=1&timezone=auto&timeformat=unixtime",
            FORECAST, lat, lon,
        )
        val o = JSONObject(get(url))
        val c = o.getJSONObject("current")
        val current = WeatherPoint(
            c.getLong("time"),
            c.getDouble("temperature_2m"),
            c.optInt("weather_code", 3),
            c.optInt("is_day", 1) == 1,
        )
        val h = o.optJSONObject("hourly")
        val hourly = mutableListOf<WeatherPoint>()
        if (h != null) {
            val times = h.getJSONArray("time")
            val temps = h.getJSONArray("temperature_2m")
            val codes = h.getJSONArray("weather_code")
            val days = h.optJSONArray("is_day")
            for (i in 0 until times.length()) {
                if (temps.isNull(i)) continue
                hourly += WeatherPoint(
                    times.getLong(i),
                    temps.getDouble(i),
                    if (codes.isNull(i)) 3 else codes.getInt(i),
                    days == null || days.optInt(i, 1) == 1,
                )
            }
        }
        val d = o.optJSONObject("daily")
        return Forecast(
            lat = lat,
            lon = lon,
            place = place,
            fetchedAtMs = nowMs,
            current = current,
            hourly = hourly,
            todayMaxC = d?.optJSONArray("temperature_2m_max")?.firstDouble(),
            todayMinC = d?.optJSONArray("temperature_2m_min")?.firstDouble(),
        )
    }

    data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

    /** City search for "fixed place" mode. */
    fun searchPlaces(query: String, language: String = Locale.getDefault().language): List<Place> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val o = JSONObject(get("$GEOCODE?name=$q&count=10&language=$language&format=json"))
        val results = o.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).map { i ->
            val r = results.getJSONObject(i)
            Place(
                name = r.getString("name"),
                detail = listOf(r.optString("admin1"), r.optString("country"))
                    .filter { it.isNotBlank() }.joinToString(", "),
                lat = r.getDouble("latitude"),
                lon = r.getDouble("longitude"),
            )
        }
    }

    private fun JSONArray.firstDouble(): Double? =
        if (length() > 0 && !isNull(0)) getDouble(0) else null

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("User-Agent", "Nowbar-Android-widget")
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
