package app.nowbar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TravelRulesTest {
    private val leeds = LatLon(53.7965, -1.5479)
    private val bradford = LatLon(53.7960, -1.7594) // ~14 km west
    private val nearby = LatLon(53.80, -1.56) // ~1 km

    @Test fun `distance is about right`() {
        assertEquals(13_900.0, Geo.distanceMeters(leeds, bradford), 500.0)
    }

    @Test fun `refresh only after moving 5 km`() {
        assertTrue(TravelRules.shouldRefresh(null, leeds))
        assertFalse(TravelRules.shouldRefresh(leeds, nearby))
        assertTrue(TravelRules.shouldRefresh(leeds, bradford))
    }

    @Test fun `moving needs two far-apart fixes within the hour`() {
        val now = 10_000_000L
        val a = Fix(leeds.lat, leeds.lon, now - 20 * 60_000)
        val b = Fix(bradford.lat, bradford.lon, now - 5 * 60_000)
        assertTrue(TravelRules.isMoving(a, b, now))
        assertFalse(TravelRules.isMoving(a, b.copy(lat = nearby.lat, lon = nearby.lon), now))
        assertFalse(TravelRules.isMoving(a, b, now + 2 * 60 * 60_000))
        assertFalse(TravelRules.isMoving(null, b, now))
    }

    @Test fun `backup interval adapts`() {
        assertEquals(30L, TravelRules.backupIntervalMinutes(moving = true, hourOfDay = 14, batterySaver = false))
        assertEquals(60L, TravelRules.backupIntervalMinutes(moving = false, hourOfDay = 14, batterySaver = false))
        assertEquals(120L, TravelRules.backupIntervalMinutes(moving = true, hourOfDay = 3, batterySaver = false))
        assertEquals(120L, TravelRules.backupIntervalMinutes(moving = true, hourOfDay = 14, batterySaver = true))
    }

    @Test fun `grid cells are about 5 km`() {
        assertEquals(Geo.gridKey(leeds), Geo.gridKey(nearby))
        assertTrue(Geo.gridKey(leeds) != Geo.gridKey(bradford))
    }

    @Test fun `weather codes map to conditions`() {
        assertEquals(Condition.CLEAR, WeatherCodes.condition(0))
        assertEquals(Condition.PARTLY_CLOUDY, WeatherCodes.condition(2))
        assertEquals(Condition.RAIN, WeatherCodes.condition(81))
        assertEquals(Condition.SNOW, WeatherCodes.condition(73))
        assertEquals(Condition.THUNDER, WeatherCodes.condition(95))
        assertEquals(Condition.CLOUDY, WeatherCodes.condition(1234))
    }
}
