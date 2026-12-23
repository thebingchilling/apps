package app.nowbar.core

import org.junit.Assert.assertEquals
import org.junit.Test

class StationCorrectionTest {
    private val now = 1_800_000_000L
    private val here = LatLon(53.80, -1.55)
    private val near = StationReport("NEAR", LatLon(53.89, -1.55), 60.0, 9.0, now - 1800) // ~10 km
    private val far = StationReport("FAR", LatLon(54.00, -1.55), 60.0, 20.0, now - 1800) // ~22 km

    private fun model(temp: Double, elevation: Double = 60.0) =
        ModelSeries(elevation, (-2..2).map { WeatherPoint(now + it * 3600, temp, 3, true) })

    @Test fun `candidates are recent, in range and nearest first`() {
        val old = near.copy(id = "OLD", epochSec = now - StationCorrection.MAX_AGE_SEC - 1)
        val away = near.copy(id = "AWAY", point = LatLon(54.2, -1.55))
        val earlier = near.copy(tempC = 1.0, epochSec = now - 3600)
        assertEquals(listOf(near, far), StationCorrection.candidates(listOf(old, far, earlier, away, near), here, now))
    }

    @Test fun `shifts by the nearest station's error, scaled by distance`() {
        val offset = StationCorrection.offset(here, 50.0, listOf(far to model(7.0), near to model(7.0)))
        assertEquals(2.0 * 0.75 * 0.8, offset, 0.01)
    }

    @Test fun `ignores stations at another height, implausible ones, and none at all`() {
        assertEquals(0.0, StationCorrection.offset(here, 400.0, listOf(near to model(7.0))), 0.0)
        assertEquals(0.0, StationCorrection.offset(here, Double.NaN, listOf(near to model(7.0))), 0.0)
        assertEquals(0.0, StationCorrection.offset(here, 50.0, listOf(near.copy(tempC = 40.0) to model(7.0))), 0.0)
        assertEquals(0.0, StationCorrection.offset(here, 50.0, emptyList()), 0.0)
    }

    @Test fun `correction fades out over three hours`() {
        val p = WeatherPoint(now, 10.0, 3, true)
        assertEquals(12.0, StationCorrection.apply(p, 2.0, now).tempC, 0.0)
        assertEquals(11.0, StationCorrection.apply(p.copy(epochSec = now + 5400), 2.0, now).tempC, 0.001)
        assertEquals(10.0, StationCorrection.apply(p.copy(epochSec = now + 4 * 3600), 2.0, now).tempC, 0.0)
    }
}
