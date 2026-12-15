package app.nowbar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastTest {
    private val light = WallpaperSample(supportsDarkText = true, hintsKnown = true, primaryLuminance = 0.8)
    private val dark = WallpaperSample(supportsDarkText = false, hintsKnown = true, primaryLuminance = 0.1)
    private val dimmable = WallpaperSample(supportsDarkText = true, hintsKnown = true, primaryLuminance = 0.55)

    @Test fun `auto picks from the wallpaper hints`() {
        assertEquals(TextTone.DARK, Contrast.pickTone(TextColorMode.AUTO, light, nightMode = false))
        assertEquals(TextTone.LIGHT, Contrast.pickTone(TextColorMode.AUTO, dark, nightMode = false))
    }

    @Test fun `dark mode pushes a mid wallpaper to white text`() {
        assertEquals(TextTone.DARK, Contrast.pickTone(TextColorMode.AUTO, dimmable, nightMode = false))
        assertEquals(TextTone.LIGHT, Contrast.pickTone(TextColorMode.AUTO, dimmable, nightMode = true))
        assertEquals(TextTone.DARK, Contrast.pickTone(TextColorMode.AUTO, light, nightMode = true))
    }

    @Test fun `no hints falls back to brightness, unknown to white`() {
        val noHints = WallpaperSample(false, false, 0.7)
        assertEquals(TextTone.DARK, Contrast.pickTone(TextColorMode.AUTO, noHints, false))
        assertEquals(TextTone.LIGHT, Contrast.pickTone(TextColorMode.AUTO, noHints.copy(primaryLuminance = 0.3), false))
        assertEquals(TextTone.LIGHT, Contrast.pickTone(TextColorMode.AUTO, null, false))
    }

    @Test fun `manual overrides win`() {
        assertEquals(TextTone.LIGHT, Contrast.pickTone(TextColorMode.WHITE, light, false))
        assertEquals(TextTone.DARK, Contrast.pickTone(TextColorMode.BLACK, dark, true))
        assertEquals(TextTone.LIGHT, Contrast.pickTone(TextColorMode.FOLLOW_DARK_MODE, light, true))
        assertEquals(TextTone.DARK, Contrast.pickTone(TextColorMode.FOLLOW_DARK_MODE, dark, false))
    }

    /**
     * Each opacity level (100/100/80/70%) must reach 3:1 against the worst background that tone
     * is used on: white text up to a mid-dark grey, black text down to a mid-light grey.
     */
    @Test fun `opacity levels stay readable without a background`() {
        val worstForWhite = 118.0 // #767676, luminance ~0.18
        val worstForBlack = 188.0 // #BCBCBC, luminance ~0.50
        listOf(1.0, 0.8, 0.7).forEach { alpha ->
            val white = Contrast.blend(255.0, alpha, worstForWhite)
            val black = Contrast.blend(26.0, alpha, worstForBlack)
            val cw = Contrast.contrastRatio(Contrast.greyLuminance(white), Contrast.greyLuminance(worstForWhite))
            val cb = Contrast.contrastRatio(Contrast.greyLuminance(black), Contrast.greyLuminance(worstForBlack))
            assertTrue("white at $alpha: $cw", cw >= 3.0)
            assertTrue("black at $alpha: $cb", cb >= 3.0)
        }
    }
}
