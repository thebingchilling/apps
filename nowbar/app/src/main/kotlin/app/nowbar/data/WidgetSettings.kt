package app.nowbar.data

import app.nowbar.core.TempUnit
import app.nowbar.core.TextColorMode
import org.json.JSONObject
import java.util.Locale

enum class TimeFormat { SYSTEM, H12, H24 }

/** FULL "Tuesday, 15 December 2026" > LONG "Tuesday, 15 December" > MEDIUM "Tue, 15 Dec" > SHORT "15/12/26". */
enum class DateStyle { FULL, LONG, MEDIUM, SHORT, CUSTOM, HIDDEN }

enum class LocationMode { DEVICE, FIXED }

enum class ShadowStrength { OFF, SUBTLE, STRONG }

enum class TextSize(val multiplier: Float) { COMPACT(0.85f), DEFAULT(1f), LARGE(1.15f) }

data class FixedPlace(val name: String, val lat: Double, val lon: Double)

/** Settings for one placed widget. */
data class WidgetSettings(
    val timeFormat: TimeFormat = TimeFormat.SYSTEM,
    val showSeconds: Boolean = false,
    val dateStyle: DateStyle = DateStyle.FULL,
    val customDatePattern: String = "EEE d MMM",
    val tempUnit: TempUnit = defaultUnit(),
    val locationMode: LocationMode = LocationMode.DEVICE,
    val fixedPlace: FixedPlace? = null,
    val showCity: Boolean = true,
    val showCondition: Boolean = true,
    val showHiLo: Boolean = true,
    val homeEnabled: Boolean = false,
    val homeZoneId: String? = null,
    val homeLabel: String = "",
    val hideHomeWhenSame: Boolean = true,
    val textColor: TextColorMode = TextColorMode.AUTO,
    val shadow: ShadowStrength = ShadowStrength.SUBTLE,
    val textSize: TextSize = TextSize.DEFAULT,
) {
    /** Which cached forecast this widget reads. */
    val locationKey: String
        get() = if (locationMode == LocationMode.FIXED && fixedPlace != null) {
            "fixed:%.3f,%.3f".format(Locale.ROOT, fixedPlace.lat, fixedPlace.lon)
        } else DEVICE_KEY

    fun toJson(): String = JSONObject().apply {
        put("timeFormat", timeFormat.name)
        put("showSeconds", showSeconds)
        put("dateStyle", dateStyle.name)
        put("customDatePattern", customDatePattern)
        put("tempUnit", tempUnit.name)
        put("locationMode", locationMode.name)
        fixedPlace?.let {
            put("fixedName", it.name); put("fixedLat", it.lat); put("fixedLon", it.lon)
        }
        put("showCity", showCity)
        put("showCondition", showCondition)
        put("showHiLo", showHiLo)
        put("homeEnabled", homeEnabled)
        homeZoneId?.let { put("homeZoneId", it) }
        put("homeLabel", homeLabel)
        put("hideHomeWhenSame", hideHomeWhenSame)
        put("textColor", textColor.name)
        put("shadow", shadow.name)
        put("textSize", textSize.name)
    }.toString()

    companion object {
        const val DEVICE_KEY = "device"

        /** °F where it's the everyday unit, °C everywhere else. */
        fun defaultUnit(locale: Locale = Locale.getDefault()): TempUnit =
            if (locale.country in setOf("US", "LR", "MM", "BS", "BZ", "KY", "PW")) TempUnit.FAHRENHEIT
            else TempUnit.CELSIUS

        fun fromJson(json: String?): WidgetSettings {
            if (json.isNullOrBlank()) return WidgetSettings()
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return WidgetSettings()
            val d = WidgetSettings()
            return WidgetSettings(
                timeFormat = o.enum("timeFormat", d.timeFormat),
                showSeconds = o.optBoolean("showSeconds", d.showSeconds),
                dateStyle = o.enum("dateStyle", d.dateStyle),
                customDatePattern = o.optString("customDatePattern", d.customDatePattern),
                tempUnit = o.enum("tempUnit", d.tempUnit),
                locationMode = o.enum("locationMode", d.locationMode),
                fixedPlace = if (o.has("fixedLat") && o.has("fixedLon")) {
                    FixedPlace(o.optString("fixedName"), o.getDouble("fixedLat"), o.getDouble("fixedLon"))
                } else null,
                showCity = o.optBoolean("showCity", d.showCity),
                showCondition = o.optBoolean("showCondition", d.showCondition),
                showHiLo = o.optBoolean("showHiLo", d.showHiLo),
                homeEnabled = o.optBoolean("homeEnabled", d.homeEnabled),
                homeZoneId = if (o.has("homeZoneId")) o.getString("homeZoneId") else null,
                homeLabel = o.optString("homeLabel", d.homeLabel),
                hideHomeWhenSame = o.optBoolean("hideHomeWhenSame", d.hideHomeWhenSame),
                textColor = o.enum("textColor", d.textColor),
                shadow = o.enum("shadow", d.shadow),
                textSize = o.enum("textSize", d.textSize),
            )
        }

        private inline fun <reified E : Enum<E>> JSONObject.enum(key: String, default: E): E =
            runCatching { enumValueOf<E>(optString(key, default.name)) }.getOrDefault(default)
    }
}
