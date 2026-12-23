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
    )

    @Test fun `fresh just after fetch`() {
        val r = ForecastResolver.resolve(forecast(), t0, Fix(53.8, -1.55, t0))
        assertEquals(Quality.FRESH, r.quality)
        assertEquals(7.0, r.tempC!!, 0.0)
    }

    @Test fun `temperature moves between the hours`() {
        val r = ForecastResolver.resolve(forecast(), t0 + 3 * h + h / 2, null)
        assertEquals(10.5, r.tempC!!, 0.001)
        assertEquals(7.25, ForecastResolver.resolve(forecast(), t0 + h / 4, null).tempC!!, 0.001)
    }

    @Test fun `past hours don't override the current reading`() {
        val f = forecast()
        val past = (-2..-1).map { WeatherPoint(t0 / 1000 + it * 3600, 30.0, 0, true) }
        assertEquals(7.0, ForecastResolver.resolve(f.copy(hourly = past + f.hourly), t0, null).tempC!!, 0.0)
    }

    @Test fun `icon follows the nearest hour after 45 minutes`() {
        val f = forecast().let { it.copy(hourly = it.hourly.mapIndexed { i, p -> p.copy(code = i) }) }
        assertEquals(3, ForecastResolver.resolve(f, t0 + 40 * 60_000, null).code)
        assertEquals(1, ForecastResolver.resolve(f, t0 + 50 * 60_000, null).code)
        assertEquals(2, ForecastResolver.resolve(f, t0 + 2 * h - 1, null).code)
    }

    @Test fun `stale after two hours`() {
        assertEquals(Quality.STALE, ForecastResolver.resolve(forecast(), t0 + 2 * h + 1, null).quality)
    }

    @Test fun `estimated when far from where it was fetched`() {
        val r = ForecastResolver.resolve(forecast(), t0 + h, Fix(51.5, -0.12, t0)) // London
        assertEquals(Quality.ESTIMATED, r.quality)
        assertEquals("≈8°", ForecastResolver.format(r, TempUnit.CELSIUS))
    }

    @Test fun `estimated when the location was already old at the fetch`() {
        fun quality(fixAge: Long) = ForecastResolver.resolve(forecast(), t0, Fix(53.8, -1.55, t0 - fixAge)).quality
        assertEquals(Quality.FRESH, quality(2 * h))
        assertEquals(Quality.ESTIMATED, quality(2 * h + 1))
    }

    @Test fun `estimated becomes missing after six hours`() {
        val r = ForecastResolver.resolve(forecast(), t0 + 6 * h + 1, Fix(51.5, -0.12, t0))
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
