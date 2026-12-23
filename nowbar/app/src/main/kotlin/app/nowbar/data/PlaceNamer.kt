package app.nowbar.data

import android.content.Context
import android.location.Address
import android.location.Geocoder
import app.nowbar.core.AddressParts
import app.nowbar.core.Fix
import app.nowbar.core.Geo
import app.nowbar.core.LatLon
import app.nowbar.core.PlaceDetail
import app.nowbar.core.PlaceName
import app.nowbar.core.PlaceNaming
import app.nowbar.core.TravelRules
import java.util.Locale

object PlaceNamer {
    private const val CELL_DEG = 0.0001 // ~10 m, so a corner doesn't get the next street's name

    fun updateDevice(context: Context, fix: Fix): PlaceName? {
        val current = ForecastCache.devicePlace(context)
        if (current != null && TravelRules.keepsName(current.first, fix)) return current.second
        val name = name(context, fix.point, TravelRules.detail(fix))
        if (name != null) ForecastCache.saveDevicePlace(context, fix, name)
        return name
    }

    private fun name(context: Context, p: LatLon, detail: PlaceDetail): PlaceName? {
        val key = detail.name + ":" + Geo.gridKey(p, CELL_DEG) + ":" + Locale.getDefault().toLanguageTag()
        ForecastCache.placeName(context, key)?.split('\n')?.takeIf { it.size == 2 }?.let {
            return PlaceName(it[0], it[1])
        }
        if (!Geocoder.isPresent()) return null
        val name = runCatching {
            @Suppress("DEPRECATION") // the sync call is fine on a worker thread
            val found = Geocoder(context, Locale.getDefault()).getFromLocation(p.lat, p.lon, 5).orEmpty()
            PlaceNaming.choose(found.map(::parts), detail)
        }.getOrNull()
        if (name != null) ForecastCache.savePlaceName(context, key, name.full + "\n" + name.short)
        return name
    }

    private fun parts(a: Address) = AddressParts(
        street = a.thoroughfare,
        suburb = a.subLocality,
        city = a.locality,
        county = a.subAdminArea,
        region = a.adminArea,
        country = a.countryName,
    )
}
