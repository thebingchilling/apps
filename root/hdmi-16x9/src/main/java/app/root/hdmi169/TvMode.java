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
import android.view.View;
import android.view.WindowManager;

import java.util.List;

import io.github.libxposed.api.XposedModule;

final class TvMode {
    private static final String TAG = "HdmiAspect";
    private static final String SETTING_NOTIFY = "app_root_hdmi169_notify";
    private static final String SHOW_NOTIFICATIONS = "smart_view_show_notification_on";
    private static final String UNSET = "unset";
    private static final String SETTING_TIMEOUT = "app_root_hdmi169_timeout";
    private static final int SHORT_TIMEOUT_MS = 10_000;
    private static final int TYPE_INTERNAL_PRESENTATION = 2407;
    private static final int TYPE_SECURE_SYSTEM_OVERLAY = 2015;
    private static final int PLAYER_STATE_STARTED = 2;
    private static final int INTERNAL_PRESENTATION_ONLY = Integer.MIN_VALUE;

    private final XposedModule module;
    private final Context context;
    private final Handler main;
    private final ContentResolver settings;
    private final boolean samsung;
    private boolean connected;
    private Boolean armed;
    private View black;

    TvMode(XposedModule module, Context context, Handler main) {
        this.module = module;
        this.context = context;
        this.main = main;
        this.settings = context.getContentResolver();
        this.samsung = hasInternalPresentation();
        try {
            listen();
        } catch (Throwable t) {
            note(Log.ERROR, "black screen not started", t);
        }
    }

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
            audio.addOnModeChangedListener(main::post, mode -> calls());
            audio.registerAudioPlaybackCallback(new AudioManager.AudioPlaybackCallback() {
                @Override
                public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                    calls();
                }
            }, main);
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "no audio listeners; calls are seen through the phone state only", t);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                context.getSystemService(KeyguardManager.class).addKeyguardLockedStateListener(main::post, locked -> recheck());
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
    }

    void connected(boolean on) {
        if (on != connected) note(Log.INFO, on ? "System UI sees the TV" : "System UI sees no TV", null);
        connected = on;
        notifications(on);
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
        try {
            boolean busy = busy();
            if (busy && black != null) hide();
            if (black != null && locked()) hide();
            boolean locked = locked();
            arm(connected && samsung && !busy && !locked, "connected=" + connected + " samsung=" + samsung
                    + " busy=" + busy + " locked=" + locked);
        } catch (Throwable t) {
            note(Log.ERROR, "could not check calls and the lock screen", t);
            arm(false, "error");
        }
    }

    // Right after unlocking the lock screen can still count as showing, and nothing else fires later.
    private void recheck() {
        calls();
        main.postDelayed(this::calls, 1_000);
        main.postDelayed(this::calls, 3_000);
    }

    private void arm(boolean on, String why) {
        if (armed != null && armed == on) return;
        armed = on;
        note(Log.INFO, (on ? "armed" : "disarmed") + " (" + why + ")", null);
        Settings.Global.putString(settings, ServerSide.SETTING_ARMED, on ? ServerSide.armedStamp(context) : null);
        shortTimeout(on);
    }

    // Only while armed: on the lock screen or in a call a short timeout would lock the phone for real.
    private void shortTimeout(boolean on) {
        try {
            String saved = Settings.Global.getString(settings, SETTING_TIMEOUT);
            if (on) {
                if (saved == null) {
                    int current = Settings.System.getInt(settings, Settings.System.SCREEN_OFF_TIMEOUT, 30_000);
                    Settings.Global.putString(settings, SETTING_TIMEOUT, String.valueOf(current));
                }
                Settings.System.putInt(settings, Settings.System.SCREEN_OFF_TIMEOUT, SHORT_TIMEOUT_MS);
            } else if (saved != null) {
                Settings.System.putInt(settings, Settings.System.SCREEN_OFF_TIMEOUT, Integer.parseInt(saved));
                Settings.Global.putString(settings, SETTING_TIMEOUT, null);
            }
        } catch (Throwable t) {
            note(Log.ERROR, "could not change the screen timeout", t);
        }
    }

    private void show() {
        try {
            if (black != null) return;
            if (!connected || !samsung || busy() || locked()) {
                note(Log.INFO, "no black screen: connected=" + connected + " samsung=" + samsung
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
                    TYPE_INTERNAL_PRESENTATION,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_FULLSCREEN
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.OPAQUE);
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            lp.setFitInsetsTypes(0);
            lp.screenBrightness = 0f;
            lp.setTitle("HdmiBlackScreen");
            // Samsung's tag that keeps a window off mirrored displays; without it the TV would go black too.
            lp.getClass().getMethod("semAddExtensionFlags", int.class).invoke(lp, INTERNAL_PRESENTATION_ONLY);
            WindowManager wm = context.getSystemService(WindowManager.class);
            try {
                wm.addView(view, lp);
            } catch (RuntimeException e) {
                note(Log.WARN, "window type " + lp.type + " refused, using a system overlay", e);
                lp.type = TYPE_SECURE_SYSTEM_OVERLAY;
                wm.addView(view, lp);
            }
            black = view;
            note(Log.INFO, "black screen on (window type " + lp.type + ")", null);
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

    // Smart View's "show notifications on the connected device" off: System UI then keeps the
    // status bar, shade, pop-ups and edge lighting off the TV. Your value comes back on unplugging.
    private void notifications(boolean hide) {
        try {
            String saved = Settings.Global.getString(settings, SETTING_NOTIFY);
            if (hide) {
                if (saved == null) {
                    String current = Settings.Global.getString(settings, SHOW_NOTIFICATIONS);
                    Settings.Global.putString(settings, SETTING_NOTIFY, current == null ? UNSET : current);
                }
                Settings.Global.putString(settings, SHOW_NOTIFICATIONS, "0");
            } else if (saved != null) {
                Settings.Global.putString(settings, SHOW_NOTIFICATIONS, UNSET.equals(saved) ? null : saved);
                Settings.Global.putString(settings, SETTING_NOTIFY, null);
            }
        } catch (Throwable t) {
            note(Log.ERROR, "could not change notifications on the TV", t);
        }
    }

    private void note(int priority, String message, Throwable t) {
        module.log(priority, TAG, message, t);
        ServerSide.status(settings, message + (t == null ? "" : ": " + t));
    }

    private static boolean hasInternalPresentation() {
        try {
            WindowManager.LayoutParams.class.getMethod("semAddExtensionFlags", int.class);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
