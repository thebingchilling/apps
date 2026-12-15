package app.nowbar.data

import android.content.Context
import android.location.Geocoder
import app.nowbar.core.Geo
import app.nowbar.core.LatLon
import java.util.Locale

/** Turns a position into a town name, cached per ~5 km grid cell. Call off the main thread. */
object PlaceNamer {
    fun name(context: Context, p: LatLon): String? {
        val key = Geo.gridKey(p) + ":" + Locale.getDefault().toLanguageTag()
        ForecastCache.placeName(context, key)?.let { return it }
        if (!Geocoder.isPresent()) return null
        val name = runCatching {
            @Suppress("DEPRECATION") // the sync call is fine on a worker thread
            val a = Geocoder(context, Locale.getDefault()).getFromLocation(p.lat, p.lon, 1)?.firstOrNull()
            a?.locality ?: a?.subAdminArea ?: a?.adminArea ?: a?.countryName
        }.getOrNull()
        if (!name.isNullOrBlank()) ForecastCache.savePlaceName(context, key, name)
        return name
    }
}
