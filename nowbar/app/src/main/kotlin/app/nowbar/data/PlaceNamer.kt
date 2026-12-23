package app.nowbar.data

import android.content.Context
import android.location.Geocoder
import app.nowbar.core.Fix
import app.nowbar.core.Geo
import app.nowbar.core.LatLon
import app.nowbar.core.TravelRules
import java.util.Locale

data class PlaceName(val full: String, val short: String) {
    companion object {
        fun of(name: String, detail: String?, nameFirst: Boolean = true): PlaceName {
            val extra = detail?.takeIf { it.isNotBlank() && it != name }
                ?: return PlaceName(name, name)
            return PlaceName(if (nameFirst) "$name, $extra" else "$extra, $name", name)
        }
    }
}

object PlaceNamer {
    private const val CELL_DEG = 0.001 // ~100 m: suburbs can change within a street or two

    fun updateDevice(context: Context, fix: Fix): PlaceName? {
        val name = name(context, fix.point, suburb = TravelRules.knowsSuburb(fix))
        if (name != null) ForecastCache.saveDevicePlace(context, fix.point, name)
        return name
    }

    private fun name(context: Context, p: LatLon, suburb: Boolean): PlaceName? {
        val key = (if (suburb) "s:" else "c:") + Geo.gridKey(p, CELL_DEG) + ":" + Locale.getDefault().toLanguageTag()
        ForecastCache.placeName(context, key)?.split('\n')?.takeIf { it.size == 2 }?.let {
            return PlaceName(it[0], it[1])
        }
        if (!Geocoder.isPresent()) return null
        val name = runCatching {
            @Suppress("DEPRECATION") // the sync call is fine on a worker thread
            val found = Geocoder(context, Locale.getDefault()).getFromLocation(p.lat, p.lon, 5).orEmpty()
            val a = found.firstOrNull() ?: return@runCatching null
            val city = a.locality ?: a.subAdminArea ?: a.adminArea ?: a.countryName ?: return@runCatching null
            // The nearest address often has no suburb while the next one along does.
            val district = found.takeIf { suburb }
                ?.firstOrNull { it.locality == a.locality && !it.subLocality.isNullOrBlank() }?.subLocality
            if (district != null) PlaceName.of(city, district, nameFirst = false)
            else PlaceName.of(city, a.adminArea)
        }.getOrNull()
        if (name != null) ForecastCache.savePlaceName(context, key, name.full + "\n" + name.short)
        return name
    }
}
