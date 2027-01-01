package app.nowbar.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.nowbar.core.Fix
import app.nowbar.core.Forecast
import app.nowbar.core.PlaceName
import app.nowbar.core.TravelRules
import app.nowbar.core.WeatherPoint
import org.json.JSONArray
import org.json.JSONObject

private fun Context.prefs(name: String): SharedPreferences =
    applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

/** One set of settings, shared by every Nowbar and To-do widget. */
object SettingsStore {
    private const val FILE = "nowbar_widgets"
    private const val KEY = "shared"

    // Settings used to be per widget ("w.<id>"); the first one found becomes the shared set.
    fun load(context: Context): WidgetSettings {
        val prefs = context.prefs(FILE)
        val json = prefs.getString(KEY, null)
            ?: prefs.all.entries.firstOrNull { it.key.startsWith("w.") }?.value as? String
        return WidgetSettings.fromJson(json)
    }

    fun save(context: Context, settings: WidgetSettings) {
        val prefs = context.prefs(FILE)
        prefs.edit {
            prefs.all.keys.filter { it.startsWith("w.") }.forEach { remove(it) }
            putString(KEY, settings.toJson())
        }
    }
}

object ForecastCache {
    private const val FILE = "nowbar_forecast"
    private const val DEVICE_PLACE = "devicePlace"
    private const val PLACE_ORDER = "places.order"
    private const val PLACE_LIMIT = 200

    fun load(context: Context, key: String): Forecast? =
        context.prefs(FILE).getString("f.$key", null)?.let { decode(it) }

    fun save(context: Context, key: String, forecast: Forecast) =
        context.prefs(FILE).edit { putString("f.$key", encode(forecast)) }

    fun keepOnly(context: Context, keys: Set<String>) {
        val prefs = context.prefs(FILE)
        val old = prefs.all.keys.filter { it.startsWith("f.") && it.removePrefix("f.") !in keys }
        if (old.isNotEmpty()) prefs.edit { old.forEach { remove(it) } }
    }

    fun saveDevicePlace(context: Context, at: Fix, name: PlaceName) = context.prefs(FILE).edit {
        putString(DEVICE_PLACE, JSONObject().apply {
            put("lat", at.lat); put("lon", at.lon); put("t", at.timeMs); put("acc", at.accuracyM)
            put("full", name.full); put("short", name.short)
        }.toString())
    }

    fun devicePlace(context: Context): Pair<Fix, PlaceName>? = runCatching {
        val o = JSONObject(context.prefs(FILE).getString(DEVICE_PLACE, null) ?: return null)
        val at = Fix(
            o.getDouble("lat"), o.getDouble("lon"), o.optLong("t"), o.optDouble("acc", Fix.UNKNOWN_ACCURACY_M),
        )
        at to PlaceName(o.getString("full"), o.getString("short"))
    }.getOrNull()

    fun placeName(context: Context, gridKey: String): String? =
        context.prefs(FILE).getString("p.$gridKey", null)

    // Names are cached per ~10 m cell, so a traveller would grow this file without end: keep the newest.
    fun savePlaceName(context: Context, gridKey: String, name: String) {
        val prefs = context.prefs(FILE)
        val stored = prefs.getString(PLACE_ORDER, null)
        val order = stored.orEmpty().split('|').filter { it.isNotEmpty() && it != gridKey } + gridKey
        prefs.edit {
            if (stored == null) {
                prefs.all.keys.filter { it.startsWith("p.") }.forEach { remove(it) }
            }
            order.dropLast(PLACE_LIMIT).forEach { remove("p.$it") }
            putString("p.$gridKey", name)
            putString(PLACE_ORDER, order.takeLast(PLACE_LIMIT).joinToString("|"))
        }
    }

    private fun encode(f: Forecast): String = JSONObject().apply {
        put("lat", f.lat); put("lon", f.lon)
        f.place?.let { put("place", it) }
        f.placeShort?.let { put("placeShort", it) }
        put("fetchedAt", f.fetchedAtMs)
        put("current", point(f.current))
        put("hourly", JSONArray().apply { f.hourly.forEach { put(point(it)) } })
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
            placeShort = if (o.has("placeShort")) o.getString("placeShort") else null,
        )
    }.getOrNull()

    private fun unpoint(a: JSONArray) =
        WeatherPoint(a.getLong(0), a.getDouble(1), a.getInt(2), a.getInt(3) == 1)
}

object TravelStore {
    private const val FILE = "nowbar_travel"

    fun latest(context: Context): Fix? = read(context, "latest")

    fun record(context: Context, fix: Fix): Fix {
        val best = TravelRules.better(latest(context), fix, System.currentTimeMillis())
        context.prefs(FILE).edit { write(this, "latest", best) }
        return best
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
            p.getFloat("$k.acc", Fix.UNKNOWN_ACCURACY_M.toFloat()).toDouble(),
        )
    }

    private fun write(e: SharedPreferences.Editor, k: String, f: Fix) {
        e.putLong("$k.lat", f.lat.toRawBits())
        e.putLong("$k.lon", f.lon.toRawBits())
        e.putLong("$k.t", f.timeMs)
        e.putFloat("$k.acc", f.accuracyM.toFloat())
    }
}
