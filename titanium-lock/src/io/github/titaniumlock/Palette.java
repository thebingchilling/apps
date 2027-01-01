package io.github.titaniumlock;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;

/** Material 3 colours: the device's own on Android 12 and up, Material's defaults before that. */
final class Palette {
    final boolean dark;
    final int surface;
    final int onSurface;
    final int onSurfaceVariant;
    final int key;
    final int primary;
    final int onPrimary;
    final int tonal;
    final int onTonal;

    Palette(Context context) {
        // The system's setting, because Titanium can override dark mode for its own screens.
        int mode = Resources.getSystem().getConfiguration().uiMode;
        dark = (mode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (Build.VERSION.SDK_INT < 31) {
            surface = dark ? 0xFF141218 : 0xFFFEF7FF;
            onSurface = dark ? 0xFFE6E0E9 : 0xFF1D1B20;
            onSurfaceVariant = dark ? 0xFFCAC4D0 : 0xFF49454F;
            key = dark ? 0xFF2B2930 : 0xFFECE6F0;
            primary = dark ? 0xFFD0BCFF : 0xFF6750A4;
            onPrimary = dark ? 0xFF381E72 : 0xFFFFFFFF;
            tonal = dark ? 0xFF4A4458 : 0xFFE8DEF8;
            onTonal = dark ? 0xFFE8DEF8 : 0xFF1D192B;
            return;
        }
        surface = pick(context, android.R.color.system_neutral1_10, android.R.color.system_neutral1_900);
        onSurface = pick(context, android.R.color.system_neutral1_900, android.R.color.system_neutral1_100);
        onSurfaceVariant =
                pick(context, android.R.color.system_neutral2_700, android.R.color.system_neutral2_200);
        key = pick(context, android.R.color.system_neutral1_100, android.R.color.system_neutral1_800);
        primary = pick(context, android.R.color.system_accent1_600, android.R.color.system_accent1_200);
        onPrimary = pick(context, android.R.color.system_accent1_0, android.R.color.system_accent1_800);
        tonal = pick(context, android.R.color.system_accent2_100, android.R.color.system_accent2_700);
        onTonal = pick(context, android.R.color.system_accent2_900, android.R.color.system_accent2_100);
    }

    private int pick(Context context, int light, int night) {
        return context.getColor(dark ? night : light);
    }
}
