package app.root.youtubeadblock;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import io.github.libxposed.api.XposedModule;

public class YouTubeAdblock extends XposedModule {
    private static final String TAG = "YouTubeAdblock";

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        String pkg = param.getPackageName();
        try {
            DexSearch.Result found = findTargets(param.getApplicationInfo());
            ClassLoader cl = param.getClassLoader();
            if (found.client != null) {
                run(pkg, "client spoof", () -> spoofClient(cl, found.client));
            } else {
                log(Log.WARN, TAG, "client-context constructor not found in " + pkg);
            }
            for (int i = 0; i < found.adTriggers.length; i++) {
                DexSearch.AdTriggers target = found.adTriggers[i];
                if (target != null) {
                    run(pkg, "ad slots " + (i + 1), () -> blockAdSlots(cl, target));
                } else {
                    log(Log.WARN, TAG, "ad trigger method " + (i + 1) + " not found in " + pkg);
                }
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "skipped " + pkg, t);
        }
    }

    private interface Step {
        void apply() throws Throwable;
    }

    private void run(String pkg, String what, Step step) {
        try {
            step.apply();
            log(Log.INFO, TAG, what + " hooked in " + pkg);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, what + " skipped in " + pkg, t);
        }
    }

    private void spoofClient(ClassLoader cl, DexSearch.Client target) throws Exception {
        Class<?> owner = cl.loadClass(target.constructorClass);
        for (Constructor<?> c : owner.getDeclaredConstructors()) {
            deoptimize(c);
        }
        Method check = cl.loadClass(target.checkClass).getDeclaredMethod(target.checkMethod, Context.class);
        String ownerName = owner.getName();
        hook(check).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            return calledFrom(ownerName) ? Boolean.TRUE : result;
        });
    }

    // Fired ad triggers are never turned into ad slots, so no ad or Premium promo starts playing.
    private void blockAdSlots(ClassLoader cl, DexSearch.AdTriggers target) throws Exception {
        for (Method m : cl.loadClass(target.className).getDeclaredMethods()) {
            if (!m.getName().equals(target.method) || m.getReturnType() != void.class
                    || m.getParameterCount() != target.params.length) continue;
            Class<?>[] types = m.getParameterTypes();
            boolean same = true;
            for (int i = 0; i < types.length; i++) same &= types[i].getName().equals(target.params[i]);
            if (!same) continue;
            hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> null);
            return;
        }
        throw new NoSuchMethodException(target.className + "." + target.method);
    }

    private static boolean calledFrom(String constructorClass) {
        StackTraceElement[] frames = new Throwable().getStackTrace();
        for (StackTraceElement frame : frames) {
            if (frame.getMethodName().equals("<init>") && frame.getClassName().equals(constructorClass)) {
                return true;
            }
        }
        return false;
    }

    // Scanning takes a moment, so the result (found or not) is cached per APK in YouTube's cache folder.
    private static DexSearch.Result findTargets(ApplicationInfo app) throws Exception {
        File apk = new File(app.sourceDir);
        String key = "v3|" + apk.getPath() + "|" + apk.length() + "|" + apk.lastModified();
        File cache = new File(app.dataDir, "cache/youtube-adblock");
        try {
            String[] lines = new String(Files.readAllBytes(cache.toPath()), StandardCharsets.UTF_8).split("\n", -1);
            if (lines.length == 2 + DexSearch.AD_TRIGGER_MARKERS.length && lines[0].equals(key)) {
                DexSearch.Result cached = new DexSearch.Result();
                String[] c = lines[1].split(" ");
                if (c.length == 3) cached.client = new DexSearch.Client(c[0], c[1], c[2]);
                for (int i = 0; i < cached.adTriggers.length; i++) {
                    String[] a = lines[2 + i].split(" ");
                    if (a.length >= 2) {
                        cached.adTriggers[i] = new DexSearch.AdTriggers(a[0], a[1], Arrays.copyOfRange(a, 2, a.length));
                    }
                }
                return cached;
            }
        } catch (Exception ignored) {
        }
        DexSearch.Result found = DexSearch.find(app.sourceDir);
        StringBuilder text = new StringBuilder(key).append('\n');
        DexSearch.Client c = found.client;
        if (c != null) text.append(c.constructorClass).append(' ').append(c.checkClass).append(' ').append(c.checkMethod);
        for (DexSearch.AdTriggers a : found.adTriggers) {
            text.append('\n');
            if (a != null) text.append(a.className).append(' ').append(a.method).append(' ').append(String.join(" ", a.params));
        }
        try {
            Files.write(cache.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        return found;
    }
}
