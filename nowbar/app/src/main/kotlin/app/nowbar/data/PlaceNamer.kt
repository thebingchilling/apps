package app.nowbar.data

import android.content.Context
import android.location.Geocoder
import app.nowbar.core.Geo
import app.nowbar.core.LatLon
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
    // Districts are smaller than the weather grid, so names are cached per ~1 km cell.
    private const val CELL_DEG = 0.01

    fun name(context: Context, p: LatLon): PlaceName? {
        val key = "d:" + Geo.gridKey(p, CELL_DEG) + ":" + Locale.getDefault().toLanguageTag()
        ForecastCache.placeName(context, key)?.split('\n')?.takeIf { it.size == 2 }?.let {
            return PlaceName(it[0], it[1])
        }
        if (!Geocoder.isPresent()) return null
        val name = runCatching {
            @Suppress("DEPRECATION") // the sync call is fine on a worker thread
            val a = Geocoder(context, Locale.getDefault()).getFromLocation(p.lat, p.lon, 1)?.firstOrNull()
                ?: return@runCatching null
            val city = a.locality ?: a.subAdminArea ?: a.adminArea ?: a.countryName ?: return@runCatching null
            if (a.subLocality != null) PlaceName.of(city, a.subLocality, nameFirst = false)
            else PlaceName.of(city, a.adminArea)
        }.getOrNull()
        if (name != null) ForecastCache.savePlaceName(context, key, name.full + "\n" + name.short)
        return name
    }
}
