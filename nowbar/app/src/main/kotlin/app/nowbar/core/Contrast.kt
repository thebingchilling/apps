package app.nowbar.core

import kotlin.math.pow

/** LIGHT = white text (for dark wallpapers), DARK = black text (for light wallpapers). */
enum class TextTone { LIGHT, DARK }

enum class TextColorMode { AUTO, WHITE, BLACK, FOLLOW_DARK_MODE }

/** What the system tells us about the wallpaper (WallpaperManager.getWallpaperColors). */
data class WallpaperSample(
    /** HINT_SUPPORTS_DARK_TEXT is set: the system thinks dark text reads well. */
    val supportsDarkText: Boolean,
    /** Any colour hint was set, so [supportsDarkText] = false really means "dark wallpaper". */
    val hintsKnown: Boolean,
    /** Relative luminance (0..1) of the wallpaper's primary colour. */
    val primaryLuminance: Double,
)

object Contrast {
    const val DAY_THRESHOLD = 0.5

    /** In dark mode Samsung dims the wallpaper, so it takes a brighter one to need black text. */
    const val NIGHT_THRESHOLD = 0.65

    fun pickTone(mode: TextColorMode, sample: WallpaperSample?, nightMode: Boolean): TextTone =
        when (mode) {
            TextColorMode.WHITE -> TextTone.LIGHT
            TextColorMode.BLACK -> TextTone.DARK
            TextColorMode.FOLLOW_DARK_MODE -> if (nightMode) TextTone.LIGHT else TextTone.DARK
            TextColorMode.AUTO -> auto(sample, nightMode)
        }

    private fun auto(sample: WallpaperSample?, nightMode: Boolean): TextTone {
        if (sample == null) return TextTone.LIGHT // white + shadow is the safest unknown
        val threshold = if (nightMode) NIGHT_THRESHOLD else DAY_THRESHOLD
        return when {
            sample.supportsDarkText ->
                if (nightMode && sample.primaryLuminance <= NIGHT_THRESHOLD) TextTone.LIGHT else TextTone.DARK
            sample.hintsKnown -> TextTone.LIGHT
            sample.primaryLuminance > threshold -> TextTone.DARK
            else -> TextTone.LIGHT
        }
    }

    // ---- WCAG helpers, used by tests to check the opacity levels stay readable ----

    /** sRGB channel (0..255) to linear. */
    private fun linear(c: Double): Double {
        val s = c / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    /** Relative luminance of a grey level 0..255. */
    fun greyLuminance(level: Double): Double = linear(level)

    /** Grey level of [fg] at [alpha] over [bg] (all 0..255 greys). */
    fun blend(fg: Double, alpha: Double, bg: Double): Double = fg * alpha + bg * (1 - alpha)

    fun contrastRatio(l1: Double, l2: Double): Double {
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }
}
