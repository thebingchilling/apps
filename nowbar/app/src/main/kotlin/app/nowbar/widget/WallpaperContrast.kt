package app.nowbar.widget

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import app.nowbar.core.WallpaperSample

/**
 * Reads the system's colour hints for the home-screen wallpaper. Needs no permission. Apps
 * can't see which part of the wallpaper sits behind the widget, so this judges the whole one.
 */
object WallpaperContrast {
    fun sample(context: Context): WallpaperSample? {
        val colors = runCatching {
            WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        }.getOrNull() ?: return null
        val hints = colors.colorHints
        return WallpaperSample(
            supportsDarkText = (hints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0,
            hintsKnown = hints != 0,
            primaryLuminance = colors.primaryColor.luminance().toDouble(),
        )
    }
}
