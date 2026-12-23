package app.nowbar.core

import kotlin.math.pow

object TravelRules {
    const val REFRESH_DISTANCE_M = 5_000.0
    const val RENAME_DISTANCE_M = 150.0

    // Past this a fix can't tell suburbs apart; approximate-only permission reports about 2 km.
    const val SUBURB_ACCURACY_M = 1_000.0
    const val STREET_ACCURACY_M = 50.0
    const val MIN_HOLD_M = 40.0
    const val MAX_HOLD_M = 100.0

    private const val ENOUGH_SAMPLES = 3
    private const val GOOD_SAMPLE_M = 15.0
    private const val SETTLE_MS = 3_000L

    const val REUSE_FIX_MS = 5 * 60_000L
    const val KEEP_BETTER_FIX_MS = 30 * 60_000L

    const val INTERVAL_DAY_MIN = 30L
    const val INTERVAL_RELAXED_MIN = 120L

    fun shouldRefresh(lastWeatherPoint: LatLon?, fix: LatLon): Boolean =
        lastWeatherPoint == null || Geo.distanceMeters(lastWeatherPoint, fix) >= REFRESH_DISTANCE_M

    fun shouldRename(lastNamedPoint: LatLon?, fix: LatLon): Boolean =
        lastNamedPoint == null || Geo.distanceMeters(lastNamedPoint, fix) >= RENAME_DISTANCE_M

    fun knowsSuburb(fix: Fix): Boolean = fix.accuracyM <= SUBURB_ACCURACY_M

    fun detail(fix: Fix): PlaceDetail = when {
        fix.accuracyM <= STREET_ACCURACY_M -> PlaceDetail.STREET
        knowsSuburb(fix) -> PlaceDetail.SUBURB
        else -> PlaceDetail.CITY
    }

    fun keepsName(named: Fix?, fix: Fix): Boolean {
        if (named == null || detail(fix) > detail(named) || fix.accuracyM <= named.accuracyM / 2) return false
        return Geo.distanceMeters(named.point, fix.point) <= fix.accuracyM.coerceIn(MIN_HOLD_M, MAX_HOLD_M)
    }

    // Indoors readings rarely get "good", so a street-level one only gets a few seconds to improve.
    fun enoughSamples(fixes: List<Fix>): Boolean {
        if (fixes.count { it.accuracyM <= GOOD_SAMPLE_M } >= ENOUGH_SAMPLES) return true
        val street = fixes.firstOrNull { it.accuracyM <= STREET_ACCURACY_M } ?: return false
        return fixes.last().timeMs - street.timeMs >= SETTLE_MS
    }

    fun merge(fixes: List<Fix>): Fix? {
        val best = fixes.minOfOrNull { it.accuracyM.coerceAtLeast(1.0) } ?: return null
        val used = fixes.filter { it.accuracyM <= best * 2 }
        val weights = used.map { 1 / it.accuracyM.coerceAtLeast(1.0).pow(2) }
        // Offsets from one reading, so averaging works across the 180° meridian.
        val origin = used.first()
        fun mean(offset: (Fix) -> Double) = used.zip(weights).sumOf { (f, w) -> offset(f) * w } / weights.sum()
        val lon = origin.lon + mean { (it.lon - origin.lon + 540).mod(360.0) - 180 }
        return Fix(
            lat = origin.lat + mean { it.lat - origin.lat },
            lon = (lon + 540).mod(360.0) - 180,
            timeMs = used.maxOf { it.timeMs },
            accuracyM = best,
        )
    }

    fun canReuse(fix: Fix, nowMs: Long, precise: Boolean): Boolean =
        nowMs - fix.timeMs in 0..<REUSE_FIX_MS && (!precise || knowsSuburb(fix))

    fun better(old: Fix?, new: Fix, nowMs: Long): Fix = when {
        old == null || old.timeMs > nowMs -> new // a future date means the clock has been set back
        new.timeMs < old.timeMs -> old
        detail(new) < detail(old) &&
            new.timeMs - old.timeMs < KEEP_BETTER_FIX_MS &&
            Geo.distanceMeters(old.point, new.point) <= new.accuracyM -> old
        else -> new
    }

    fun backupIntervalMinutes(hourOfDay: Int, batterySaver: Boolean): Long =
        if (batterySaver || hourOfDay in 0..5) INTERVAL_RELAXED_MIN else INTERVAL_DAY_MIN
}
