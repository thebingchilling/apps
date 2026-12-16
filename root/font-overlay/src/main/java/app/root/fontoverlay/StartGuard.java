package app.root.fontoverlay;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** Skips the fonts after repeated early deaths, before Android's crash recovery reacts to System UI. */
final class StartGuard {
    private static final int LIMIT = 3;
    private static final long SETTLED_MS = 60_000;

    private StartGuard() {
    }

    static boolean enter(ApplicationInfo info, String fingerprint) {
        if (info == null || info.deviceProtectedDataDir == null) return true;
        File file = new File(info.deviceProtectedDataDir,
                "font-overlay-" + Application.getProcessName().replace(':', '_'));
        int count = 0;
        try {
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            if (lines.size() == 2 && lines.get(0).equals(fingerprint)) count = Integer.parseInt(lines.get(1));
        } catch (IOException | RuntimeException ignored) {
        }
        if (count >= LIMIT) return false;
        write(file, fingerprint, count + 1);
        new Handler(Looper.getMainLooper()).postDelayed(() -> write(file, fingerprint, 0), SETTLED_MS);
        return true;
    }

    private static void write(File file, String fingerprint, int count) {
        try {
            Files.write(file.toPath(), (fingerprint + "\n" + count + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException ignored) {
        }
    }
}
