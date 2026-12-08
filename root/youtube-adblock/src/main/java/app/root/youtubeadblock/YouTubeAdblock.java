package app.root.youtubeadblock;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import io.github.libxposed.api.XposedModule;

public class YouTubeAdblock extends XposedModule {
    private static final String TAG = "YouTubeAdblock";

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        try {
            ApplicationInfo app = param.getApplicationInfo();
            DexSearch.Target target = findTarget(app);
            if (target == null) {
                log(Log.WARN, TAG, "client-context constructor not found in " + param.getPackageName() + "; nothing hooked");
                return;
            }
            install(param.getClassLoader(), target);
            log(Log.INFO, TAG, "spoofing " + param.getPackageName() + " via " + target.checkClass + "." + target.checkMethod);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "skipped " + param.getPackageName(), t);
        }
    }

    private void install(ClassLoader cl, DexSearch.Target target) throws Exception {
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

    private static boolean calledFrom(String constructorClass) {
        StackTraceElement[] frames = new Throwable().getStackTrace();
        for (int i = 0; i < Math.min(frames.length, 16); i++) {
            if (frames[i].getMethodName().equals("<init>") && frames[i].getClassName().equals(constructorClass)) {
                return true;
            }
        }
        return false;
    }

    // Scanning takes a moment, so the result is cached per APK in YouTube's own cache folder.
    private static DexSearch.Target findTarget(ApplicationInfo app) throws Exception {
        File apk = new File(app.sourceDir);
        String key = apk.getPath() + "|" + apk.length() + "|" + apk.lastModified();
        File cache = new File(app.dataDir, "cache/youtube-adblock");
        try {
            String[] lines = new String(Files.readAllBytes(cache.toPath()), StandardCharsets.UTF_8).split("\n");
            if (lines.length == 4 && lines[0].equals(key)) {
                return new DexSearch.Target(lines[1], lines[2], lines[3]);
            }
        } catch (Exception ignored) {
        }
        DexSearch.Target target = DexSearch.find(app.sourceDir);
        if (target != null) {
            try {
                String text = key + "\n" + target.constructorClass + "\n" + target.checkClass + "\n" + target.checkMethod;
                Files.write(cache.toPath(), text.getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        }
        return target;
    }
}
