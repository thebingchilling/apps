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
        placeLadder = listOf("Headingley, Leeds", "Leeds"),
        condition = "Cloudy",
        homeTime = if (home) "00:00 Wed" else null,
        homeLabel = if (home) "New York" else null,
    )

    @Test fun `4x1 uses T=36 with the hierarchy ratios`() {
        val p = TypeScale.plan(input(290f, 80f))
        assertTrue(p.fits)
        assertEquals(36f, p.timeSp)
        assertEquals(TypeScale.TEMP_RATIO * 36, p.tempSp, 0.01f)
        assertEquals(maxOf(TypeScale.SMALL_RATIO * 36, TypeScale.MIN_SMALL_SP), p.smallSp, 0.01f)
        assertEquals(maxOf(TypeScale.HOME_RATIO * 36, TypeScale.MIN_SMALL_SP), p.homeSp, 0.01f)
    }

    @Test fun `hierarchy holds at every one-row size`() {
        listOf(290f to 80f, 360f to 96f, 430f to 96f).forEach { (w, h) ->
            val p = TypeScale.plan(input(w, h))
            assertTrue("time > temp at $w x $h", p.timeSp > p.tempSp)
            assertTrue("temp > small at $w x $h", p.tempSp > p.smallSp)
            assertTrue("small >= home at $w x $h", p.smallSp >= p.homeSp)
            assertTrue("min legible size at $w x $h", p.homeSp >= TypeScale.MIN_SMALL_SP)
        }
    }

    @Test fun `4x1 keeps the home clock and a place`() {
        val p = TypeScale.plan(input(290f, 80f))
        assertTrue(p.showHome)
        assertTrue(p.place != null)
    }

    @Test fun `5x1 shows the detailed place`() {
        val p = TypeScale.plan(input(360f, 96f))
        assertTrue(p.fits)
        assertEquals(44f, p.timeSp)
        assertTrue(p.showHome)
        assertEquals("Headingley, Leeds", p.place)
    }

    @Test fun `the place falls back to its short form before it is cut`() {
        val p = TypeScale.plan(input(290f, 80f))
        val place = p.place
        if (place != null && place != "Headingley, Leeds") {
            assertTrue(place == "Leeds" || place.endsWith("…"))
        }
    }

    @Test fun `the condition goes before the date is shortened`() {
        val p = TypeScale.plan(input(290f, 80f))
        if (p.dateIndex > 0) assertFalse(p.showCondition)
    }

    @Test fun `bigger system font drops things sooner rather than overflowing`() {
        val normal = TypeScale.plan(input(290f, 80f, fontScale = 1f))
        val big = TypeScale.plan(input(290f, 80f, fontScale = 1.4f))
        assertTrue(big.fits)
        val shown = { p: LayoutPlan -> listOf(p.showHome, p.showHomeLabel, p.place != null, p.dateIndex == 0).count { it } }
        assertTrue(shown(big) <= shown(normal))
    }

    @Test fun `without a home zone nothing is reserved for it`() {
        val p = TypeScale.plan(input(290f, 80f, home = false))
        assertFalse(p.showHome)
        assertTrue(p.fits)
    }

    @Test fun `a long place is shortened with an ellipsis before it is hidden`() {
        val long = input(290f, 80f).copy(placeLadder = listOf("Llanfairpwllgwyngyll"), condition = null)
        val p = TypeScale.plan(long)
        val place = p.place
        if (place != null && place != "Llanfairpwllgwyngyll") assertTrue(place.endsWith("…"))
        assertNull(TypeScale.plan(long.copy(placeLadder = emptyList())).place)
    }
}
