package io.github.titaniumlock;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;

/** Material 3 colours from the device's own palette. */
final class Palette {
    final boolean dark;
    final int surface;
    final int onSurface;
    final int onSurfaceVariant;
    final int field;
    final int primary;
    final int onPrimary;

    Palette(Context context) {
        // The system's setting, because Titanium can override dark mode for its own screens.
        int mode = Resources.getSystem().getConfiguration().uiMode;
        dark = (mode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        surface = pick(context, android.R.color.system_neutral1_10, android.R.color.system_neutral1_900);
        onSurface = pick(context, android.R.color.system_neutral1_900, android.R.color.system_neutral1_100);
        onSurfaceVariant =
                pick(context, android.R.color.system_neutral2_700, android.R.color.system_neutral2_200);
        field = pick(context, android.R.color.system_neutral1_100, android.R.color.system_neutral1_800);
        primary = pick(context, android.R.color.system_accent1_600, android.R.color.system_accent1_200);
        onPrimary = pick(context, android.R.color.system_accent1_0, android.R.color.system_accent1_800);
    }

    private int pick(Context context, int light, int night) {
        return context.getColor(dark ? night : light);
    }
}
