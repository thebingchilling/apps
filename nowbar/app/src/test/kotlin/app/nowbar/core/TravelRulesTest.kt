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

    @Test fun `rename after 150 m`() {
        assertTrue(TravelRules.shouldRename(null, leeds))
        assertFalse(TravelRules.shouldRename(leeds, LatLon(53.7975, -1.5479))) // ~110 m
        assertTrue(TravelRules.shouldRename(leeds, nearby))
    }

    @Test fun `older fix never replaces a newer one`() {
        val now = Fix(leeds.lat, leeds.lon, 10_000_000, 50.0)
        val older = Fix(bradford.lat, bradford.lon, 9_000_000, 10.0)
        assertEquals(now, TravelRules.better(now, older))
        assertEquals(older, TravelRules.better(null, older))
    }

    @Test fun `vague fix only wins if we moved or the precise one is old`() {
        val precise = Fix(leeds.lat, leeds.lon, 0, 50.0)
        val vague = Fix(nearby.lat, nearby.lon, 10 * 60_000, 2_000.0)
        assertEquals(precise, TravelRules.better(precise, vague))
        val later = vague.copy(timeMs = TravelRules.KEEP_BETTER_FIX_MS)
        assertEquals(later, TravelRules.better(precise, later))
        val away = vague.copy(lat = bradford.lat, lon = bradford.lon)
        assertEquals(away, TravelRules.better(precise, away))
    }

    @Test fun `suburb-level fix doesn't drop a recent street-level one`() {
        val street = Fix(leeds.lat, leeds.lon, 0, 30.0)
        val suburb = Fix(leeds.lat + 0.003, leeds.lon, 60_000, 600.0) // ~330 m
        assertEquals(street, TravelRules.better(street, suburb))
        assertEquals(PlaceDetail.STREET, TravelRules.detail(street))
        assertEquals(PlaceDetail.SUBURB, TravelRules.detail(suburb))
        assertEquals(PlaceDetail.CITY, TravelRules.detail(suburb.copy(accuracyM = 2_000.0)))
    }

    @Test fun `reuses only recent fixes and not vague ones once precise is allowed`() {
        val vague = Fix(leeds.lat, leeds.lon, 0, 2_000.0)
        assertTrue(TravelRules.canReuse(vague, 60_000, precise = false))
        assertFalse(TravelRules.canReuse(vague, 60_000, precise = true))
        assertTrue(TravelRules.canReuse(vague.copy(accuracyM = 30.0), 60_000, precise = true))
        assertFalse(TravelRules.canReuse(vague.copy(accuracyM = 30.0), TravelRules.REUSE_FIX_MS, precise = true))
    }

    @Test fun `backup interval adapts`() {
        assertEquals(30L, TravelRules.backupIntervalMinutes(hourOfDay = 14, batterySaver = false))
        assertEquals(120L, TravelRules.backupIntervalMinutes(hourOfDay = 3, batterySaver = false))
        assertEquals(120L, TravelRules.backupIntervalMinutes(hourOfDay = 14, batterySaver = true))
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
