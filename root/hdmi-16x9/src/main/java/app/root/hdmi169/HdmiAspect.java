package app.root.hdmi169;

import android.app.Application;
import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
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
    private static final long SETTLE_MS = 1_500;
    private static final String SMART_VIEW = "com.samsung.android.smartmirroring";
    private static final String CHANNEL = "hdmi169";
    private static final int NOTIFICATION_ID = 1;

    private HookHandle startHook;
    private DisplayManager displays;
    private boolean connected;
    private boolean plugged;
    private long startedAt;
    private boolean notified;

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
            // The TV's display can drop out and come back while the phone reshapes (popup view, other
            // modes); acting on each blip restores and resizes again and again, so the screen flashes.
            Runnable settled = () -> connectionChanged(context);
            displays.registerDisplayListener(new DisplayManager.DisplayListener() {
                @Override
                public void onDisplayAdded(int displayId) {
                    settle(main, settled);
                }

                @Override
                public void onDisplayRemoved(int displayId) {
                    settle(main, settled);
                }

                @Override
                public void onDisplayChanged(int displayId) {
                    if (displayId != Display.DEFAULT_DISPLAY) settle(main, settled);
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
            if (!connected && displays.getDisplays().length == 1 && smartViewSettings(context) != null) smartViewOff();
            update(context);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not start", t);
        }
    }

    private static void settle(Handler main, Runnable settled) {
        main.removeCallbacks(settled);
        main.postDelayed(settled, SETTLE_MS);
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
            Intent smartView = smartViewSettings(context);
            if (smartView != null) {
                smartViewUpdate(context, smartView, want);
                want = false;
            }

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

    // Smart View's aspect ratio page isn't exported, so the notification opens its settings, one tap away.
    private static Intent smartViewSettings(Context context) {
        Intent intent = new Intent("com.samsung.intent.action.SMARTMIRRORING_SETTINGS")
                .setPackage(SMART_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return context.getPackageManager().resolveActivity(intent, 0) != null ? intent : null;
    }

    private void smartViewUpdate(Context context, Intent open, boolean want) {
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        if (want && !notified) {
            notifications.createNotificationChannel(
                    new NotificationChannel(CHANNEL, "HDMI 16:9", NotificationManager.IMPORTANCE_LOW));
            notifications.notify(TAG, NOTIFICATION_ID, new Notification.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_crop)
                    .setContentTitle("TV connected")
                    .setContentText("Tap, then Phone aspect ratio, to fill the TV")
                    .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
                    .setOngoing(true)
                    .build());
            notified = true;
        } else if (!want && notified) {
            notifications.cancel(TAG, NOTIFICATION_ID);
            notified = false;
            smartViewOff();
        }
    }

    // What Smart View does when its own session ends; a cable unplug isn't a session, so it never does.
    private void smartViewOff() {
        try {
            if (!(boolean) displays.getClass().getMethod("semIsFitToActiveDisplay").invoke(displays)) return;
            displays.getClass().getMethod("semFitToActiveDisplay", boolean.class).invoke(displays, false);
            Object sem = Class.forName("com.samsung.android.view.SemWindowManager").getMethod("getInstance").invoke(null);
            sem.getClass().getMethod("clearForcedDisplaySizeDensity").invoke(sem);
            log(Log.INFO, TAG, "Smart View aspect ratio switched back");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not switch Smart View's aspect ratio back", t);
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
