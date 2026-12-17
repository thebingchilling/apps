package app.wifimac.ui;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.List;

import app.wifimac.core.Config;
import app.wifimac.core.Protocol;
import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * Keeps the network list in three places, written together:
 *  - this app's own storage (what the screen shows),
 *  - Vector's remote preferences (what the hook reads at boot),
 *  - a broadcast to the running hook (so changes apply without a restart).
 */
final class ConfigStore {
    private static final String TAG = "WifiMacChanger";
    private static final String LOCAL_PREFS = "local";

    interface Listener {
        void onServiceChanged();
    }

    private static ConfigStore sInstance;

    private final Context app;
    private final SharedPreferences local;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile XposedService service;
    private Listener listener;

    static synchronized ConfigStore get(Context c) {
        if (sInstance == null) sInstance = new ConfigStore(c.getApplicationContext());
        return sInstance;
    }

    private ConfigStore(Context app) {
        this.app = app;
        this.local = app.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE);
        XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
            @Override
            public void onServiceBind(XposedService s) {
                service = s;
                pushToRemote(load());
                main.post(ConfigStore.this::notifyListener);
            }

            @Override
            public void onServiceDied(XposedService s) {
                if (service == s) service = null;
                main.post(ConfigStore.this::notifyListener);
            }
        });
    }

    void setListener(Listener l) {
        listener = l;
    }

    private void notifyListener() {
        if (listener != null) listener.onServiceChanged();
    }

    XposedService service() {
        return service;
    }

    /** True if Vector has granted the System Framework scope. */
    boolean hasSystemScope() {
        XposedService s = service;
        if (s == null) return false;
        try {
            List<String> scope = s.getScope();
            return scope != null && scope.contains("system");
        } catch (Throwable t) {
            return false;
        }
    }

    Config load() {
        return Config.parse(local.getString(Protocol.KEY_CONFIG, null));
    }

    /** Saves everywhere. Returns false if Vector isn't connected (saved locally only). */
    boolean save(Config config) {
        String json = config.toJson();
        local.edit().putString(Protocol.KEY_CONFIG, json).apply();
        boolean remote = pushToRemote(config);
        sendCommand(new Intent().putExtra(Protocol.EXTRA_CMD, Protocol.CMD_CONFIG)
                .putExtra(Protocol.EXTRA_CONFIG, json));
        return remote;
    }

    private boolean pushToRemote(Config config) {
        XposedService s = service;
        if (s == null) return false;
        try {
            s.getRemotePreferences(Protocol.PREFS_GROUP).edit()
                    .putString(Protocol.KEY_CONFIG, config.toJson()).apply();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Saving to Vector failed", t);
            return false;
        }
    }

    void sendCommand(String cmd) {
        sendCommand(new Intent().putExtra(Protocol.EXTRA_CMD, cmd));
    }

    private void sendCommand(Intent extras) {
        Intent i = new Intent(Protocol.ACTION_COMMAND).putExtras(extras);
        // Only receivers holding our signature permission get it: the system process and us.
        app.sendBroadcast(i, Protocol.PERMISSION);
    }
}
