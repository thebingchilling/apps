package app.nowbar.core

/** When to refresh weather, tuned for low battery use while still following travel. */
object TravelRules {
    /** Moving this far from where weather was last fetched triggers a refresh. */
    const val REFRESH_DISTANCE_M = 5_000.0

    /** Two consecutive fixes this far apart mean "moving". */
    const val MOVING_DISTANCE_M = 2_000.0

    /** "Moving" relaxes once there has been no new fix for this long. */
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

    /** Backup refresh interval: 2h overnight (00-06) or in Battery Saver, 30 min moving, else 60 min. */
    fun backupIntervalMinutes(moving: Boolean, hourOfDay: Int, batterySaver: Boolean): Long = when {
        batterySaver || hourOfDay in 0..5 -> INTERVAL_RELAXED_MIN
        moving -> INTERVAL_MOVING_MIN
        else -> INTERVAL_STATIONARY_MIN
    }
}
