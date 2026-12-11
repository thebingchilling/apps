package app.root.hdmi169;

import android.app.Notification;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.hardware.display.DisplayManager;
import android.media.AudioAttributes;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

final class ServerSide {
    static final String ACTION = "app.root.hdmi169.BLACK_SCREEN";
    static final String SETTING_ARMED = "app_root_hdmi169_armed";
    private static final String TAG = "HdmiAspect";
    private static final int REASON_TIMEOUT = 2;
    private static final int REASON_POWER_BUTTON = 4;
    private static final int REASON_INATTENTIVE = 9;

    private final XposedModule module;
    private volatile int tv = Display.INVALID_DISPLAY;
    private volatile boolean armed;
    private Context context;
    private Handler handler;
    private DisplayManager displays;
    private long lastTimeout;

    ServerSide(XposedModule module) {
        this.module = module;
    }

    void install(ClassLoader loader) {
        try {
            Method ready = loader.loadClass("com.android.server.policy.PhoneWindowManager").getDeclaredMethod("systemReady");
            module.hook(ready).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                ready((Context) HdmiAspect.findField(chain.getThisObject().getClass(), "mContext").get(chain.getThisObject()));
                return result;
            });
            hookSleep(loader);
            hookNotifications(loader);
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "black screen and quiet notifications skipped", t);
        }
    }

    private void ready(Context c) {
        context = c;
        // Persisted: a value left from before this start must not hold the phone awake.
        Settings.Global.putString(c.getContentResolver(), SETTING_ARMED, null);
        HandlerThread thread = new HandlerThread("hdmi169");
        thread.start();
        handler = new Handler(thread.getLooper());
        displays = c.getSystemService(DisplayManager.class);
        displays.registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int displayId) {
                rescan();
            }

            @Override
            public void onDisplayRemoved(int displayId) {
                if (displayId == tv) rescan();
            }

            @Override
            public void onDisplayChanged(int displayId) {
                if (tv == Display.INVALID_DISPLAY) rescan();
            }
        }, handler);
        c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(SETTING_ARMED), false,
                new ContentObserver(handler) {
                    @Override
                    public void onChange(boolean selfChange) {
                        armed = "1".equals(Settings.Global.getString(c.getContentResolver(), SETTING_ARMED));
                    }
                });
        handler.post(this::rescan);
    }

    private void rescan() {
        try {
            Display d = HdmiAspect.externalDisplay(displays);
            tv = d == null ? Display.INVALID_DISPLAY : d.getDisplayId();
        } catch (Throwable t) {
            tv = Display.INVALID_DISPLAY;
            module.log(Log.ERROR, TAG, "could not read displays", t);
        }
    }

    private boolean connected() {
        return tv != Display.INVALID_DISPLAY;
    }

    // Both the power button and the screen timeout end up here, with PowerManagerService's lock held:
    // only volatile fields are read, and SystemUI is told on another thread.
    private void hookSleep(ClassLoader loader) throws Exception {
        Class<?> pms = loader.loadClass("com.android.server.power.PowerManagerService");
        Class<?> group = loader.loadClass("com.android.server.power.PowerGroup");
        int hooked = 0;
        for (Method m : pms.getDeclaredMethods()) {
            String name = m.getName();
            Class<?>[] p = m.getParameterTypes();
            if (!name.equals("dozePowerGroupLocked") && !name.equals("sleepPowerGroupLocked")) continue;
            if (m.getReturnType() != boolean.class || p.length < 3 || p[0] != group || p[2] != int.class) continue;
            module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                int reason = (int) chain.getArg(2);
                if (!connected()) return chain.proceed();
                boolean timeout = reason == REASON_TIMEOUT || reason == REASON_INATTENTIVE;
                if (armed && (timeout || reason == REASON_POWER_BUTTON)) {
                    tell(timeout ? "timeout" : "power");
                    return false;
                }
                module.log(Log.INFO, TAG, "TV connected, screen off let through, reason " + reason);
                return chain.proceed();
            });
            hooked++;
        }
        if (hooked == 0) module.log(Log.WARN, TAG, "no sleep hook; power button and timeout lock as usual");
    }

    private void tell(String why) {
        Handler h = handler;
        if (h == null) return;
        h.post(() -> {
            long now = SystemClock.uptimeMillis();
            if (why.equals("timeout")) {
                if (now - lastTimeout < 2_000) return;
                lastTimeout = now;
            }
            try {
                context.sendBroadcastAsUser(new Intent(ACTION).setPackage("com.android.systemui").putExtra("why", why)
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND), UserHandle.getUserHandleForUid(0));
            } catch (Throwable t) {
                module.log(Log.ERROR, TAG, "could not reach System UI", t);
            }
        });
    }

    private void hookNotifications(ClassLoader loader) {
        int muted = 0;
        for (String name : new String[] {"com.android.server.notification.NotificationAttentionHelper",
                "com.android.server.notification.NotificationManagerService"}) {
            Class<?> c;
            Class<?> recordClass;
            try {
                c = loader.loadClass(name);
                recordClass = loader.loadClass("com.android.server.notification.NotificationRecord");
            } catch (Throwable t) {
                continue;
            }
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 0 || p[0] != recordClass) continue;
                if (m.getName().equals("disableNotificationEffects") && m.getReturnType() == String.class) {
                    module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                        Object record = chain.getArg(0);
                        if (connected() && record != null && !mayRing(record)) return "TV connected (hdmi-16x9)";
                        return chain.proceed();
                    });
                    muted++;
                } else if (m.getName().equals("buzzBeepBlinkLocked")) {
                    module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                        Object record = chain.getArg(0);
                        if (armed && connected() && record != null && wantsScreen(record)) tell("wake");
                        return chain.proceed();
                    });
                }
            }
        }
        if (muted == 0) module.log(Log.WARN, TAG, "no notification hook; notifications still ring on the TV");
    }

    private static Notification notification(Object record) throws Exception {
        return (Notification) record.getClass().getMethod("getNotification").invoke(record);
    }

    private static boolean mayRing(Object record) throws Exception {
        String category = notification(record).category;
        if (Notification.CATEGORY_CALL.equals(category) || Notification.CATEGORY_ALARM.equals(category)) return true;
        AudioAttributes a = (AudioAttributes) record.getClass().getMethod("getAudioAttributes").invoke(record);
        return a != null && (a.getUsage() == AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                || a.getUsage() == AudioAttributes.USAGE_ALARM);
    }

    // Calls, alarms and anything else asking for the whole screen: the black screen would hide it.
    private static boolean wantsScreen(Object record) throws Exception {
        if (HdmiAspect.findField(record.getClass(), "isUpdate").getBoolean(record)) return false;
        Notification n = notification(record);
        return n.fullScreenIntent != null || Notification.CATEGORY_CALL.equals(n.category)
                || Notification.CATEGORY_ALARM.equals(n.category);
    }
}
