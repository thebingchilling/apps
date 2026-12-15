package app.nowbar.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ForecastResolverTest {
    private val h = ForecastResolver.HOUR_MS
    private val t0 = 1_800_000_000_000L // fetch time

    private fun forecast() = Forecast(
        lat = 53.8, lon = -1.55, place = "Leeds", fetchedAtMs = t0,
        current = WeatherPoint(t0 / 1000, 7.0, 3, true),
        hourly = (0..12).map { WeatherPoint(t0 / 1000 + it * 3600, 7.0 + it, 3, true) },
        todayMaxC = 9.0, todayMinC = 3.0,
    )

    @Test fun `fresh just after fetch`() {
        val r = ForecastResolver.resolve(forecast(), t0 + 10 * 60_000, LatLon(53.8, -1.55))
        assertEquals(Quality.FRESH, r.quality)
        assertEquals(7.0, r.tempC!!, 0.0)
    }

    @Test fun `hourly forecast takes over after 45 minutes`() {
        val r = ForecastResolver.resolve(forecast(), t0 + 3 * h + 5 * 60_000, null)
        assertEquals(10.0, r.tempC!!, 0.0)
    }

    @Test fun `stale after two hours`() {
        assertEquals(Quality.STALE, ForecastResolver.resolve(forecast(), t0 + 2 * h + 1, null).quality)
    }

    @Test fun `estimated when far from where it was fetched`() {
        val r = ForecastResolver.resolve(forecast(), t0 + h, LatLon(51.5, -0.12)) // London
        assertEquals(Quality.ESTIMATED, r.quality)
        assertEquals("≈8°", ForecastResolver.format(r, TempUnit.CELSIUS))
    }

    @Test fun `estimated becomes missing after six hours`() {
        val r = ForecastResolver.resolve(forecast(), t0 + 6 * h + 1, LatLon(51.5, -0.12))
        assertEquals(Quality.MISSING, r.quality)
        assertEquals("--°", ForecastResolver.format(r, TempUnit.CELSIUS))
    }

    @Test fun `missing after twelve hours or with no data`() {
        assertEquals(Quality.MISSING, ForecastResolver.resolve(forecast(), t0 + 12 * h + 1, null).quality)
        assertEquals(Quality.MISSING, ForecastResolver.resolve(null, t0, null).quality)
    }

    @Test fun `formats units and markers`() {
        val fresh = Reading(7.4, 3, true, Quality.FRESH)
        assertEquals("7°", ForecastResolver.format(fresh, TempUnit.CELSIUS))
        assertEquals("45°", ForecastResolver.format(fresh, TempUnit.FAHRENHEIT))
        assertEquals("7°·", ForecastResolver.format(fresh.copy(quality = Quality.STALE), TempUnit.CELSIUS))
    }
}
