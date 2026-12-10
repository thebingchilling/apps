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
    private static final int USER_CURRENT = -2;
    private static final long BOOT_GRACE_MS = 60_000;

    private HookHandle startHook;
    private DisplayManager displays;
    private Point requested;
    private boolean connected;
    private boolean plugged;
    private long startedAt;

    // Android reapplies a saved forced size at boot; not saving it means no restart can keep 16:9.
    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        try {
            Class<?> settings = param.getClassLoader().loadClass("com.android.server.wm.DisplayWindowSettings");
            Field service = settings.getDeclaredField("mService");
            service.setAccessible(true);
            int hooked = 0;
            for (Method m : settings.getDeclaredMethods()) {
                if (m.getReturnType() != void.class
                        || !(m.getName().equals("setForcedSize") || m.getName().equals("setForcedDensity"))) continue;
                boolean size = m.getName().equals("setForcedSize");
                hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                    if (displayId(chain.getArg(0)) != Display.DEFAULT_DISPLAY) return chain.proceed();
                    Object wm = service.get(chain.getThisObject());
                    Context context = (Context) contextField(wm).get(wm);
                    String record = Settings.Global.getString(context.getContentResolver(), SETTING_RESTORE);
                    String[] before = record == null ? null : record.split(",");
                    if (before == null || before.length != 4) return chain.proceed();
                    // Android stores "not forced" as 0; anything but the values from before stays unsaved.
                    String value = size ? chain.getArg(1) + "x" + chain.getArg(2) : String.valueOf(chain.getArg(1));
                    String unforced = size ? "0x0" : "0";
                    String expected = RESET.equals(before[size ? 0 : 1]) ? unforced : before[size ? 0 : 1];
                    return value.equals(expected) ? chain.proceed() : null;
                });
                hooked++;
            }
            if (hooked < 2) log(Log.WARN, TAG, "only " + hooked + " save hooks; a crash could keep 16:9");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "save hooks skipped; a crash could keep 16:9", t);
        }
    }

    // DisplayContent (Android 12-13 and size) or DisplayInfo (density on 14+).
    private static int displayId(Object display) throws Exception {
        try {
            return display.getClass().getField("displayId").getInt(display);
        } catch (NoSuchFieldException e) {
            Field id = display.getClass().getDeclaredField("mDisplayId");
            id.setAccessible(true);
            return id.getInt(display);
        }
    }

    private static Field contextField(Object wm) throws NoSuchFieldException {
        Field f = wm.getClass().getDeclaredField("mContext");
        f.setAccessible(true);
        return f;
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

    // Restore record: size before, density before, size set, density set ("reset" = not forced).
    private void update(Context context) {
        try {
            ContentResolver settings = context.getContentResolver();
            Object wm = Class.forName("android.view.WindowManagerGlobal")
                    .getMethod("getWindowManagerService").invoke(null);
            Point initial = displaySize(wm, "getInitialDisplaySize");
            int initialDensity = density(wm, "getInitialDisplayDensity");
            Point base = displaySize(wm, "getBaseDisplaySize");
            int baseDensity = density(wm, "getBaseDisplayDensity");
            String stored = Settings.Global.getString(settings, SETTING_RESTORE);
            String[] saved = stored == null ? null : stored.split(",");
            if (saved != null && saved.length != 4) {
                Settings.Global.putString(settings, SETTING_RESTORE, null);
                return;
            }
            Point tv = externalDisplaySize();
            boolean want = plugged && tv != null;

            if (want) {
                if (saved != null && (!base.equals(parse(saved[2])) || baseDensity != Integer.parseInt(saved[3]))) return;
                String sizeBefore = saved != null ? saved[0] : base.equals(initial) ? RESET : base.x + "x" + base.y;
                String densityBefore = saved != null ? saved[1] : baseDensity == initialDensity ? RESET : String.valueOf(baseDensity);
                Point from = RESET.equals(sizeBefore) ? initial : parse(sizeBefore);
                int fromDensity = RESET.equals(densityBefore) ? initialDensity : Integer.parseInt(densityBefore);

                Point target = sixteenByNine(tv, from, initial);
                if (saved != null && target.equals(requested)) return;
                requested = target;
                Settings.Global.putString(settings, SETTING_RESTORE, sizeBefore + "," + densityBefore + ","
                        + target.x + "x" + target.y + "," + baseDensity);
                setSize(wm, target);
                // config_maxUiWidth can shrink the size further; density must match what was applied.
                Point applied = displaySize(wm, "getBaseDisplaySize");
                int density = Math.round(fromDensity * (float) Math.min(applied.x, applied.y) / Math.min(from.x, from.y));
                Settings.Global.putString(settings, SETTING_RESTORE, sizeBefore + "," + densityBefore + ","
                        + applied.x + "x" + applied.y + "," + density);
                setDensity(wm, density);
                log(Log.INFO, TAG, "screen set to " + applied.x + "x" + applied.y + " at " + density + " dpi");
            } else if (saved != null) {
                if (base.equals(parse(saved[2]))) {
                    if (RESET.equals(saved[0])) {
                        wm.getClass().getMethod("clearForcedDisplaySize", int.class).invoke(wm, Display.DEFAULT_DISPLAY);
                    } else {
                        setSize(wm, parse(saved[0]));
                    }
                }
                if (baseDensity == Integer.parseInt(saved[3])) {
                    if (RESET.equals(saved[1])) {
                        wm.getClass().getMethod("clearForcedDisplayDensityForUser", int.class, int.class)
                                .invoke(wm, Display.DEFAULT_DISPLAY, USER_CURRENT);
                    } else {
                        setDensity(wm, Integer.parseInt(saved[1]));
                    }
                }
                Settings.Global.putString(settings, SETTING_RESTORE, null);
                requested = null;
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

    private static int density(Object wm, String getter) throws Exception {
        return (int) wm.getClass().getMethod(getter, int.class).invoke(wm, Display.DEFAULT_DISPLAY);
    }

    private static void setSize(Object wm, Point size) throws Exception {
        wm.getClass().getMethod("setForcedDisplaySize", int.class, int.class, int.class)
                .invoke(wm, Display.DEFAULT_DISPLAY, size.x, size.y);
    }

    private static void setDensity(Object wm, int density) throws Exception {
        wm.getClass().getMethod("setForcedDisplayDensityForUser", int.class, int.class, int.class)
                .invoke(wm, Display.DEFAULT_DISPLAY, density, USER_CURRENT);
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

    // The TV's resolution, but never more pixels than the phone drew before (the TV upscales).
    private static Point sixteenByNine(Point tv, Point from, Point initial) {
        int shortSide = Math.min(Math.min(from.x, from.y), Math.min(tv.x, tv.y));
        int longSide = shortSide * 16 / 9;
        return initial.x < initial.y ? new Point(shortSide, longSide) : new Point(longSide, shortSide);
    }
}
