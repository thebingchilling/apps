package app.root.hdmi169;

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
    private static final int TYPE_INTERNAL_PRESENTATION = 2407;
    private static final int INTERNAL_PRESENTATION_ONLY = Integer.MIN_VALUE;

    private final XposedModule module;
    private final Context context;
    private final Handler main;
    private final ContentResolver settings;
    private final boolean samsung;
    private boolean connected;
    private boolean hiddenByCall;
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
            module.log(Log.ERROR, TAG, "black screen not started", t);
        }
    }

    private void listen() {
        BroadcastReceiver server = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                String why = intent.getStringExtra("why");
                module.log(Log.INFO, TAG, "asked for the black screen: " + why);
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
                calls();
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
                context.getSystemService(KeyguardManager.class).addKeyguardLockedStateListener(main::post, locked -> calls());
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
            pm.getClass().getMethod("goToSleep", long.class).invoke(pm, SystemClock.uptimeMillis());
            module.log(Log.INFO, TAG, "screen turned off");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "could not turn the screen off", t);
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
            int usage = c.getAudioAttributes().getUsage();
            if (usage == AudioAttributes.USAGE_ALARM || usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                    || usage == AudioAttributes.USAGE_VOICE_COMMUNICATION) return true;
        }
        return false;
    }

    private boolean locked() {
        KeyguardManager km = context.getSystemService(KeyguardManager.class);
        return km == null || km.isKeyguardLocked();
    }

    private void calls() {
        try {
            boolean busy = busy();
            if (busy && black != null) {
                hide();
                hiddenByCall = true;
            } else if (!busy && hiddenByCall) {
                hiddenByCall = false;
                show();
            }
            if (black != null && locked()) hide();
            arm(connected && samsung && !busy && !locked());
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "could not check calls and the lock screen", t);
            arm(false);
        }
    }

    private void arm(boolean on) {
        if (armed != null && armed == on) return;
        armed = on;
        module.log(Log.INFO, TAG, on ? "armed" : "disarmed");
        Settings.Global.putString(settings, ServerSide.SETTING_ARMED, on ? ServerSide.bootCount(context) : null);
    }

    private void show() {
        try {
            if (black != null) return;
            if (!connected || !samsung || busy() || locked()) {
                module.log(Log.INFO, TAG, "no black screen: connected=" + connected + " samsung=" + samsung
                        + " busy=" + busy() + " locked=" + locked());
                return;
            }
            View view = new View(context) {
                private float downX;
                private float downY;

                @Override
                public boolean onTouchEvent(MotionEvent e) {
                    if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        downX = e.getRawX();
                        downY = e.getRawY();
                    } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE
                            && Math.hypot(e.getRawX() - downX, e.getRawY() - downY) > 100 * getResources().getDisplayMetrics().density) {
                        hide();
                    }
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
            context.getSystemService(WindowManager.class).addView(view, lp);
            black = view;
            module.log(Log.INFO, TAG, "black screen on");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "could not show the black screen", t);
        }
    }

    private void hide() {
        View view = black;
        if (view == null) return;
        black = null;
        try {
            context.getSystemService(WindowManager.class).removeViewImmediate(view);
            module.log(Log.INFO, TAG, "black screen off");
            // Restarts the screen timeout; otherwise it has long run out and the black screen returns at once.
            PowerManager pm = context.getSystemService(PowerManager.class);
            pm.getClass().getMethod("userActivity", long.class, boolean.class).invoke(pm, SystemClock.uptimeMillis(), false);
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "could not remove the black screen", t);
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
            module.log(Log.ERROR, TAG, "could not change notifications on the TV", t);
        }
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
