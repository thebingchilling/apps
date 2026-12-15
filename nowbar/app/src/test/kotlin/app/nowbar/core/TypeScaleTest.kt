package app.nowbar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TypeScaleTest {
    private fun input(w: Float, h: Float, fontScale: Float = 1f, home: Boolean = true) = ScaleInput(
        widthDp = w,
        heightDp = h,
        fontScale = fontScale,
        timeText = "00:00",
        showSeconds = false,
        dateLadder = listOf("Tuesday, 15 December 2026", "Tuesday, 15 December", "Tue, 15 Dec", "15/12/26"),
        tempText = "7°",
        city = "Leeds",
        condition = "Cloudy",
        hiLo = "H 9°  L 3°",
        homeTime = if (home) "00:00 Wed" else null,
        homeLabel = if (home) "New York" else null,
    )

    @Test fun `4x1 uses T=36 with the hierarchy ratios`() {
        val p = TypeScale.plan(input(290f, 80f))
        assertTrue(p.fits)
        assertFalse(p.tall)
        assertEquals(36f, p.timeSp)
        assertEquals(0.55f * 36, p.tempSp, 0.01f)
        assertEquals(0.36f * 36, p.smallSp, 0.01f)
        assertEquals(0.32f * 36, p.homeSp, 0.01f)
    }

    @Test fun `hierarchy holds at every size`() {
        listOf(130f to 60f, 200f to 64f, 290f to 80f, 360f to 96f, 290f to 170f).forEach { (w, h) ->
            val p = TypeScale.plan(input(w, h))
            assertTrue("time > temp at $w x $h", p.timeSp > p.tempSp)
            assertTrue("temp >= small at $w x $h", p.tempSp >= p.smallSp)
            assertTrue("small >= home at $w x $h", p.smallSp >= p.homeSp)
            assertTrue("min legible size at $w x $h", p.homeSp >= TypeScale.MIN_SMALL_SP)
        }
    }

    @Test fun `5x1 keeps everything`() {
        val p = TypeScale.plan(input(360f, 96f))
        assertTrue(p.fits)
        assertEquals(44f, p.timeSp)
        assertTrue(p.showHome)
        assertEquals("Leeds", p.city)
    }

    @Test fun `narrow sizes drop date length before the home label`() {
        val p = TypeScale.plan(input(200f, 64f))
        assertTrue(p.fits)
        assertTrue(p.dateIndex > 0)
    }

    @Test fun `2x1 keeps the time and temperature`() {
        val p = TypeScale.plan(input(130f, 60f))
        assertTrue(p.timeSp >= TypeScale.MIN_TIME_SP)
        assertNull(p.city)
        assertFalse(p.showHome)
    }

    @Test fun `tall layouts show high-low`() {
        val p = TypeScale.plan(input(290f, 170f))
        assertTrue(p.tall)
        assertTrue(p.fits)
        assertTrue(p.showHiLo)
        assertTrue(p.timeSp > 50f)
    }

    @Test fun `bigger system font drops things sooner rather than overflowing`() {
        val normal = TypeScale.plan(input(290f, 80f, fontScale = 1f))
        val big = TypeScale.plan(input(290f, 80f, fontScale = 1.4f))
        assertTrue(big.fits)
        val shown = { p: LayoutPlan -> listOf(p.showHome, p.showHomeLabel, p.city != null, p.dateIndex == 0).count { it } }
        assertTrue(shown(big) <= shown(normal))
    }

    @Test fun `city is shortened with an ellipsis before it is hidden`() {
        val long = input(250f, 70f).copy(city = "Llanfairpwllgwyngyll", condition = null, homeTime = null, homeLabel = null)
        val p = TypeScale.plan(long)
        val city = p.city
        if (city != null && city != long.city) assertTrue(city.endsWith("…"))
    }
}
