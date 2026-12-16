package app.nowbar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        placeLines = listOf("Headingley", "Leeds"),
        placeShort = "Leeds",
        condition = "Cloudy",
        homeTime = if (home) "00:00 Wed" else null,
        homeLabel = if (home) "New York" else null,
    )

    @Test fun `hierarchy holds at every one-row size`() {
        listOf(290f to 80f, 360f to 96f, 430f to 96f).forEach { (w, h) ->
            val p = TypeScale.plan(input(w, h))
            assertTrue("fits at $w x $h", p.fits)
            assertTrue("time > temp at $w x $h", p.timeSp > p.tempSp)
            assertTrue("temp > small at $w x $h", p.tempSp > p.smallSp)
            assertTrue("small >= home at $w x $h", p.smallSp >= p.homeSp)
            assertTrue("min legible size at $w x $h", p.homeSp >= TypeScale.MIN_SMALL_SP)
            assertEquals(TypeScale.TEMP_RATIO * p.timeSp, p.tempSp, 0.01f)
        }
    }

    @Test fun `4x1 keeps all three rows and both place lines`() {
        val p = TypeScale.plan(input(290f, 80f))
        assertTrue(p.dateIndex >= 0)
        assertTrue(p.showHome)
        assertEquals(listOf("Headingley", "Leeds"), p.placeLines)
    }

    @Test fun `5x1 has a larger clock than 4x1`() {
        assertTrue(TypeScale.plan(input(360f, 96f)).timeSp > TypeScale.plan(input(290f, 80f)).timeSp)
    }

    @Test fun `a larger font drops rows rather than shrinking the clock past 80 percent`() {
        val p = TypeScale.plan(input(290f, 80f, fontScale = 1.3f))
        assertTrue(p.fits)
        assertTrue(p.timeSp >= 0.8f * 36f)
    }

    @Test fun `the condition goes before the date is shortened`() {
        val p = TypeScale.plan(input(290f, 80f))
        if (p.dateIndex > 0) assertFalse(p.showCondition)
    }

    @Test fun `a very large font still fits`() {
        assertTrue(TypeScale.plan(input(290f, 80f, fontScale = 2f)).fits)
    }

    @Test fun `without a home zone the place still gets two lines`() {
        val p = TypeScale.plan(input(290f, 80f, home = false))
        assertFalse(p.showHome)
        assertEquals(2, p.placeLines.size)
        assertTrue(p.fits)
    }

    @Test fun `a one-line place stays on one line`() {
        val p = TypeScale.plan(input(290f, 80f).copy(placeLines = listOf("Leeds")))
        assertEquals(listOf("Leeds"), p.placeLines)
    }

    @Test fun `non-Latin rows get room for taller fallback lines`() {
        val latin = TypeScale.plan(input(290f, 80f))
        val japanese = TypeScale.plan(
            input(290f, 80f).copy(
                dateLadder = listOf("2026年12月15日火曜日", "12月15日(火)"),
                placeLines = listOf("中区", "横浜市"),
                placeShort = "横浜市",
            ),
        )
        assertTrue(japanese.fits)
        assertTrue(japanese.timeSp < latin.timeSp)
        assertEquals(2, japanese.placeLines.size)
    }

    @Test fun `only Latin text counts as in the font`() {
        assertTrue(TypeScale.inFont("Tuesday, 15 December · Zürich"))
        assertFalse(TypeScale.inFont("Москва"))
        assertFalse(TypeScale.inFont("横浜市"))
    }
}
