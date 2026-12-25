package app.root.hdmi169;

import android.app.Activity;
import android.app.Notification;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.hardware.display.DisplayManager;
import android.media.AudioAttributes;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

final class ServerSide {
    static final String ACTION = "app.root.hdmi169.BLACK_SCREEN";
    static final String SETTING_ARMED = "app_root_hdmi169_armed";
    private static final String TAG = "HdmiAspect";
    private static final int DEFAULT_GROUP = 0;
    private static final int REASON_DEVICE_ADMIN = 1;
    private static final int REASON_LID_SWITCH = 3;
    private static final int REASON_POWER_BUTTON = 4;
    private static final int REASON_HDMI = 5;
    private static final int REASON_FORCE_SUSPEND = 8;
    private static final int REASON_QUIESCENT = 10;
    private static final int REASON_DISPLAY_GROUP_REMOVED = 11;
    private static final int REASON_DISPLAY_GROUPS_TURNED_OFF = 12;
    private static final int REASON_DEVICE_FOLD = 13;
    // PowerManager.GO_TO_SLEEP_FLAG_NO_DOZE: skips dozePowerGroupLocked, so a fallback is never held back.
    static final int FLAG_NO_DOZE = 1;
    private static final int WAKEFULNESS_AWAKE = 1;
    private static final int SHORT_TIMEOUT_MS = 10_000;

    private static final String SETTING_STATUS = "app_root_hdmi169_status";
    private final XposedModule module;
    private volatile int tv = Display.INVALID_DISPLAY;
    private volatile boolean armed;
    private Context context;
    private volatile Handler handler;
    private DisplayManager displays;
    private long lastHeld;
    private boolean shortensTimeout;

    ServerSide(XposedModule module) {
        this.module = module;
    }

