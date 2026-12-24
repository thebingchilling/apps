package app.root.hdmi169;

import android.app.Application;
import android.app.Instrumentation;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Resources;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.Display;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import io.github.libxposed.api.XposedModule;

public class HdmiAspect extends XposedModule {
    private static final String TAG = "HdmiAspect";
    private static final String SETTING_RESTORE = "app_root_hdmi169_restore";
    private static final int TYPE_EXTERNAL = 2;
    private static final int ACTIVITY_TYPE_HOME = 2;
    private static final String RESET = "reset";
    private static final long BOOT_GRACE_MS = 60_000;
    private static final long UNPLUG_MS = 1_500;
    private static final long[] DESKTOP_CHECKS_MS = {1_500, 4_000, 8_000};

    private HookHandle startHook;
    private DisplayManager displays;
    private Handler main;
    private int tv = Display.INVALID_DISPLAY;
    private boolean plugged;
    private boolean desktop;
    private Runnable desktopCheck;
    private long startedAt;
    private TvMode tvMode;

    // Android reapplies a saved forced size at boot; not saving it means no restart can keep 16:9.
    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        try {
            Class<?> settings = param.getClassLoader().loadClass("com.android.server.wm.DisplayWindowSettings");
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
        new ServerSide(this).install(param.getClassLoader());
        new Wireless(this).install(param.getClassLoader());
    }

    private static String sizeBefore(Object wm) throws Exception {
        Context context = (Context) findField(wm.getClass(), "mContext").get(wm);
        String record = Settings.Global.getString(context.getContentResolver(), SETTING_RESTORE);
        String[] fields = record == null ? null : record.split(",");
        return fields != null && fields.length == 2 ? fields[0] : null;
    }

