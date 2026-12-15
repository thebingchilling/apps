package app.nowbar.core

object TravelRules {
    const val REFRESH_DISTANCE_M = 5_000.0

    const val MOVING_DISTANCE_M = 2_000.0

    const val MOVING_WINDOW_MS = 60 * 60 * 1000L

    const val INTERVAL_MOVING_MIN = 30L
    const val INTERVAL_STATIONARY_MIN = 60L
    const val INTERVAL_RELAXED_MIN = 120L

    fun shouldRefresh(lastWeatherPoint: LatLon?, fix: LatLon): Boolean =
        lastWeatherPoint == null || Geo.distanceMeters(lastWeatherPoint, fix) >= REFRESH_DISTANCE_M

    fun isMoving(previous: Fix?, latest: Fix?, nowMs: Long): Boolean {
        if (previous == null || latest == null) return false
        if (nowMs - latest.timeMs > MOVING_WINDOW_MS) return false
        return Geo.distanceMeters(previous.point, latest.point) > MOVING_DISTANCE_M
    }

    fun backupIntervalMinutes(moving: Boolean, hourOfDay: Int, batterySaver: Boolean): Long = when {
        batterySaver || hourOfDay in 0..5 -> INTERVAL_RELAXED_MIN
        moving -> INTERVAL_MOVING_MIN
        else -> INTERVAL_STATIONARY_MIN
    }
}
