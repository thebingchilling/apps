package io.github.titaniumlock;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;
import java.security.GeneralSecurityException;

final class Store {
    private static final String HASH = "hash";
    private static final String DIGITS = "digits";
    private static final String FAILURES = "failures";
    private static final String WAIT_UNTIL = "wait_until";
    private static final String BOOT = "boot";

    private final Context context;
    private final SharedPreferences prefs;

    Store(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("titanium_lock", Context.MODE_PRIVATE);
    }

    /** True if any lock data exists, so partly damaged data asks for a passcode instead of setup. */
    boolean isSet() {
        return !prefs.getAll().isEmpty();
    }

    boolean save(char[] passcode) throws GeneralSecurityException {
        return prefs.edit().clear().putString(HASH, Passcode.hash(passcode))
                .putBoolean(DIGITS, Passcode.isDigits(passcode)).commit();
    }

    /** False for a passcode from before the number pad, which may need letters to type. */
    boolean isDigits() {
        return prefs.getBoolean(DIGITS, false);
    }

    synchronized boolean check(char[] passcode) {
        if (waitMs() > 0) return false;
        // Count the attempt before checking it, so killing the app can't avoid the count.
        int failures = prefs.getInt(FAILURES, 0) + 1;
        boolean counted =
                prefs.edit()
                        .putInt(FAILURES, failures)
                        .putInt(BOOT, bootCount())
                        .putLong(
                                WAIT_UNTIL,
                                SystemClock.elapsedRealtime() + Passcode.delayAfter(failures))
                        .commit();
        if (!counted || !Passcode.matches(passcode, prefs.getString(HASH, ""))) return false;
        prefs.edit()
                .remove(FAILURES)
                .remove(BOOT)
                .remove(WAIT_UNTIL)
                .putBoolean(DIGITS, Passcode.isDigits(passcode))
                .commit();
        return true;
    }

    /** Time left before another attempt. Uses time since boot, so changing the clock has no effect. */
    synchronized long waitMs() {
        long delay = Passcode.delayAfter(prefs.getInt(FAILURES, 0));
        if (delay == 0) return 0;
        long now = SystemClock.elapsedRealtime();
        if (prefs.getInt(BOOT, -1) != bootCount()) {
            prefs.edit().putInt(BOOT, bootCount()).putLong(WAIT_UNTIL, now + delay).commit();
        }
        return Math.max(0, prefs.getLong(WAIT_UNTIL, 0) - now);
    }

    private int bootCount() {
        return Settings.Global.getInt(
                context.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }
}
