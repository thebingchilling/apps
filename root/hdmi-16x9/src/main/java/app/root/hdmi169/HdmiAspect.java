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
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

public class HdmiAspect extends XposedModule {
    private static final String TAG = "HdmiAspect";
    private static final String MODULE_PACKAGE = "app.root.hdmi169";
    private static final int TYPE_EXTERNAL = 2;
    private static final String SETTING_RESTORE = "app_root_hdmi169_restore";
    private static final String RESET = "reset";

    private HookHandle startHook;
    private DisplayManager displays;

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
            Handler main = new Handler(Looper.getMainLooper());
            displays.registerDisplayListener(new DisplayManager.DisplayListener() {
                @Override
                public void onDisplayAdded(int displayId) {
                    update(context);
                }

                @Override
                public void onDisplayRemoved(int displayId) {
                    update(context);
                }

                @Override
                public void onDisplayChanged(int displayId) {
                }
            }, main);
            BroadcastReceiver toggle = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    try {
                        if (!fromModule(c, this)) return;
                        boolean enabled = !AspectTile.isEnabled(c.getContentResolver());
                        Settings.Global.putInt(c.getContentResolver(), AspectTile.SETTING_ENABLED, enabled ? 1 : 0);
                        update(c);
                    } catch (Throwable t) {
                        log(Log.ERROR, TAG, "toggle failed", t);
                    }
                }
            };
            IntentFilter filter = new IntentFilter(AspectTile.ACTION_TOGGLE);
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(toggle, filter, null, main, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(toggle, filter, null, main);
            }
            update(context);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "could not start", t);
        }
    }

    // Before Android 14 a receiver can't see who sent the broadcast; then any app may toggle.
    private static boolean fromModule(Context c, BroadcastReceiver receiver) {
        if (Build.VERSION.SDK_INT < 34) return true;
        try {
            return receiver.getSentFromUid() == c.getPackageManager().getPackageUid(MODULE_PACKAGE, 0);
        } catch (Exception e) {
            return false;
        }
    }

    // The size before 16:9 is saved first, so it's restored exactly (including a
    // resolution the phone's own settings chose) and a crash can't lose it.
    private void update(Context context) {
        try {
            ContentResolver settings = context.getContentResolver();
            Object wm = Class.forName("android.view.WindowManagerGlobal")
                    .getMethod("getWindowManagerService").invoke(null);
            Point initial = displaySize(wm, "getInitialDisplaySize");
            Point base = displaySize(wm, "getBaseDisplaySize");
            String saved = Settings.Global.getString(settings, SETTING_RESTORE);
            boolean want = AspectTile.isEnabled(settings) && externalDisplayConnected();

            if (want && saved == null) {
                Point target = sixteenByNine(base);
                if (target == null) return;
                Settings.Global.putString(settings, SETTING_RESTORE, base.equals(initial) ? RESET : base.x + "x" + base.y);
                setSize(wm, target);
                log(Log.INFO, TAG, "screen set to " + target.x + "x" + target.y);
            } else if (!want && saved != null) {
                Point original = RESET.equals(saved) ? null : parse(saved);
                Point target = sixteenByNine(original != null ? original : initial);
                if (target != null && base.equals(target)) {
                    if (original == null) {
                        wm.getClass().getMethod("clearForcedDisplaySize", int.class).invoke(wm, Display.DEFAULT_DISPLAY);
                    } else {
                        setSize(wm, original);
                    }
                    log(Log.INFO, TAG, "screen size restored");
                }
                Settings.Global.putString(settings, SETTING_RESTORE, null);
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

    private boolean externalDisplayConnected() throws Exception {
        Method getType = Display.class.getMethod("getType");
        for (Display d : displays.getDisplays()) {
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY && (int) getType.invoke(d) == TYPE_EXTERNAL) return true;
        }
        return false;
    }

    // Keeps the short side and the screen's orientation; null when it's already 16:9 or wider.
    private static Point sixteenByNine(Point size) {
        int shortSide = Math.min(size.x, size.y);
        int longSide = shortSide * 16 / 9;
        if (longSide >= Math.max(size.x, size.y)) return null;
        return size.x < size.y ? new Point(shortSide, longSide) : new Point(longSide, shortSide);
    }
}
