package app.root.hdmi169;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.SurfaceControl;
import android.view.View;
import android.view.WindowManager;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedModule;

final class TvMode {
    private static final String TAG = "HdmiAspect";
    private static final String SETTING_TIMEOUT = "app_root_hdmi169_timeout";
    private static final int TYPE_STATUS_BAR = 2000;
    private static final int TYPE_NAVIGATION_BAR_PANEL = 2024;
    private static final int TYPE_NOTIFICATION_SHADE = 2040;
    // Hidden PRIVATE_FLAG_IS_ROUNDED_CORNERS_OVERLAY: drawn on the phone's own screen, never on a mirrored one.
    private static final int PHONE_SCREEN_ONLY = 1 << 20;
    private static final int PLAYER_STATE_STARTED = 2;

    private final XposedModule module;
    private final Context context;
    private final Handler main;
    private final ContentResolver settings;
    private final Set<Object> watched = Collections.newSetFromMap(new WeakHashMap<>());
    private final List<Runnable> listening = new ArrayList<>();
    private boolean connected;
    private Boolean armed;
    private View black;

    TvMode(XposedModule module, Context context, Handler main) {
        this.module = module;
        this.context = context;
        this.main = main;
        this.settings = context.getContentResolver();
        restoreTimeout();
        // System UI's own windows don't exist yet if it restarted with the TV connected.
        main.postDelayed(this::recheck, 10_000);
    }