    void install(ClassLoader loader) {
        try {
            hookDoze(loader);
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "black screen skipped", t);
        }
        try {
            hookNotifications(loader);
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "quiet notifications skipped", t);
        }
    }

    // Runs under PowerManagerService's lock, which already calls into settings and displays itself.
    private synchronized void start(Object service) throws Exception {
        if (handler != null) return;
        Context c = (Context) HdmiAspect.findField(service.getClass(), "mContext").get(service);
        context = c;
        displays = c.getSystemService(DisplayManager.class);
        HandlerThread thread = new HandlerThread("hdmi169");
        thread.start();
        handler = new SafeHandler(module, thread.getLooper());
        note(Log.INFO, "system_server side started, short timeout=" + shortensTimeout);
        handler.post(() -> {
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
                    if (displayId != Display.DEFAULT_DISPLAY && tv == Display.INVALID_DISPLAY) rescan();
                }
            }, handler);
            c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(SETTING_ARMED), false,
                    new ContentObserver(handler) {
                        @Override
                        public void onChange(boolean selfChange) {
                            readArmed();
                        }
                    });
            readArmed();
            rescan();
            new CastServer(module, c, handler, this::rescan);
        });
    }

    // A screen-off or notification needs the answer now, not once the module's thread gets to it.
    private void startNow(Object service) throws Exception {
        if (handler != null) return;
        start(service);
        readArmed();
        rescan();
    }

    // A system_server restart keeps both the boot count and the uptime clock, so both are checked.
    private void readArmed() {
        String value = Settings.Global.getString(context.getContentResolver(), SETTING_ARMED);
        String[] parts = value == null ? new String[0] : value.split(":");
        boolean fresh = false;
        try {
            fresh = parts.length == 2 && parts[0].equals(bootCount(context))
                    && Long.parseLong(parts[1]) >= Process.getStartElapsedRealtime();
        } catch (NumberFormatException ignored) {
        }
        armed = fresh;
        if (value != null && !armed) note(Log.WARN, "armed value " + value + " is from an earlier start");
    }

    static String armedStamp(Context c) {
        return bootCount(c) + ":" + SystemClock.elapsedRealtime();
    }

    private static String bootCount(Context c) {
        return String.valueOf(Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1));
    }

    static void status(android.content.ContentResolver settings, String message) {
        try {
            String old = Settings.Global.getString(settings, SETTING_STATUS);
            String line = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date())
                    + " " + message;
            String[] lines = old == null ? new String[0] : old.split("\n");
            StringBuilder out = new StringBuilder();
            for (int i = Math.max(0, lines.length - 14); i < lines.length; i++) out.append(lines[i]).append('\n');
            Settings.Global.putString(settings, SETTING_STATUS, out.append(line).toString());
        } catch (Throwable ignored) {
        }
    }

    // Under PowerManagerService's lock: written from the module's own thread.
    private void note(int priority, String message) {
        module.log(priority, TAG, message);
        Handler h = handler;
        if (h != null) h.post(() -> status(context.getContentResolver(), message));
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

    // Both a power press and the screen timeout start here.
    private void hookDoze(ClassLoader loader) throws Exception {
        Class<?> pms = loader.loadClass("com.android.server.power.PowerManagerService");
        Class<?> group = loader.loadClass("com.android.server.power.PowerGroup");
        Field groupId = groupIdField(group);
        for (Method m : pms.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (!m.getName().equals("dozePowerGroupLocked") || m.getReturnType() != boolean.class
                    || p.length < 3 || p[0] != group || p[2] != int.class) continue;
            module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                startNow(chain.getThisObject());
                int reason = (int) chain.getArg(2);
                if (tv == Display.INVALID_DISPLAY) return chain.proceed();
                Object powerGroup = chain.getArg(0);
                boolean awake = HdmiAspect.findField(powerGroup.getClass(), "mWakefulness").getInt(powerGroup) == WAKEFULNESS_AWAKE;
                if (armed && awake && holdsBack(reason)) {
                    // A display with a power group of its own stays on and isn't the phone's screen.
                    if (groupId != null && groupId.getInt(powerGroup) != DEFAULT_GROUP) return false;
                    tell(reason == REASON_POWER_BUTTON ? "power" : "reason " + reason);
                    note(Log.INFO, "screen off held back, reason " + reason);
                    return false;
                }
                if (awake) note(Log.INFO, "TV connected, screen off let through, reason " + reason + " armed=" + armed);
                return chain.proceed();
            });
            try {
                hookTimeout(pms);
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "no timeout hook; the black screen waits for your own timeout", t);
            }
            return;
        }
        module.log(Log.WARN, TAG, "no doze hook; power button and timeout lock as usual");
    }

    private Field groupIdField(Class<?> group) {
        try {
            return HdmiAspect.findField(group, "mGroupId");
        } catch (NoSuchFieldException e) {
            module.log(Log.WARN, TAG, "no power group id; every display is treated as the phone's screen");
            return null;
        }
    }

    // Only with the doze hook in place: without it a short timeout would lock the phone for real.
    private void hookTimeout(Class<?> pms) throws Exception {
        Field booted = HdmiAspect.findField(pms, "mBootCompleted");
        for (Method m : pms.getDeclaredMethods()) {
            if (!m.getName().equals("getScreenOffTimeoutLocked") || m.getReturnType() != long.class) continue;
            module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                long timeout = (long) chain.proceed();
                if (handler == null && booted.getBoolean(chain.getThisObject())) start(chain.getThisObject());
                return armed && tv != Display.INVALID_DISPLAY ? Math.min(timeout, SHORT_TIMEOUT_MS) : timeout;
            });
            shortensTimeout = true;
        }
        if (!shortensTimeout) throw new NoSuchMethodException("getScreenOffTimeoutLocked");
    }

    private void tell(String why) {
        handler.post(() -> {
            long now = SystemClock.uptimeMillis();
            if (!why.equals("power")) {
                if (now - lastHeld < 2_000) return;
                lastHeld = now;
            }
            try {
                context.sendOrderedBroadcastAsUser(new Intent(ACTION).setPackage("com.android.systemui").putExtra("why", why)
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND), UserHandle.getUserHandleForUid(0), null,
                        new BroadcastReceiver() {
                            @Override
                            public void onReceive(Context c, Intent intent) {
                                if (getResultCode() != Activity.RESULT_OK) unanswered();
                            }
                        }, handler, Activity.RESULT_CANCELED, null, null);
            } catch (Throwable t) {
                note(Log.ERROR, "could not reach System UI: " + t);
                unanswered();
            }
        });
    }

    private void unanswered() {
        note(Log.WARN, "System UI did not answer; screen off");
        try {
            PowerManager pm = context.getSystemService(PowerManager.class);
            goToSleep(pm, 0, FLAG_NO_DOZE);
        } catch (Throwable t) {
            note(Log.ERROR, "could not turn the screen off: " + t);
        }
    }

    static void goToSleep(PowerManager pm, int reason, int flags) throws Exception {
        pm.getClass().getMethod("goToSleep", long.class, int.class, int.class)
                .invoke(pm, SystemClock.uptimeMillis(), reason, flags);
    }

    private static boolean holdsBack(int reason) {
        switch (reason) {
            case REASON_DEVICE_ADMIN:
            case REASON_LID_SWITCH:
            case REASON_HDMI:
            case REASON_FORCE_SUSPEND:
            case REASON_QUIESCENT:
            case REASON_DISPLAY_GROUP_REMOVED:
            case REASON_DISPLAY_GROUPS_TURNED_OFF:
            case REASON_DEVICE_FOLD:
                return false;
            default:
                return true;
        }
    }

    private void hookNotifications(ClassLoader loader) throws Exception {
        Class<?> record = loader.loadClass("com.android.server.notification.NotificationRecord");
        for (String name : new String[] {"com.android.server.notification.NotificationAttentionHelper",
                "com.android.server.notification.NotificationManagerService"}) {
            Class<?> c;
            try {
                c = loader.loadClass(name);
            } catch (ClassNotFoundException e) {
                continue;
            }
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (!m.getName().equals("disableNotificationEffects") || m.getReturnType() != String.class
                        || p.length == 0 || p[0] != record) continue;
                module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                    startNow(chain.getThisObject());
                    Object r = chain.getArg(0);
                    if (tv != Display.INVALID_DISPLAY && r != null && !mayRing(r)) return "TV connected (hdmi-16x9)";
                    return chain.proceed();
                });
                return;
            }
        }
        module.log(Log.WARN, TAG, "no notification hook; notifications still ring on the TV");
    }

    private static boolean mayRing(Object record) throws Exception {
        String category = ((Notification) record.getClass().getMethod("getNotification").invoke(record)).category;
        if (Notification.CATEGORY_CALL.equals(category) || Notification.CATEGORY_ALARM.equals(category)) return true;
        AudioAttributes a = (AudioAttributes) record.getClass().getMethod("getAudioAttributes").invoke(record);
        return a != null && (a.getUsage() == AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                || a.getUsage() == AudioAttributes.USAGE_ALARM);
    }
}
