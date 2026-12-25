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
import java.util.Set;

import io.github.libxposed.api.XposedModule;

public class HdmiAspect extends XposedModule {
    private static final String TAG = "HdmiAspect";
    private static final String SETTING_RESTORE = "app_root_hdmi169_restore";
    private static final int TYPE_EXTERNAL = 2;
    private static final int TYPE_WIFI = 3;
    private static final String RESET = "reset";
    private static final long BOOT_GRACE_MS = 60_000;
    private static final long UNPLUG_MS = 1_500;
    private static final Set<String> CUTOUT_USERS = Set.of("computeScreenConfiguration", "updateDisplayAndOrientation",
            "updateDisplayFrames", "startFixedRotationTransform");

    private static volatile Field displayIdField;
    private HookHandle startHook;
    private DisplayManager displays;
    private Handler main;
    private int tv = Display.INVALID_DISPLAY;
    private boolean plugged;
    private long startedAt;
    private TvMode tvMode;
    private Cast cast;
    // A connected display that shows one app or nothing, so the phone acts as if it weren't there.
    static volatile int aside = Display.INVALID_DISPLAY;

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
        try {
            hookMirrorOnly(param.getClassLoader());
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "mirror only skipped; a TV could still open a desktop", t);
        }
        try {
            hookCutout(param.getClassLoader());
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "cutout hook skipped; apps may keep a bar for the camera", t);
        }
    }

    // Android asks this before it lets a display open a desktop. Only Android 16 and later has it.
    private void hookMirrorOnly(ClassLoader loader) throws Exception {
        Class<?> device = loader.loadClass("com.android.server.display.DisplayDevice");
        Method onlyMirror;
        try {
            onlyMirror = device.getDeclaredMethod("shouldOnlyMirror");
        } catch (NoSuchMethodException e) {
            log(Log.INFO, TAG, "no mirror only switch on this Android");
            return;
        }
        Method getInfo = device.getDeclaredMethod("getDisplayDeviceInfoLocked");
        getInfo.setAccessible(true);
        Field type = findField(loader.loadClass("com.android.server.display.DisplayDeviceInfo"), "type");
        hook(onlyMirror).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain ->
                (boolean) chain.proceed() || isTv(type.getInt(getInfo.invoke(chain.getThisObject()))));
        // Too small to hook reliably on its own: compiled code may hold a copy of it.
        deoptimize(loader.loadClass("com.android.server.display.LogicalDisplay"), Set.of("validateCanHostTasksLocked"));
    }

    // The camera is outside a 16:9 picture on a longer screen, but Android still reports it inside.
    private void hookCutout(ClassLoader loader) throws Exception {
        Class<?> content = loader.loadClass("com.android.server.wm.DisplayContent");
        Field baseWidth = findField(content, "mBaseDisplayWidth");
        Field baseHeight = findField(content, "mBaseDisplayHeight");
        Field initialWidth = findField(content, "mInitialDisplayWidth");
        Field initialHeight = findField(content, "mInitialDisplayHeight");
        int hooked = 0;
        for (Method m : content.getDeclaredMethods()) {
            if (!m.getName().equals("calculateDisplayCutoutForRotation")) continue;
            Object none = findField(m.getReturnType(), "NO_CUTOUT").get(null);
            hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object display = chain.getThisObject();
                boolean cut = displayId(display) == Display.DEFAULT_DISPLAY
                        && isSixteenByNine(new Point(baseWidth.getInt(display), baseHeight.getInt(display)))
                        && !isSixteenByNine(new Point(initialWidth.getInt(display), initialHeight.getInt(display)));
                return cut ? none : chain.proceed();
            });
            hooked++;
        }
        if (hooked == 0) throw new NoSuchMethodException("calculateDisplayCutoutForRotation");
        deoptimize(content, CUTOUT_USERS);
        try {
            deoptimize(loader.loadClass("com.android.server.wm.DisplayPolicy$DecorInsets$Info"), Set.of("update"));
        } catch (ClassNotFoundException ignored) {
        }
    }

    private void deoptimize(Class<?> type, Set<String> names) {
        for (Method m : type.getDeclaredMethods()) {
            if (names.contains(m.getName())) deoptimize(m);
        }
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
        if (displayIdField == null) displayIdField = findField(displayContent.getClass(), "mDisplayId");
        return displayIdField.getInt(displayContent);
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
        // System UI runs helper processes too, for screenshots for one; a second copy would undo the first one's work.
        if (!"com.android.systemui".equals(Application.getProcessName())) return;
        try {
            displays = context.getSystemService(DisplayManager.class);
            startedAt = SystemClock.uptimeMillis();
            Display already = externalDisplay(displays);
            if (already != null) tv = already.getDisplayId();
            main = new SafeHandler(this, Looper.getMainLooper());
            tvMode = new TvMode(this, context, main);
            tvMode.connected(already != null);
            cast = new Cast(this, context, main, displays, () -> setAside(context));
            displays.registerDisplayListener(new DisplayManager.DisplayListener() {
                @Override
                public void onDisplayAdded(int displayId) {
                    if (displayId != Display.DEFAULT_DISPLAY) found(context);
                    cast.plugged();
                }

                @Override
                public void onDisplayRemoved(int displayId) {
                    cast.plugged();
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
            cast.plugged();
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not start", t);
        }
    }

    private void setAside(Context context) {
        if (tv != Display.INVALID_DISPLAY && tv == aside) lost(context);
        else found(context);
    }

    // Only removing the TV's display counts as unplugging: popup view briefly changes what it reports.
    private void found(Context context) {
        try {
            if (tv != Display.INVALID_DISPLAY && displays.getDisplay(tv) != null) return;
            Display d = externalDisplay(displays);
            if (d == null) {
                if (tv != Display.INVALID_DISPLAY) main.postDelayed(() -> lost(context), UNPLUG_MS);
                return;
            }
            boolean fresh = tv == Display.INVALID_DISPLAY;
            tv = d.getDisplayId();
            if (!fresh) return;
            tvMode.note(Log.INFO, describe(d), null);
            tvMode.connected(true);
            plugged = isOwnCast(d) || SystemClock.uptimeMillis() - startedAt > BOOT_GRACE_MS;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not read displays", t);
        }
        update(context);
    }

    private void lost(Context context) {
        try {
            if (tv == Display.INVALID_DISPLAY || tv != aside && displays.getDisplay(tv) != null) return;
            Display d = externalDisplay(displays);
            if (d != null) {
                tv = d.getDisplayId();
                return;
            }
            tv = Display.INVALID_DISPLAY;
            plugged = false;
            tvMode.unplugged();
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
            if (saved != null && (saved.length != 2 || !isSize(saved[1]) || !(RESET.equals(saved[0]) || isSize(saved[0])))) {
                log(Log.WARN, TAG, "unreadable saved size " + stored + " dropped");
                Settings.Global.putString(settings, SETTING_RESTORE, null);
                return;
            }
            boolean wide = isSixteenByNine(base) && !isSixteenByNine(initial);

            if (plugged) {
                if (saved != null) return;
                String before = base.equals(initial) || wide ? RESET : base.x + "x" + base.y;
                Point target = sixteenByNine(wide ? initial : base, initial);
                Settings.Global.putString(settings, SETTING_RESTORE, before + "," + target.x + "x" + target.y);
                setSize(wm, target);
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
                if (base.equals(parse(saved[1])) || wide) {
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

    private static boolean isSize(String size) {
        return size.matches("[1-9][0-9]{0,4}x[1-9][0-9]{0,4}");
    }

    private static Point parse(String size) {
        String[] parts = size.split("x");
        return new Point(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
    }

    static Display externalDisplay(DisplayManager displays) throws Exception {
        return find(displays, false);
    }

    static Display pluggedDisplay(DisplayManager displays) throws Exception {
        return find(displays, true);
    }

    private static Display find(DisplayManager displays, boolean plugged) throws Exception {
        Method getType = Display.class.getMethod("getType");
        for (Display d : displays.getDisplays()) {
            int type = (int) getType.invoke(d);
            int id = d.getDisplayId();
            if (id != Display.DEFAULT_DISPLAY && (plugged ? isTv(type) : isTv(type) && id != aside || isOwnCast(d))) {
                Display.Mode mode = d.getMode();
                if (Math.min(mode.getPhysicalWidth(), mode.getPhysicalHeight()) < 200) continue;
                return d;
            }
        }
        return null;
    }

    private static boolean isTv(int displayType) {
        return displayType == TYPE_EXTERNAL || displayType == TYPE_WIFI;
    }

    // Any app can give a display this name; only system_server's own one counts.
    private static boolean isOwnCast(Display d) throws Exception {
        return Cast.DISPLAY.equals(d.getName())
                && "android".equals(Display.class.getMethod("getOwnerPackageName").invoke(d));
    }

    private static String describe(Display d) throws Exception {
        String desktop;
        try {
            desktop = String.valueOf(Display.class.getMethod("canHostTasks").invoke(d));
        } catch (NoSuchMethodException e) {
            desktop = "unknown";
        }
        return "display type " + Display.class.getMethod("getType").invoke(d) + ", can open a desktop: " + desktop;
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
