package io.github.titaniumlock;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

final class LockController implements Application.ActivityLifecycleCallbacks {
    final Store store;
    private final Map<Activity, LockScreen> screens = new IdentityHashMap<>();
    private final Set<Activity> started = new HashSet<>();
    private boolean locked = true;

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
        activity.setRecentsScreenshotEnabled(false);
    }

    @Override
    public void onActivityStarted(Activity activity) {
        started.add(activity);
        cover(activity);
    }

    @Override
    public void onActivityStopped(Activity activity) {
        started.remove(activity);
        // A rotation or theme change restarts the screen without anyone leaving the app.
        if (started.isEmpty() && !activity.isChangingConfigurations()) lock();
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
        LockScreen screen = screens.remove(activity);
        if (screen != null) screen.dismiss();
        started.remove(activity);
    }

    @Override
    public void onActivityPaused(Activity activity) {}

    @Override
    public void onActivityResumed(Activity activity) {}

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
