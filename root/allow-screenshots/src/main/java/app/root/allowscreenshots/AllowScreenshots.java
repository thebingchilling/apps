package app.root.allowscreenshots;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

import io.github.libxposed.api.XposedModule;

public class AllowScreenshots extends XposedModule {
    private static final String TAG = "AllowScreenshots";
    private static final String SYSTEMUI = "com.android.systemui";
    private static final String[] SCREEN_CAPTURE_CLASSES = {
            "android.window.ScreenCaptureInternal",
            "android.window.ScreenCapture",
            "android.view.SurfaceControl",
    };
    private static final int VIRTUAL_DISPLAY_FLAG_SECURE = 1 << 2;

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        ClassLoader cl = param.getClassLoader();
        run("deoptimize", () -> deoptimizeSurfaceCallers(cl));
        run("WindowState", () -> hookWindowState(cl));
        run("screen capture", () -> hookScreenCapture(cl));
        run("ScreenshotHardwareBuffer", () -> hookScreenshotHardwareBuffer(cl));
        run("screen recording", () -> hookScreenRecording(cl));
        if (Build.VERSION.SDK_INT >= 34) {
            run("screenshot detection", () -> hookScreenshotDetection(cl));
        } else {
            run("blackout permission", () -> hookBlackoutPermission(cl));
        }
        runIfPresent("One UI", () -> hookAll(cl, "com.android.server.wm.WmScreenshotController", "canBeScreenshotTarget", true));
        runIfPresent("HyperOS", () -> hookAll(cl, "com.android.server.wm.WindowManagerServiceImpl", "notAllowCaptureDisplay", false));
        runIfPresent("ColorOS", () -> hookAll(cl, "com.android.server.wm.OplusLongshotMainWindow", "hasSecure", false));
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage() || !SYSTEMUI.equals(param.getPackageName())) return;
        if (Build.VERSION.SDK_INT < 34) {
            run("SystemUI screen capture", () -> hookScreenCapture(param.getClassLoader()));
        }
    }

    // Callers that set the surface's secure flag get the real answer (screen sharing and Android 15+
    // sensitive-content protection rely on it); only the screenshot checks are told false.
    private void hookWindowState(ClassLoader cl) throws Exception {
        Class<?> windowState = cl.loadClass("com.android.server.wm.WindowState");
        ClassLoader serverCl = windowState.getClassLoader();
        protect(windowState.getDeclaredMethod("isSecureLocked"))
                .intercept(chain -> settingSurfaceSecure(serverCl) ? chain.proceed() : false);
    }

    private static boolean settingSurfaceSecure(ClassLoader serverCl) {
        if (Build.VERSION.SDK_INT >= 34) {
            return StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE)
                    .walk(frames -> frames.anyMatch(f -> f.getDeclaringClass().getClassLoader() == serverCl
                            && isSurfaceSecureCaller(f.getMethodName())));
        }
        for (StackTraceElement f : new Throwable().getStackTrace()) {
            if (f.getClassName().startsWith("com.android.server.wm.") && isSurfaceSecureCaller(f.getMethodName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSurfaceSecureCaller(String method) {
        return method.equals("setInitialSurfaceControlProperties") || method.equals("createSurfaceLocked")
                || method.equals("relayoutWindow") || method.equals("refreshSecureSurfaceState")
                || method.equals("refreshImeSecureFlag");
    }

    private void hookScreenCapture(ClassLoader cl) throws Exception {
        int hooked = 0;
        for (String name : SCREEN_CAPTURE_CLASSES) {
            Class<?> capture;
            Class<?> args;
            try {
                capture = cl.loadClass(name);
                args = cl.loadClass(name + "$CaptureArgs");
            } catch (ClassNotFoundException e) {
                continue;
            }
            Field policy = findField(args, "mSecureContentPolicy");
            Field secureLayers = policy == null ? findField(args, "mCaptureSecureLayers") : null;
            if (policy == null && secureLayers == null) continue;
            for (Method m : capture.getDeclaredMethods()) {
                if (!m.getName().equals("nativeCaptureDisplay") && !m.getName().equals("nativeCaptureLayers")) continue;
                protect(m).intercept(chain -> {
                    Object captureArgs = chain.getArg(0);
                    if (policy != null) policy.setInt(captureArgs, 1);
                    else secureLayers.setBoolean(captureArgs, true);
                    return chain.proceed();
                });
                hooked++;
            }
            if (hooked > 0) return;
        }
        throw new NoSuchMethodException("no screen capture method found");
    }

    private void hookScreenshotHardwareBuffer(ClassLoader cl) throws Exception {
        for (String name : SCREEN_CAPTURE_CLASSES) {
            try {
                Class<?> buffer = cl.loadClass(name + "$ScreenshotHardwareBuffer");
                protect(buffer.getDeclaredMethod("containsSecureLayers")).intercept(chain -> false);
                return;
            } catch (ClassNotFoundException | NoSuchMethodException ignored) {
            }
        }
        throw new ClassNotFoundException("ScreenshotHardwareBuffer");
    }

    // Preinstalled only: covers every brand's own recorder, keeps third-party screen shares blocked.
    private void hookScreenRecording(ClassLoader cl) throws Exception {
        Class<?> adapter = cl.loadClass("com.android.server.display.VirtualDisplayAdapter");
        Class<?> surface = cl.loadClass("android.view.Surface");
        Method getContext = adapter.getSuperclass().getDeclaredMethod("getContext");
        getContext.setAccessible(true);
        int hooked = 0;
        for (Method m : adapter.getDeclaredMethods()) {
            Class<?>[] types = m.getParameterTypes();
            if (!m.getName().equals("createVirtualDisplayLocked") || types.length < 7
                    || types[3] != String.class) continue;
            int flagsAt = -1;
            for (int i = 0; i + 1 < types.length; i++) {
                if (types[i] == surface && types[i + 1] == int.class) flagsAt = i + 1;
            }
            if (flagsAt < 0) continue;
            int flags = flagsAt;
            protect(m).intercept(chain -> {
                Object owner = chain.getArg(3);
                boolean secure = owner instanceof String
                        && preinstalled((Context) getContext.invoke(chain.getThisObject()), (String) owner, (int) chain.getArg(2));
                log(Log.INFO, TAG, "virtual display by " + owner + " (projection " + (chain.getArg(1) != null)
                        + ", flags " + chain.getArg(flags) + "): " + (secure ? "made secure" : "left as is"));
                if (!secure) return chain.proceed();
                Object[] args = chain.getArgs().toArray();
                args[flags] = (int) args[flags] | VIRTUAL_DISPLAY_FLAG_SECURE;
                return chain.proceed(args);
            });
            hooked++;
        }
        if (hooked == 0) throw new NoSuchMethodException("VirtualDisplayAdapter.createVirtualDisplayLocked");
    }

    private static boolean preinstalled(Context context, String pkg, int uid) {
        long token = Binder.clearCallingIdentity();
        try {
            PackageManager pm = context.getPackageManager();
            String[] owners = pm.getPackagesForUid(uid);
            return owners != null && Arrays.asList(owners).contains(pkg)
                    && (pm.getApplicationInfo(pkg, 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Exception e) {
            return false;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private void hookScreenshotDetection(ClassLoader cl) throws Exception {
        Class<?> atms = cl.loadClass("com.android.server.wm.ActivityTaskManagerService");
        Method register = atms.getDeclaredMethod("registerScreenCaptureObserver",
                cl.loadClass("android.os.IBinder"), cl.loadClass("android.app.IScreenCaptureObserver"));
        protect(register).intercept(chain -> null);
    }

    private void hookBlackoutPermission(ClassLoader cl) throws Exception {
        Class<?> ams = cl.loadClass("com.android.server.am.ActivityManagerService");
        Method check = ams.getDeclaredMethod("checkPermission", String.class, int.class, int.class);
        protect(check).intercept(chain -> {
            if (!"android.permission.CAPTURE_BLACKOUT_CONTENT".equals(chain.getArg(0))) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            args[0] = "android.permission.READ_FRAME_BUFFER";
            return chain.proceed(args);
        });
    }

    // ART can inline isSecureLocked into these callers, which would skip the hook.
    private void deoptimizeSurfaceCallers(ClassLoader cl) throws Exception {
        deoptimizeAll(cl.loadClass("com.android.server.wm.WindowStateAnimator"), "createSurfaceLocked");
        deoptimizeAll(cl.loadClass("com.android.server.wm.WindowManagerService"), "relayoutWindow");
        for (int i = 0; i < 20; i++) {
            deoptimizeIfPresent(cl, "com.android.server.wm.RootWindowContainer$$ExternalSyntheticLambda" + i, "accept");
            deoptimizeIfPresent(cl, "com.android.server.wm.DisplayContent$" + i, "test");
        }
    }

    private void deoptimizeIfPresent(ClassLoader cl, String className, String method) {
        try {
            deoptimizeAll(cl.loadClass(className), method);
        } catch (ClassNotFoundException ignored) {
        }
    }

    private void deoptimizeAll(Class<?> clazz, String name) {
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.getName().equals(name)) deoptimize(m);
        }
    }

    private void hookAll(ClassLoader cl, String className, String method, boolean result) throws ClassNotFoundException {
        for (Method m : cl.loadClass(className).getDeclaredMethods()) {
            if (m.getName().equals(method) && m.getReturnType() == boolean.class) {
                protect(m).intercept(chain -> result);
            }
        }
    }

    private HookBuilder protect(Method method) {
        return hook(method).setExceptionMode(ExceptionMode.PROTECTIVE);
    }

    private static Field findField(Class<?> clazz, String name) {
        try {
            Field f = clazz.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) {
            return null;
        }
    }

    private interface Step {
        void apply() throws Throwable;
    }

    private void run(String what, Step step) {
        try {
            step.apply();
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "skipped " + what, t);
        }
    }

    private void runIfPresent(String what, Step step) {
        try {
            step.apply();
        } catch (ClassNotFoundException ignored) {
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "skipped " + what, t);
        }
    }
}