    static Field findField(Class<?> type, String name) throws NoSuchFieldException {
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
            Display already = externalDisplay(displays);
            if (already != null) tv = already.getDisplayId();
            main = new Handler(Looper.getMainLooper());
            tvMode = new TvMode(this, context, main);
            desktopCheck = () -> checkDesktop(context);
            tvMode.connected(already != null);
            displays.registerDisplayListener(new DisplayManager.DisplayListener() {
                @Override
                public void onDisplayAdded(int displayId) {
                    if (displayId != Display.DEFAULT_DISPLAY) found(context);
                }

                @Override
                public void onDisplayRemoved(int displayId) {
                    if (displayId == tv) main.postDelayed(() -> lost(context), UNPLUG_MS);
                }

                @Override
                public void onDisplayChanged(int displayId) {
                    if (displayId != Display.DEFAULT_DISPLAY) found(context);
                }
            }, main);
            // A forced size is saved and reapplied at boot before any module loads: undo it first.
            BroadcastReceiver shutdown = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    try {
                        plugged = false;
                        update(c);
                        tvMode.connected(false);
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

    // Only removing the TV's display counts as unplugging: popup view briefly changes what it reports.
    private void found(Context context) {
        try {
            if (tv != Display.INVALID_DISPLAY && displays.getDisplay(tv) != null) {
                scheduleDesktopChecks();
                return;
            }
            Display d = externalDisplay(displays);
            if (d == null) {
                if (tv != Display.INVALID_DISPLAY) main.postDelayed(() -> lost(context), UNPLUG_MS);
                return;
            }
            boolean fresh = tv == Display.INVALID_DISPLAY;
            tv = d.getDisplayId();
            scheduleDesktopChecks();
            if (!fresh) return;
            tvMode.note(Log.INFO, Wireless.describe(d), null);
            tvMode.connected(true);
            plugged = SystemClock.uptimeMillis() - startedAt > BOOT_GRACE_MS;
            // The first check decides then, so the phone doesn't change shape twice when a desktop opens.
            if (Wireless.canHostTasks(d)) return;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not read displays", t);
        }
        update(context);
    }

    private void lost(Context context) {
        try {
            if (tv == Display.INVALID_DISPLAY || displays.getDisplay(tv) != null) return;
            Display d = externalDisplay(displays);
            if (d != null) {
                tv = d.getDisplayId();
                return;
            }
            tv = Display.INVALID_DISPLAY;
            plugged = false;
            desktop = false;
            main.removeCallbacks(desktopCheck);
            tvMode.unplugged();
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not read displays", t);
        }
        update(context);
    }

    private void scheduleDesktopChecks() {
        main.removeCallbacks(desktopCheck);
        for (long delay : DESKTOP_CHECKS_MS) main.postDelayed(desktopCheck, delay);
    }

    private void checkDesktop(Context context) {
        if (!plugged || displays.getDisplay(tv) == null) return;
        boolean now = showsDesktop();
        if (now != desktop) tvMode.note(Log.INFO, now ? "TV shows a desktop, 16:9 off" : "TV mirrors the phone", null);
        desktop = now;
        update(context);
    }

    // A TV that mirrors has no home screen of its own. Whether it could host one isn't enough:
    // that can stay true while the phone is mirrored.
    private boolean showsDesktop() {
        try {
            Object tasks = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            List<?> onTv = (List<?>) Class.forName("android.app.IActivityTaskManager")
                    .getMethod("getAllRootTaskInfosOnDisplay", int.class).invoke(tasks, tv);
            for (Object task : onTv) {
                if (task.getClass().getField("topActivity").get(task) != null
                        && task.getClass().getField("topActivityType").getInt(task) == ACTIVITY_TYPE_HOME) return true;
            }
        } catch (Throwable t) {
            log(Log.WARN, TAG, "could not tell mirroring from a desktop; treated as mirroring", t);
        }
        return false;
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
            if (saved != null && (saved.length != 2 || !isSize(saved[1]) || !(RESET.equals(saved[0]) || isSize(saved[0])))) {
                log(Log.WARN, TAG, "unreadable saved size " + stored + " dropped");
                Settings.Global.putString(settings, SETTING_RESTORE, null);
                return;
            }
            boolean want = plugged && !desktop;
            Object sem = samsungWindowManager();
            boolean wide = isSixteenByNine(base) && !isSixteenByNine(initial);

            if (want) {
                if (saved != null) return;
                String before = base.equals(initial) || wide ? RESET : base.x + "x" + base.y;
                Point target = sixteenByNine(wide ? initial : base, initial);
                Settings.Global.putString(settings, SETTING_RESTORE, before + "," + target.x + "x" + target.y);
                if (sem == null || !samsungFit(context, sem, target)) setSize(wm, target);
                Point applied = displaySize(wm, "getBaseDisplaySize");
                Settings.Global.putString(settings, SETTING_RESTORE, before + "," + applied.x + "x" + applied.y);
                log(Log.INFO, TAG, "screen set to " + applied.x + "x" + applied.y);
                // Saved, 16:9 would come back at the next start, before root and this module do.
                if ((applied.x + "," + applied.y).equals(Settings.Global.getString(settings, "display_size_forced"))) {
                    log(Log.ERROR, TAG, "16:9 was saved; switched back until the display is plugged in again");
                    plugged = false;
                    update(context);
                }
            } else if (saved != null) {
                if (sem != null) samsungUnfit();
                if ((base.equals(parse(saved[1])) || wide) && (sem == null || !samsungRestore(sem, saved[0]))) {
                    if (RESET.equals(saved[0])) {
                        wm.getClass().getMethod("clearForcedDisplaySize", int.class).invoke(wm, Display.DEFAULT_DISPLAY);
                    } else {
                        setSize(wm, parse(saved[0]));
                    }
                }
                Settings.Global.putString(settings, SETTING_RESTORE, null);
                log(Log.INFO, TAG, "screen restored");
            } else if (sem != null && fitOn() && displays.getDisplays().length == 1) {
                samsungUnfit();
                if (!samsungRestore(sem, RESET)) {
                    wm.getClass().getMethod("clearForcedDisplaySize", int.class).invoke(wm, Display.DEFAULT_DISPLAY);
                }
                log(Log.INFO, TAG, "leftover fit mode cleared");
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not change the screen size", t);
        }
    }

    // Smart View's "Full screen on connected device": the size set in its cutout mode, so apps stop
    // leaving a bar for a camera that is now outside the 16:9 picture. Plain wm size can't do that.
    private static Object samsungWindowManager() {
        try {
            return Class.forName("com.samsung.android.view.SemWindowManager").getMethod("getInstance").invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean samsungFit(Context context, Object sem, Point size) {
        try {
            int density = (int) sem.getClass().getMethod("getUserDensity").invoke(sem);
            if (hasCutout(context)) {
                sem.getClass().getMethod("setForcedDisplaySizeDensity", int.class, int.class, int.class, boolean.class, boolean.class)
                        .invoke(sem, size.x, size.y, density, false, true);
            } else {
                sem.getClass().getMethod("setForcedDisplaySizeDensity", int.class, int.class, int.class)
                        .invoke(sem, size.x, size.y, density);
            }
            displays.getClass().getMethod("semFitToActiveDisplay", boolean.class).invoke(displays, true);
            return true;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Samsung fit mode failed; using wm size", t);
            return false;
        }
    }

    private boolean fitOn() {
        try {
            return (boolean) displays.getClass().getMethod("semIsFitToActiveDisplay").invoke(displays);
        } catch (Throwable t) {
            return false;
        }
    }

    private void samsungUnfit() {
        try {
            displays.getClass().getMethod("semFitToActiveDisplay", boolean.class).invoke(displays, false);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Samsung fit mode not cleared", t);
        }
    }

    private boolean samsungRestore(Object sem, String before) {
        try {
            if (RESET.equals(before)) {
                sem.getClass().getMethod("clearForcedDisplaySizeDensity").invoke(sem);
            } else {
                Point size = parse(before);
                int density = (int) sem.getClass().getMethod("getUserDensity").invoke(sem);
                sem.getClass().getMethod("setForcedDisplaySizeDensity", int.class, int.class, int.class)
                        .invoke(sem, size.x, size.y, density);
            }
            return true;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Samsung restore failed; using wm size", t);
            return false;
        }
    }

    private static boolean hasCutout(Context context) {
        Resources res = context.getResources();
        for (String name : new String[] {"config_mainBuiltInDisplayCutout", "config_mainBuiltInDisplayCutoutForUDC"}) {
            int id = res.getIdentifier(name, "string", "android");
            if (id != 0 && !TextUtils.isEmpty(res.getString(id))) return true;
        }
        return false;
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

    private static boolean isSize(String size) {
        return size.matches("[1-9][0-9]{0,4}x[1-9][0-9]{0,4}");
    }

    private static Point parse(String size) {
        String[] parts = size.split("x");
        return new Point(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
    }

    static Display externalDisplay(DisplayManager displays) throws Exception {
        Method getType = Display.class.getMethod("getType");
        for (Display d : displays.getDisplays()) {
            int type = (int) getType.invoke(d);
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY && (type == TYPE_EXTERNAL || type == Wireless.TYPE_WIFI)) {
                Display.Mode mode = d.getMode();
                if (Math.min(mode.getPhysicalWidth(), mode.getPhysicalHeight()) < 200) continue;
                return d;
            }
        }
        return null;
    }

    private static boolean isSixteenByNine(Point p) {
        return Math.abs(Math.max(p.x, p.y) * 9 - Math.min(p.x, p.y) * 16) <= 16;
    }

    private static Point sixteenByNine(Point from, Point initial) {
        int shortSide = Math.min(from.x, from.y);
        int longSide = Math.max(from.x, from.y);
        if (shortSide * 16 / 9 <= longSide) longSide = shortSide * 16 / 9;
        else shortSide = longSide * 9 / 16;
        return initial.x < initial.y ? new Point(shortSide, longSide) : new Point(longSide, shortSide);
    }
}