    // Calls, sounds and the lock screen only matter with a TV, so nothing wakes for them without one.
    private void listen() {
        BroadcastReceiver server = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                setResultCode(Activity.RESULT_OK);
                String why = intent.getStringExtra("why");
                note(Log.INFO, "asked for the black screen: " + why, null);
                if ("power".equals(why) && black != null) {
                    hide();
                } else {
                    show();
                    // The screen-off was held back for this; if no black screen came up, let it happen.
                    if (black == null) sleep();
                }
            }
        };
        register(server, new IntentFilter(ServerSide.ACTION), "android.permission.DEVICE_POWER");
        BroadcastReceiver state = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                recheck();
            }
        };
        IntentFilter filter = new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        register(state, filter, null);
        try {
            AudioManager audio = context.getSystemService(AudioManager.class);
            AudioManager.OnModeChangedListener mode = m -> calls();
            audio.addOnModeChangedListener(main::post, mode);
            listening.add(() -> audio.removeOnModeChangedListener(mode));
            AudioManager.AudioPlaybackCallback playback = new AudioManager.AudioPlaybackCallback() {
                @Override
                public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                    main.post(TvMode.this::calls);
                }
            };
            audio.registerAudioPlaybackCallback(playback, main);
            listening.add(() -> audio.unregisterAudioPlaybackCallback(playback));
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "no audio listeners; calls are seen through the phone state only", t);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
                KeyguardManager.KeyguardLockedStateListener lock = locked -> recheck();
                keyguard.addKeyguardLockedStateListener(main::post, lock);
                listening.add(() -> keyguard.removeKeyguardLockedStateListener(lock));
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "no lock screen listener; screen on and off are used instead", t);
            }
        }
    }

    private void register(BroadcastReceiver receiver, IntentFilter filter, String permission) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, permission, main, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter, permission, main);
        }
        listening.add(() -> context.unregisterReceiver(receiver));
    }

    private void listen(boolean on) {
        try {
            if (on) listen();
        } catch (Throwable t) {
            note(Log.ERROR, "black screen not started", t);
        }
        if (on) return;
        for (Runnable stop : listening) {
            try {
                stop.run();
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "a listener was left on", t);
            }
        }
        listening.clear();
    }

    void connected(boolean on) {
        if (on != connected) {
            note(Log.INFO, on ? "System UI sees the TV" : "System UI sees no TV", null);
            listen(on);
        }
        connected = on;
        keepOffTv(on);
        if (!on) hide();
        calls();
    }

    // Walking away with the cable pulled must not leave an unlocked phone behind.
    void unplugged() {
        boolean wasBlack = black != null;
        connected(false);
        if (wasBlack) sleep();
    }

    private void sleep() {
        try {
            PowerManager pm = context.getSystemService(PowerManager.class);
            ServerSide.goToSleep(pm, 0, ServerSide.FLAG_NO_DOZE);
            note(Log.INFO, "screen turned off", null);
        } catch (Throwable t) {
            note(Log.ERROR, "could not turn the screen off", t);
        }
    }

    private boolean busy() {
        try {
            TelecomManager telecom = context.getSystemService(TelecomManager.class);
            if (telecom != null && (telecom.isInCall())) return true;
        } catch (Throwable t) {
            return true;
        }
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio == null) return false;
        if (audio.getMode() != AudioManager.MODE_NORMAL) return true;
        for (AudioPlaybackConfiguration c : audio.getActivePlaybackConfigurations()) {
            if (!playing(c)) continue;
            int usage = c.getAudioAttributes().getUsage();
            if (usage == AudioAttributes.USAGE_ALARM || usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                    || usage == AudioAttributes.USAGE_VOICE_COMMUNICATION) return true;
        }
        return false;
    }

    // The list also holds idle and paused players, such as a phone app's ringtone player kept open.
    private static boolean playing(AudioPlaybackConfiguration c) {
        try {
            return (int) c.getClass().getMethod("getPlayerState").invoke(c) == PLAYER_STATE_STARTED;
        } catch (Throwable t) {
            return true;
        }
    }

    private boolean locked() {
        KeyguardManager km = context.getSystemService(KeyguardManager.class);
        return km == null || km.isKeyguardLocked();
    }

    private void calls() {
        if (!connected) {
            arm(false, "not connected");
            return;
        }
        try {
            boolean busy = busy();
            if (busy && black != null) hide();
            if (black != null && locked()) hide();
            boolean locked = locked();
            arm(connected && !busy && !locked, "connected=" + connected
                    + " busy=" + busy + " locked=" + locked);
        } catch (Throwable t) {
            note(Log.ERROR, "could not check calls and the lock screen", t);
            arm(false, "error");
        }
    }

    // Right after unlocking the lock screen can still count as showing, and nothing else fires later.
    private void recheck() {
        calls();
        if (!connected) return;
        keepOffTv(true);
        main.postDelayed(this::calls, 1_000);
        main.postDelayed(this::calls, 3_000);
    }

    private void arm(boolean on, String why) {
        if (armed != null && armed == on) return;
        armed = on;
        note(Log.INFO, (on ? "armed" : "disarmed") + " (" + why + ")", null);
        Settings.Global.putString(settings, ServerSide.SETTING_ARMED, on ? ServerSide.armedStamp(context) : null);
    }

    // Versions up to 3.9 changed the user's own timeout setting and could leave it changed.
    private void restoreTimeout() {
        try {
            String saved = Settings.Global.getString(settings, SETTING_TIMEOUT);
            if (saved == null) return;
            Settings.System.putInt(settings, Settings.System.SCREEN_OFF_TIMEOUT, Integer.parseInt(saved));
            Settings.Global.putString(settings, SETTING_TIMEOUT, null);
        } catch (Throwable t) {
            note(Log.ERROR, "could not restore the screen timeout", t);
        }
    }

    private void show() {
        try {
            if (black != null) return;
            if (!connected || busy() || locked()) {
                note(Log.INFO, "no black screen: connected=" + connected
                        + " busy=" + busy() + " locked=" + locked(), null);
                return;
            }
            GestureDetector taps = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDoubleTapEvent(MotionEvent e) {
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) hide();
                    return true;
                }
            }, main);
            View view = new View(context) {
                @Override
                public boolean onTouchEvent(MotionEvent e) {
                    taps.onTouchEvent(e);
                    return true;
                }
            };
            view.setBackgroundColor(Color.BLACK);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                    TYPE_NAVIGATION_BAR_PANEL,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_FULLSCREEN
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.OPAQUE);
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            lp.setFitInsetsTypes(0);
            lp.screenBrightness = 0f;
            lp.setTitle("HdmiBlackScreen");
            Field flags = WindowManager.LayoutParams.class.getField("privateFlags");
            flags.setInt(lp, flags.getInt(lp) | PHONE_SCREEN_ONLY);
            context.getSystemService(WindowManager.class).addView(view, lp);
            black = view;
            note(Log.INFO, "black screen on", null);
        } catch (Throwable t) {
            note(Log.ERROR, "could not show the black screen", t);
        }
    }

    private void hide() {
        View view = black;
        if (view == null) return;
        black = null;
        try {
            context.getSystemService(WindowManager.class).removeViewImmediate(view);
            note(Log.INFO, "black screen off", null);
            // Restarts the screen timeout; otherwise it has long run out and the black screen returns at once.
            PowerManager pm = context.getSystemService(PowerManager.class);
            pm.getClass().getMethod("userActivity", long.class, boolean.class).invoke(pm, SystemClock.uptimeMillis(), false);
        } catch (Throwable t) {
            note(Log.ERROR, "could not remove the black screen", t);
        }
    }

    private void keepOffTv(boolean on) {
        try {
            Class<?> global = Class.forName("android.view.WindowManagerGlobal");
            Object windows = global.getMethod("getInstance").invoke(null);
            for (Object v : (List<?>) global.getMethod("getWindowViews").invoke(windows)) {
                View view = (View) v;
                if (!(view.getLayoutParams() instanceof WindowManager.LayoutParams lp)
                        || lp.type != TYPE_STATUS_BAR && lp.type != TYPE_NOTIFICATION_SHADE) continue;
                Object root = View.class.getMethod("getViewRootImpl").invoke(view);
                if (root == null) continue;
                if (on && !watched.contains(root)) {
                    watch(root);
                    watched.add(root);
                }
                try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
                    if (phoneOnly(t, root, on)) t.apply();
                }
            }
        } catch (Throwable t) {
            note(Log.ERROR, "could not keep notifications off the TV", t);
        }
    }

    private static boolean phoneOnly(SurfaceControl.Transaction t, Object root, boolean on) throws Exception {
        SurfaceControl surface = (SurfaceControl) root.getClass().getMethod("getSurfaceControl").invoke(root);
        if (surface == null || !surface.isValid()) return false;
        SurfaceControl.Transaction.class.getMethod("setSkipScreenshot", SurfaceControl.class, boolean.class)
                .invoke(t, surface, on);
        return true;
    }

    // The shade gets a new surface each time it opens, which starts without the mark.
    private void watch(Object root) throws Exception {
        Class<?> callback = Class.forName("android.view.ViewRootImpl$SurfaceChangedCallback");
        WeakReference<Object> window = new WeakReference<>(root);
        Object proxy = Proxy.newProxyInstance(callback.getClassLoader(), new Class<?>[] {callback}, (self, method, args) -> {
            switch (method.getName()) {
                case "surfaceCreated":
                case "surfaceReplaced":
                    try {
                        Object r = window.get();
                        if (connected && r != null) phoneOnly((SurfaceControl.Transaction) args[0], r, true);
                    } catch (Throwable t) {
                        module.log(Log.ERROR, TAG, "notification shade may show on the TV", t);
                    }
                    return null;
                case "equals":
                    return self == args[0];
                case "hashCode":
                    return System.identityHashCode(self);
                case "toString":
                    return TAG;
                default:
                    return null;
            }
        });
        root.getClass().getMethod("addSurfaceChangedCallback", callback).invoke(root, proxy);
    }

    void note(int priority, String message, Throwable t) {
        module.log(priority, TAG, message, t);
        ServerSide.status(settings, message + (t == null ? "" : ": " + t));
    }
}
