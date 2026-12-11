package app.root.hdmi169;

import android.app.Application;
import android.app.Instrumentation;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

public class HdmiAspect extends XposedModule {
    private static final String TAG = "HdmiAspect";
    private static final String SETTING_RESTORE = "app_root_hdmi169_restore";
    private static final int TYPE_EXTERNAL = 2;
    private static final String RESET = "reset";
    private static final long BOOT_GRACE_MS = 60_000;

    private HookHandle startHook;
    private DisplayManager displays;
    private boolean connected;
    private boolean plugged;
    private long startedAt;

    // Android reapplies a saved forced size at boot; not saving it means no restart can keep 16:9.
    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        ClassLoader cl = param.getClassLoader();
        try {
            Class<?> settings = cl.loadClass("com.android.server.wm.DisplayWindowSettings");
            Field service = settings.getDeclaredField("mService");
            service.setAccessible(true);
            int hooked = 0;
            for (Method m : settings.getDeclaredMethods()) {
                if (m.getReturnType() != void.class || !m.getName().equals("setForcedSize")) continue;
                hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                    if (displayId(chain.getArg(0)) != Display.DEFAULT_DISPLAY) return chain.proceed();
                    String before = sizeBefore(service.get(chain.getThisObject()));
                    if (before == null) return chain.proceed();
                    String value = chain.getArg(1) + "x" + chain.getArg(2);
                    return value.equals(RESET.equals(before) ? "0x0" : before) ? chain.proceed() : null;
                });
                hooked++;
            }
            if (hooked == 0) log(Log.WARN, TAG, "no save hook; a crash could keep 16:9");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "save hook skipped; a crash could keep 16:9", t);
        }
        // The cutout lies outside the letterboxed 16:9 picture but would still be reported at its top edge.
        try {
            Class<?> displayContent = cl.loadClass("com.android.server.wm.DisplayContent");
            Field wmService = findField(displayContent, "mWmService");
            Method load = displayContent.getDeclaredMethod("loadDisplayCutout", int.class, int.class);
            hook(load).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                int w = (int) chain.getArg(0);
                int h = (int) chain.getArg(1);
                // Only a 16:9 size reads the setting, so boot (never 16:9) never touches the settings provider.
                if (Math.abs(Math.max(w, h) * 9 - Math.min(w, h) * 16) > 16
                        || displayId(chain.getThisObject()) != Display.DEFAULT_DISPLAY) return chain.proceed();
                String before = sizeBefore(wmService.get(chain.getThisObject()));
                if (before == null || (w + "x" + h).equals(before)) return chain.proceed();
                log(Log.INFO, TAG, "no cutout at " + w + "x" + h);
                return null;
            });
            // ART inlines this small method into its caller, where the hook alone never runs.
            int deoptimized = 0;
            for (Method m : displayContent.getDeclaredMethods()) {
                if (m.getName().equals("updateBaseDisplayMetrics") && deoptimize(m)) deoptimized++;
            }
            if (deoptimized == 0) log(Log.WARN, TAG, "updateBaseDisplayMetrics not deoptimized; the cutout may stay");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "cutout hook skipped", t);
        }
    }

    private static String sizeBefore(Object wm) throws Exception {
        Context context = (Context) findField(wm.getClass(), "mContext").get(wm);
        String record = Settings.Global.getString(context.getContentResolver(), SETTING_RESTORE);
        String[] fields = record == null ? null : record.split(",");
        return fields != null && fields.length == 2 ? fields[0] : null;
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static int displayId(Object displayContent) throws Exception {
        return findField(displayContent.getClass(), "mDisplayId").getInt(displayContent);
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage() || !"com.android.systemui".equals(param.getPackageName())) return;
        try {
            Method onCreate = Instrumentation.class.getDeclaredMethod("callApplicationOnCreate", Application.class);
            startHook = hook(onCreate).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                start((Application) chain.getArg(0));
                return result;
            });
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "skipped", t);
        }
    }

    private void start(Context context) {
        if (displays != null) return;
        startHook.unhook();
        try {
            displays = context.getSystemService(DisplayManager.class);
            startedAt = SystemClock.uptimeMillis();
            connected = externalDisplaySize() != null;
            Handler main = new Handler(Looper.getMainLooper());
            displays.registerDisplayListener(new DisplayManager.DisplayListener() {
                @Override
                public void onDisplayAdded(int displayId) {
                    connectionChanged(context);
                }

                @Override
                public void onDisplayRemoved(int displayId) {
                    connectionChanged(context);
                }

                @Override
                public void onDisplayChanged(int displayId) {
                    if (displayId != Display.DEFAULT_DISPLAY) connectionChanged(context);
                }
            }, main);
            // A forced size is saved and reapplied at boot before any module loads: undo it first.
            BroadcastReceiver shutdown = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    try {
                        plugged = false;
                        update(c);
                    } catch (Throwable t) {
                        log(Log.ERROR, TAG, "shutdown restore failed", t);
                    }
                }
            };
            IntentFilter shutdownFilter = new IntentFilter(Intent.ACTION_SHUTDOWN);
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(shutdown, shutdownFilter, null, main, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(shutdown, shutdownFilter, null, main);
            }
            update(context);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not start", t);
        }
    }

    private void connectionChanged(Context context) {
        try {
            boolean now = externalDisplaySize() != null;
            if (now != connected) {
                connected = now;
                plugged = now && SystemClock.uptimeMillis() - startedAt > BOOT_GRACE_MS;
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not read displays", t);
        }
        update(context);
    }

    private void update(Context context) {
        try {
            ContentResolver settings = context.getContentResolver();
            Object wm = Class.forName("android.view.WindowManagerGlobal")
                    .getMethod("getWindowManagerService").invoke(null);
            Point initial = displaySize(wm, "getInitialDisplaySize");
            Point base = displaySize(wm, "getBaseDisplaySize");
            String stored = Settings.Global.getString(settings, SETTING_RESTORE);
            String[] saved = stored == null ? null : stored.split(",");
            if (saved != null && saved.length != 2) {
                Settings.Global.putString(settings, SETTING_RESTORE, null);
                return;
            }
            boolean want = plugged && externalDisplaySize() != null;

            if (want) {
                if (saved != null) return;
                String before = base.equals(initial) ? RESET : base.x + "x" + base.y;
                Point target = sixteenByNine(base, initial);
                Settings.Global.putString(settings, SETTING_RESTORE, before + "," + target.x + "x" + target.y);
                setSize(wm, target);
                Point applied = displaySize(wm, "getBaseDisplaySize");
                Settings.Global.putString(settings, SETTING_RESTORE, before + "," + applied.x + "x" + applied.y);
                log(Log.INFO, TAG, "screen set to " + applied.x + "x" + applied.y);
            } else if (saved != null) {
                if (base.equals(parse(saved[1]))) {
                    if (RESET.equals(saved[0])) {
                        wm.getClass().getMethod("clearForcedDisplaySize", int.class).invoke(wm, Display.DEFAULT_DISPLAY);
                    } else {
                        setSize(wm, parse(saved[0]));
                    }
                }
                Settings.Global.putString(settings, SETTING_RESTORE, null);
                log(Log.INFO, TAG, "screen restored");
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not change the screen size", t);
        }
    }

    private static Point displaySize(Object wm, String getter) throws Exception {
        Point size = new Point();
        wm.getClass().getMethod(getter, int.class, Point.class).invoke(wm, Display.DEFAULT_DISPLAY, size);
        return size;
    }

    private static void setSize(Object wm, Point size) throws Exception {
        wm.getClass().getMethod("setForcedDisplaySize", int.class, int.class, int.class)
                .invoke(wm, Display.DEFAULT_DISPLAY, size.x, size.y);
    }

    private static Point parse(String size) {
        String[] parts = size.split("x");
        return new Point(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
    }

    private Point externalDisplaySize() throws Exception {
        Method getType = Display.class.getMethod("getType");
        for (Display d : displays.getDisplays()) {
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY && (int) getType.invoke(d) == TYPE_EXTERNAL) {
                Display.Mode mode = d.getMode();
                if (Math.min(mode.getPhysicalWidth(), mode.getPhysicalHeight()) < 200) continue;
                return new Point(mode.getPhysicalWidth(), mode.getPhysicalHeight());
            }
        }
        return null;
    }

    private static Point sixteenByNine(Point from, Point initial) {
        int shortSide = Math.min(from.x, from.y);
        int longSide = Math.max(from.x, from.y);
        if (shortSide * 16 / 9 <= longSide) longSide = shortSide * 16 / 9;
        else shortSide = longSide * 9 / 16;
        return initial.x < initial.y ? new Point(shortSide, longSide) : new Point(longSide, shortSide);
    }
}
