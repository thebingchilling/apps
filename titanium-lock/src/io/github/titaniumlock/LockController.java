package io.github.titaniumlock;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/** Decides when Titanium is locked, and puts a lock screen over every one of its screens. */
final class LockController implements Application.ActivityLifecycleCallbacks {
    private static final long BACKGROUND_LIMIT_MS = 60_000;

    final Store store;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable lockLater = this::lock;
    /** Every live screen, with its lock screen, or null if it isn't showing one. */
    private final Map<Activity, LockScreen> screens = new IdentityHashMap<>();
    private final Set<Activity> started = new HashSet<>();
    private final Set<Activity> securedByUs = new HashSet<>();
    private boolean locked = true;
    private long backgroundSince = -1;

    static void install(Application app) {
        LockController controller = new LockController(app);
        app.registerActivityLifecycleCallbacks(controller);
        BroadcastReceiver screenOff =
                new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        controller.lock();
                    }
                };
        app.registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    private LockController(Application app) {
        store = new Store(app);
    }

    void lock() {
        locked = true;
        for (Activity activity : new ArrayList<>(screens.keySet())) {
            LockScreen screen = screens.get(activity);
            if (screen != null) screen.reset();
            else cover(activity);
        }
    }

    void unlock() {
        locked = false;
        for (Map.Entry<Activity, LockScreen> entry : screens.entrySet()) {
            if (entry.getValue() != null) entry.getValue().dismiss();
            entry.setValue(null);
        }
    }

    private void cover(Activity activity) {
        if (!locked || activity.isFinishing() || activity.isDestroyed()) return;
        if (screens.get(activity) != null) return;
        LockScreen screen = new LockScreen(activity, this);
        screen.show();
        screens.put(activity, screen);
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle state) {
        screens.put(activity, null);
        // Keeps pages out of the recent-apps preview without blocking normal screenshots.
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(false);
    }

    @Override
    public void onActivityStarted(Activity activity) {
        handler.removeCallbacks(lockLater);
        if (backgroundSince >= 0
                && SystemClock.elapsedRealtime() - backgroundSince >= BACKGROUND_LIMIT_MS) {
            lock();
        }
        backgroundSince = -1;
        started.add(activity);
        cover(activity);
    }

    @Override
    public void onActivityStopped(Activity activity) {
        started.remove(activity);
        if (started.isEmpty()) {
            backgroundSince = SystemClock.elapsedRealtime();
            handler.postDelayed(lockLater, BACKGROUND_LIMIT_MS);
        }
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
        LockScreen screen = screens.remove(activity);
        if (screen != null) screen.dismiss();
        started.remove(activity);
        securedByUs.remove(activity);
    }

    // Before Android 13, blank the recent-apps preview by blocking capture while paused. Titanium
    // sets the same flag itself in incognito, so only undo it when it was added here.
    @Override
    public void onActivityPaused(Activity activity) {
        if (Build.VERSION.SDK_INT >= 33) return;
        int flags = activity.getWindow().getAttributes().flags;
        if ((flags & WindowManager.LayoutParams.FLAG_SECURE) == 0) {
            activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            securedByUs.add(activity);
        }
    }

    @Override
    public void onActivityResumed(Activity activity) {
        if (securedByUs.remove(activity)) {
            activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
