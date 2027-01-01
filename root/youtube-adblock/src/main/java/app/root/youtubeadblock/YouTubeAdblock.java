package app.root.youtubeadblock;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import io.github.libxposed.api.XposedModule;

public class YouTubeAdblock extends XposedModule {
    private static final String TAG = "YouTubeAdblock";

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        String pkg = param.getPackageName();
        ClassLoader cl = param.getClassLoader();
        DexSearch.Target[] targets;
        try {
            targets = findTargets(param.getApplicationInfo());
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "scan failed in " + pkg, t);
            return;
        }
        for (int i = 0; i < targets.length; i++) {
            String what = i == DexSearch.CAR_CHECK ? "car check" : "ad slots " + i;
            DexSearch.Target target = targets[i];
            if (target == null) {
                log(Log.WARN, TAG, what + " not found in " + pkg);
                continue;
            }
            try {
                if (i == DexSearch.CAR_CHECK) spoofCar(cl, target);
                else blockAdSlots(cl, target);
                log(Log.INFO, TAG, what + " hooked in " + pkg);
            } catch (Throwable t) {
                log(Log.ERROR, TAG, what + " skipped in " + pkg, t);
            }
        }
    }

    // Requests say "Android Automotive" (no ads are sent to cars); everywhere else the app sees a phone.
    private void spoofCar(ClassLoader cl, DexSearch.Target target) throws Exception {
        for (Constructor<?> c : cl.loadClass(target.caller).getDeclaredConstructors()) {
            deoptimize(c);
        }
        Method check = cl.loadClass(target.className).getDeclaredMethod(target.method, Context.class);
        hook(check).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            return calledFrom(target.caller) ? Boolean.TRUE : result;
        });
    }

    // Fired ad triggers never become ad slots, so whatever got through (a Premium promo) never plays.
    private void blockAdSlots(ClassLoader cl, DexSearch.Target target) throws Exception {
        Method enter = cl.loadClass(target.className).getDeclaredMethod(target.method, List.class);
        hook(enter).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> null);
    }

    private static boolean calledFrom(String constructorClass) {
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            if (frame.getMethodName().equals("<init>") && frame.getClassName().equals(constructorClass)) {
                return true;
            }
        }
        return false;
    }

    // Scanning takes a moment, so the result (found or not) is cached per APK in YouTube's cache folder.
    private static DexSearch.Target[] findTargets(ApplicationInfo app) throws Exception {
        File apk = new File(app.sourceDir);
        String key = "v4|" + apk.getPath() + "|" + apk.length() + "|" + apk.lastModified();
        File cache = new File(app.dataDir, "cache/youtube-adblock");
        try {
            String[] lines = new String(Files.readAllBytes(cache.toPath()), StandardCharsets.UTF_8).split("\n", -1);
            if (lines.length == 2 + DexSearch.AD_MARKERS.length && lines[0].equals(key)) {
                DexSearch.Target[] cached = new DexSearch.Target[lines.length - 1];
                for (int i = 0; i < cached.length; i++) {
                    String[] f = lines[i + 1].split(" ");
                    if (f.length == 3) cached[i] = new DexSearch.Target(f[0], f[1], f[2].equals("-") ? null : f[2]);
                }
                return cached;
            }
        } catch (Exception ignored) {
        }
        DexSearch.Target[] found = DexSearch.find(app.sourceDir);
        StringBuilder text = new StringBuilder(key);
        for (DexSearch.Target t : found) {
            text.append('\n');
            if (t != null) text.append(t.className).append(' ').append(t.method).append(' ').append(t.caller == null ? "-" : t.caller);
        }
        try {
            Files.write(cache.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        return found;
    }
}
