package app.nowbar.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.nowbar.core.Fix
import app.nowbar.core.Forecast
import app.nowbar.core.WeatherPoint
import org.json.JSONArray
import org.json.JSONObject

private fun Context.prefs(name: String): SharedPreferences =
    applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

/** Per-widget settings, keyed by appWidgetId. */
object SettingsStore {
    private const val FILE = "nowbar_widgets"

    fun load(context: Context, widgetId: Int): WidgetSettings =
        WidgetSettings.fromJson(context.prefs(FILE).getString(key(widgetId), null))

    fun save(context: Context, widgetId: Int, settings: WidgetSettings) =
        context.prefs(FILE).edit { putString(key(widgetId), settings.toJson()) }

    fun delete(context: Context, widgetId: Int) =
        context.prefs(FILE).edit { remove(key(widgetId)) }

    fun move(context: Context, from: Int, to: Int) {
        val p = context.prefs(FILE)
        val json = p.getString(key(from), null) ?: return
        p.edit { putString(key(to), json); remove(key(from)) }
    }

    private fun key(id: Int) = "w.$id"
}

/** Cached forecasts by location key, plus place names by ~5 km grid cell. */
object ForecastCache {
    private const val FILE = "nowbar_forecast"

    fun load(context: Context, key: String): Forecast? =
        context.prefs(FILE).getString("f.$key", null)?.let { decode(it) }

    fun save(context: Context, key: String, forecast: Forecast) =
        context.prefs(FILE).edit { putString("f.$key", encode(forecast)) }

    fun placeName(context: Context, gridKey: String): String? =
        context.prefs(FILE).getString("p.$gridKey", null)

    fun savePlaceName(context: Context, gridKey: String, name: String) =
        context.prefs(FILE).edit { putString("p.$gridKey", name) }

    private fun encode(f: Forecast): String = JSONObject().apply {
        put("lat", f.lat); put("lon", f.lon)
        f.place?.let { put("place", it) }
        put("fetchedAt", f.fetchedAtMs)
        put("current", point(f.current))
        put("hourly", JSONArray().apply { f.hourly.forEach { put(point(it)) } })
        f.todayMaxC?.let { put("max", it) }
        f.todayMinC?.let { put("min", it) }
    }.toString()

    private fun point(p: WeatherPoint) = JSONArray().apply {
        put(p.epochSec); put(p.tempC); put(p.code); put(if (p.isDay) 1 else 0)
    }

    private fun decode(s: String): Forecast? = runCatching {
        val o = JSONObject(s)
        val hourly = o.getJSONArray("hourly")
        Forecast(
            lat = o.getDouble("lat"),
            lon = o.getDouble("lon"),
            place = if (o.has("place")) o.getString("place") else null,
            fetchedAtMs = o.getLong("fetchedAt"),
            current = unpoint(o.getJSONArray("current")),
            hourly = (0 until hourly.length()).map { unpoint(hourly.getJSONArray(it)) },
            todayMaxC = if (o.has("max")) o.getDouble("max") else null,
            todayMinC = if (o.has("min")) o.getDouble("min") else null,
        )
    }.getOrNull()

    private fun unpoint(a: JSONArray) =
        WeatherPoint(a.getLong(0), a.getDouble(1), a.getInt(2), a.getInt(3) == 1)
}

/** The last two device fixes (for the "moving" rule) and the current backup interval. */
object TravelStore {
    private const val FILE = "nowbar_travel"

    fun latest(context: Context): Fix? = read(context, "latest")
    fun previous(context: Context): Fix? = read(context, "previous")

    /** Records a fix; returns the previous latest. */
    fun record(context: Context, fix: Fix): Fix? {
        val p = context.prefs(FILE)
        val old = latest(context)
        p.edit {
            old?.let { write(this, "previous", it) }
            write(this, "latest", fix)
        }
        return old
    }

    fun backupIntervalMin(context: Context): Long = context.prefs(FILE).getLong("interval", 0L)

    fun setBackupIntervalMin(context: Context, minutes: Long) =
        context.prefs(FILE).edit { putLong("interval", minutes) }

    private fun read(context: Context, k: String): Fix? {
        val p = context.prefs(FILE)
        if (!p.contains("$k.t")) return null
        return Fix(
            Double.fromBits(p.getLong("$k.lat", 0)),
            Double.fromBits(p.getLong("$k.lon", 0)),
            p.getLong("$k.t", 0),
        )
    }

    private fun write(e: SharedPreferences.Editor, k: String, f: Fix) {
        e.putLong("$k.lat", f.lat.toRawBits())
        e.putLong("$k.lon", f.lon.toRawBits())
        e.putLong("$k.t", f.timeMs)
    }
}
