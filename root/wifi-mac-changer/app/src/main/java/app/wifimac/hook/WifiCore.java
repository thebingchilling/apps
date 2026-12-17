package app.wifimac.hook;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.Signature;
import android.media.AudioManager;
import android.net.MacAddress;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import app.wifimac.core.Config;
import app.wifimac.core.Mac;
import app.wifimac.core.Protocol;
import app.wifimac.core.Rule;
import app.wifimac.core.Ssid;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

/**
 * Everything that runs inside the system process.
 *
 * How it works: before each connection Android's Wi-Fi code
 * (ClientModeImpl.configureRandomizedMacAddress) asks
 * WifiConfigManager.getRandomizedMacAndUpdateIfNeeded() which MAC to use, then applies it
 * through the Wi-Fi driver. For networks on the user's list we let that method run as normal
 * and then swap its answer for our MAC, so Android itself applies it. If the network is set
 * to "Phone MAC" in Settings, ClientModeImpl.setCurrentMacToFactoryMac() runs instead; for
 * listed networks we send that through the randomized path.
 *
 * Safety rules, in order of importance:
 *  - Every hook body is wrapped; on any error Android's own result is used.
 *  - Hooks are only installed if every target matches; otherwise nothing is hooked.
 *  - After Protocol.MAX_ERRORS errors the module stops acting until the app re-enables it.
 *  - An empty or unreadable network list means "do nothing".
 *  - Nothing is written anywhere: no files, partitions, properties or Android settings.
 */
final class WifiCore {
    static final String TAG = "WifiMacChanger";

    private static final String SYSTEM_SERVICE_MANAGER = "com.android.server.SystemServiceManager";
    private static final String WIFI_SERVICE = "com.android.server.wifi.WifiService";
    private static final String CLIENT_MODE_IMPL = "com.android.server.wifi.ClientModeImpl";
    private static final String WIFI_CONFIG_MANAGER = "com.android.server.wifi.WifiConfigManager";

    /** Reuse the MAC for repeat lookups during one connection attempt. */
    private static final long SAME_ATTEMPT_MS = 30_000;
    /**
     * Churn guard: at most this many automatic (not user/timer requested) new MACs per window.
     * AOSP only asks at connect, but a ROM that asks more often must not cause reconnect loops.
     */
    private static final int MAX_AUTO_CHANGES = 6;
    private static final long AUTO_CHANGE_WINDOW_MS = 10 * 60_000;
    private static final long INIT_DELAY_MS = 20_000;
    private static final long RECEIVER_RETRY_MS = 15_000;
    private static final int RECEIVER_MAX_TRIES = 80;
    private static final long CALL_RECHECK_MS = 60_000;
    private static final long RECONNECT_DELAY_MS = 1_500;
    private static final long MIN_ROTATE_GAP_MS = 15_000;
    private static final long PREFS_RETRY_MS = 5_000;
    private static final int PREFS_MAX_TRIES = 120;
    private static final Object ROTATE_TOKEN = new Object();

    private static volatile WifiCore sInstance;

    private final XposedModule mod;
    private final Handler handler;

    // ---- status ----
    private final AtomicBoolean wifiSeen = new AtomicBoolean();
    private volatile boolean hooksInstalled;
    private volatile String state = Protocol.STATE_WAITING;
    private volatile String detail = "Waiting for Android's Wi-Fi service to start";
    private final AtomicInteger errors = new AtomicInteger();
    private final AtomicLong applied = new AtomicLong();

    // ---- config ----
    private volatile Config config = Config.EMPTY;
    private volatile boolean prefsLoaded;
    private boolean prefsWarned; // guarded by this
    private int prefsTries; // handler thread only
    private long lastRotateAt; // handler thread only, elapsedRealtime
    private SharedPreferences prefs; // guarded by this; kept so the listener stays registered
    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener;

    // ---- system access ----
    private volatile Context context;
    private Method configureMethod; // ClientModeImpl.configureRandomizedMacAddress
    private boolean receiverRegistered; // handler thread only
    private byte[] trustedCert; // handler thread only: signing cert of the module APK
    private boolean trustFailed; // handler thread only
    private int receiverTries; // handler thread only

    // ---- current connection (guarded by sessionLock) ----
    private final Object sessionLock = new Object();
    private String sessionKey;
    private int sessionNetId = -1;
    private String sessionMac;
    private long sessionAt; // elapsedRealtime when sessionMac was chosen
    private boolean forceNew;
    private final ArrayDeque<Long> autoChanges = new ArrayDeque<>();
    private boolean churnWarned;
    private final Map<String, Long> lastChange = new ConcurrentHashMap<>(); // wall clock

    // ---- rotation (handler thread only, except nextRotateWall) ----
    private int rotateGen;
    private AlarmManager.OnAlarmListener pendingAlarm;
    private volatile long nextRotateWall;

    private WifiCore(XposedModule mod) {
        this.mod = mod;
        HandlerThread thread = new HandlerThread(TAG);
        thread.start();
        this.handler = new Handler(thread.getLooper());
        this.prefsListener = (p, key) -> {
            try {
                if (key == null || Protocol.KEY_CONFIG.equals(key)) {
                    config = Config.parse(p.getString(Protocol.KEY_CONFIG, null));
                    handler.post(this::onConfigChanged);
                }
            } catch (Throwable t) {
                mod.log(Log.WARN, TAG, "Reading changed settings failed", t);
            }
        };
    }

    static void start(XposedModule mod, ClassLoader systemClassLoader) throws Throwable {
        if (sInstance != null) return;
        WifiCore core = new WifiCore(mod);
        sInstance = core;
        core.hookServiceLoading(systemClassLoader);
    }

    // =====================================================================================
    // Step 1: wait for Android to load its Wi-Fi code (it lives in its own class loader).
    // =====================================================================================

    private void hookServiceLoading(ClassLoader cl) throws Throwable {
        Class<?> ssm = cl.loadClass(SYSTEM_SERVICE_MANAGER);
        int hooked = 0;

        // Gives both the class loader and the service object (for a Context).
        Method fromJar = findMethod(ssm, "startServiceFromJar", String.class, String.class);
        if (fromJar != null) {
            mod.hook(fromJar).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object service = chain.proceed();
                try {
                    if (WIFI_SERVICE.equals(chain.getArg(0)) && service != null) {
                        onWifiServiceLoaded(service.getClass().getClassLoader(), service);
                    }
                } catch (Throwable t) {
                    mod.log(Log.ERROR, TAG, "Handling Wi-Fi service start failed", t);
                }
                return service;
            });
            hooked++;
        }

        // Backup in case the call above is inlined on this ROM.
        Method loadClass = findMethod(ssm, "loadClassFromLoader", String.class, ClassLoader.class);
        if (loadClass != null) {
            mod.hook(loadClass).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    if (WIFI_SERVICE.equals(chain.getArg(0)) && result instanceof Class) {
                        onWifiServiceLoaded(((Class<?>) result).getClassLoader(), null);
                    }
                } catch (Throwable t) {
                    mod.log(Log.ERROR, TAG, "Handling Wi-Fi class load failed", t);
                }
                return result;
            });
            hooked++;
        }

        if (hooked == 0) {
            setUnsupported("Android's system service loader was not found on this ROM");
            return;
        }
    }

    private void onWifiServiceLoaded(ClassLoader wifiClassLoader, Object service) {
        if (service != null && context == null) {
            try {
                Object c = service.getClass().getMethod("getContext").invoke(service);
                if (c instanceof Context) context = (Context) c;
            } catch (Throwable ignored) {
                // Other ways to get a Context are tried later.
            }
        }
        if (!wifiSeen.compareAndSet(false, true)) return;
        installWifiHooks(wifiClassLoader);
        handler.post(this::loadPrefsWithRetry);
        handler.postDelayed(this::initAfterBoot, INIT_DELAY_MS);
    }

    // =====================================================================================
    // Step 2: check every target, then hook. All or nothing.
    // =====================================================================================

    private void installWifiHooks(ClassLoader cl) {
        Method configure;
        Method factory;
        List<Method> getters = new ArrayList<>();
        try {
            Class<?> cmi = Class.forName(CLIENT_MODE_IMPL, false, cl);
            Class<?> wcm = Class.forName(WIFI_CONFIG_MANAGER, false, cl);
            configure = cmi.getDeclaredMethod("configureRandomizedMacAddress",
                    WifiConfiguration.class);
            factory = cmi.getDeclaredMethod("setCurrentMacToFactoryMac", WifiConfiguration.class);
            for (Method m : wcm.getDeclaredMethods()) {
                if (!m.getName().equals("getRandomizedMacAndUpdateIfNeeded")) continue;
                if (m.getReturnType() != MacAddress.class) continue;
                Class<?>[] p = m.getParameterTypes();
                boolean ok = (p.length == 1 && p[0] == WifiConfiguration.class)
                        || (p.length == 2 && p[0] == WifiConfiguration.class
                        && p[1] == boolean.class);
                if (ok) getters.add(m);
            }
            if (getters.isEmpty()) {
                throw new NoSuchMethodException(
                        "WifiConfigManager.getRandomizedMacAndUpdateIfNeeded(WifiConfiguration…)");
            }
            configure.setAccessible(true);
        } catch (Throwable t) {
            setUnsupported("Wi-Fi code on this ROM doesn't match: " + t);
            return;
        }

        List<XposedInterface.HookHandle> handles = new ArrayList<>();
        try {
            for (Method g : getters) {
                handles.add(mod.hook(g).setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(this::onGetRandomizedMac));
            }
            handles.add(mod.hook(factory).setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(this::onSetFactoryMac));
        } catch (Throwable t) {
            for (XposedInterface.HookHandle h : handles) {
                try {
                    h.unhook();
                } catch (Throwable ignored) {
                    // Best effort.
                }
            }
            setUnsupported("Couldn't hook Wi-Fi code: " + t);
            return;
        }

        configureMethod = configure;
        hooksInstalled = true;
        state = Protocol.STATE_READY;
        detail = "Hooked " + getters.size() + " MAC lookup(s) and the device-MAC path";
        mod.log(Log.INFO, TAG, "Ready: " + detail);
    }

    // =====================================================================================
    // Step 3: the hooks themselves. Android's own result is used on any problem.
    // =====================================================================================

    /** WifiConfigManager.getRandomizedMacAndUpdateIfNeeded(config[, isForSecondaryDbs]) */
    private Object onGetRandomizedMac(XposedInterface.Chain chain) throws Throwable {
        Object original = chain.proceed(); // keep Android's own bookkeeping as normal
        if (!isActive()) return original;
        try {
            captureContext(chain.getThisObject());
            List<Object> args = chain.getArgs();
            WifiConfiguration cfg = (WifiConfiguration) args.get(0);
            boolean secondary = args.size() > 1 && Boolean.TRUE.equals(args.get(1));
            String mac = chooseMac(cfg, secondary);
            return mac == null ? original : MacAddress.fromString(mac);
        } catch (Throwable t) {
            recordError("choosing a MAC", t);
            return original;
        }
    }

    /** ClientModeImpl.setCurrentMacToFactoryMac(config): used when Settings says "Phone MAC". */
    private Object onSetFactoryMac(XposedInterface.Chain chain) throws Throwable {
        if (isActive()) {
            try {
                WifiConfiguration cfg = (WifiConfiguration) chain.getArg(0);
                if (cfg != null && currentConfig().find(cfg.getKey()) != null) {
                    configureMethod.invoke(chain.getThisObject(), cfg);
                    return null;
                }
            } catch (Throwable t) {
                recordError("overriding the Phone MAC setting", t);
            }
        }
        return chain.proceed();
    }

    /** Returns the MAC to use, or null to keep Android's choice. Runs on Android's Wi-Fi thread. */
    private String chooseMac(WifiConfiguration cfg, boolean secondary) {
        if (cfg == null) return null;
        Rule rule = currentConfig().find(cfg.getKey());
        if (secondary) {
            // Second Wi-Fi connection to the same router (dual-band). Never reuse ours there.
            return rule != null && rule.isRandom() ? Mac.random() : null;
        }

        String mac;
        boolean changed;
        long now = SystemClock.elapsedRealtime();
        synchronized (sessionLock) {
            if (rule == null) {
                sessionKey = null;
                sessionNetId = -1;
                sessionMac = null;
                forceNew = false;
                handler.post(this::cancelRotation);
                return null;
            }
            boolean sameNetwork = rule.key.equals(sessionKey) && sessionMac != null;
            boolean sameAttempt = rule.isRandom() && !forceNew && sameNetwork
                    && now - sessionAt < SAME_ATTEMPT_MS;
            if (rule.isRandom() && !forceNew && sameNetwork && !sameAttempt) {
                while (!autoChanges.isEmpty()
                        && now - autoChanges.peekFirst() > AUTO_CHANGE_WINDOW_MS) {
                    autoChanges.pollFirst();
                }
                if (autoChanges.size() >= MAX_AUTO_CHANGES) {
                    sameAttempt = true; // keep the current MAC: Android is asking too often
                    if (!churnWarned) {
                        churnWarned = true;
                        mod.log(Log.WARN, TAG, "MAC requested unusually often on this ROM; "
                                + "keeping the current one to avoid reconnect loops");
                    }
                } else {
                    autoChanges.addLast(now);
                }
            }
            mac = rule.isCustom() ? rule.customMac : (sameAttempt ? sessionMac : Mac.random());
            changed = !rule.key.equals(sessionKey) || !mac.equals(sessionMac);
            if (!sameAttempt) sessionAt = now;
            sessionKey = rule.key;
            sessionNetId = cfg.networkId;
            sessionMac = mac;
            forceNew = false;
        }
        if (changed) {
            lastChange.put(rule.key, System.currentTimeMillis());
            mod.log(Log.INFO, TAG, "Using " + rule.mode + " MAC for " + Ssid.display(cfg.SSID));
        }
        applied.incrementAndGet();
        final int netId = cfg.networkId;
        final String key = rule.key;
        handler.post(() -> scheduleRotation(key, netId));
        return mac;
    }

    // =====================================================================================
    // Auto-rotate timer and "New MAC now". Runs on our own thread.
    // =====================================================================================

    private void scheduleRotation(String key, int netId) {
        Rule rule = config.find(key);
        if (!isActive() || rule == null || !rule.isRandom() || rule.rotateMinutes <= 0) {
            cancelRotation();
            return;
        }
        long base;
        synchronized (sessionLock) {
            if (!key.equals(sessionKey)) {
                cancelRotation();
                return;
            }
            base = sessionAt;
        }
        scheduleAt(key, netId, base + rule.rotateMinutes * 60_000L);
    }

    private void scheduleAt(String key, int netId, long triggerElapsed) {
        cancelRotation();
        final int gen = rotateGen;
        long now = SystemClock.elapsedRealtime();
        if (triggerElapsed < now) triggerElapsed = now;
        nextRotateWall = System.currentTimeMillis() + (triggerElapsed - now);
        Runnable fire = () -> {
            if (gen == rotateGen) onRotateDue(key, netId);
        };
        AlarmManager am = context != null ? context.getSystemService(AlarmManager.class) : null;
        if (am != null) {
            try {
                // Not a wake-up alarm: if the phone is asleep it fires when it wakes.
                AlarmManager.OnAlarmListener listener = fire::run;
                am.setExact(AlarmManager.ELAPSED_REALTIME, triggerElapsed, TAG, listener, handler);
                pendingAlarm = listener;
                return;
            } catch (Throwable t) {
                mod.log(Log.WARN, TAG, "Alarm unavailable, using a plain timer", t);
            }
        }
        handler.postAtTime(fire, ROTATE_TOKEN,
                SystemClock.uptimeMillis() + (triggerElapsed - now));
    }

    private void cancelRotation() {
        rotateGen++;
        nextRotateWall = 0;
        handler.removeCallbacksAndMessages(ROTATE_TOKEN);
        if (pendingAlarm != null) {
            try {
                AlarmManager am = context != null ? context.getSystemService(AlarmManager.class) : null;
                if (am != null) am.cancel(pendingAlarm);
            } catch (Throwable ignored) {
                // The generation check above already disarms it.
            }
            pendingAlarm = null;
        }
    }

    private void onRotateDue(String key, int netId) {
        nextRotateWall = 0;
        pendingAlarm = null;
        try {
            Rule rule = config.find(key);
            if (!isActive() || rule == null || !rule.isRandom() || rule.rotateMinutes <= 0) return;
            if (connectedNetworkId() != netId) return;
            if (inCall()) {
                mod.log(Log.INFO, TAG, "Rotation waiting for the call to end");
                scheduleAt(key, netId, SystemClock.elapsedRealtime() + CALL_RECHECK_MS);
                return;
            }
            reconnectWithNewMac(netId);
        } catch (Throwable t) {
            recordError("rotating on the timer", t);
        }
    }

    /** "New MAC now" from the app: only for a connected network that's on the list. */
    private void rotateNow() {
        if (!isActive()) return;
        WifiManager wm = wifi();
        if (wm == null) return;
        int netId = connectedNetworkId();
        if (netId == -1) return;
        WifiConfiguration cfg = findConfig(wm, netId);
        Rule rule = cfg == null ? null : config.find(cfg.getKey());
        if (rule == null || !rule.isRandom()) return;
        reconnectWithNewMac(netId);
    }

    private void reconnectWithNewMac(int netId) {
        WifiManager wm = wifi();
        if (wm == null) return;
        long now = SystemClock.elapsedRealtime();
        if (lastRotateAt != 0 && now - lastRotateAt < MIN_ROTATE_GAP_MS) {
            mod.log(Log.INFO, TAG, "Ignoring rotation: the last one was moments ago");
            return;
        }
        lastRotateAt = now;
        synchronized (sessionLock) {
            forceNew = true;
        }
        cancelRotation();
        mod.log(Log.INFO, TAG, "Reconnecting with a new MAC");
        wm.disconnect();
        handler.postDelayed(() -> connect(wm, netId), RECONNECT_DELAY_MS);
    }

    /** Reconnect to the same saved network. Android picks the MAC again, through our hook. */
    private void connect(WifiManager wm, int netId) {
        int now = connectedNetworkId();
        if (now != -1 && now != netId) {
            // The user (or Android) moved to another network meanwhile: leave it alone.
            mod.log(Log.INFO, TAG, "Skipping reconnect: now on a different network");
            return;
        }
        try {
            Class<?> listenerClass = Class.forName("android.net.wifi.WifiManager$ActionListener");
            InvocationHandler noop = (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    switch (method.getName()) {
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        default: return "WifiMacChangerListener";
                    }
                }
                return null;
            };
            Object listener = Proxy.newProxyInstance(listenerClass.getClassLoader(),
                    new Class<?>[]{listenerClass}, noop);
            WifiManager.class.getMethod("connect", int.class, listenerClass)
                    .invoke(wm, netId, listener);
        } catch (Throwable t) {
            mod.log(Log.WARN, TAG, "Direct reconnect unavailable, asking Wi-Fi to reconnect", t);
            try {
                wm.reconnect();
            } catch (Throwable t2) {
                recordError("reconnecting", t2);
            }
        }
    }

    // =====================================================================================
    // Config, app channel and status.
    // =====================================================================================

    /**
     * Called on Android's Wi-Fi thread: only reads memory, never calls out to Vector, so the
     * Wi-Fi thread can't be held up. Until settings have loaded the list is empty and Android
     * behaves normally.
     */
    private Config currentConfig() {
        return config;
    }

    /** Our thread only. Retries until Vector's settings service answers. */
    private void loadPrefsWithRetry() {
        loadPrefs();
        if (!prefsLoaded && ++prefsTries < PREFS_MAX_TRIES) {
            handler.postDelayed(this::loadPrefsWithRetry, PREFS_RETRY_MS);
        }
    }

    private synchronized void loadPrefs() {
        if (prefsLoaded) return;
        try {
            if (prefs == null) {
                prefs = mod.getRemotePreferences(Protocol.PREFS_GROUP);
                prefs.registerOnSharedPreferenceChangeListener(prefsListener);
            }
            config = Config.parse(prefs.getString(Protocol.KEY_CONFIG, null));
            prefsLoaded = true;
        } catch (Throwable t) {
            if (!prefsWarned) {
                prefsWarned = true;
                mod.log(Log.WARN, TAG, "Settings not readable yet; acting on no networks", t);
            }
        }
    }

    private void onConfigChanged() {
        String key;
        int netId;
        synchronized (sessionLock) {
            key = sessionKey;
            netId = sessionNetId;
        }
        if (key == null) {
            cancelRotation();
        } else {
            scheduleRotation(key, netId);
        }
    }

    private void initAfterBoot() {
        pinTrust();
        if (context == null) {
            try {
                Class<?> at = Class.forName("android.app.ActivityThread");
                Object thread = at.getMethod("currentActivityThread").invoke(null);
                Object c = at.getMethod("getSystemContext").invoke(thread);
                if (c instanceof Context) context = (Context) c;
            } catch (Throwable ignored) {
                // Picked up from Wi-Fi code on the first connection instead.
            }
        }
        ensureReceiver();
    }

    private void captureContext(Object wifiConfigManager) {
        if (context != null || wifiConfigManager == null) return;
        try {
            for (Class<?> c = wifiConfigManager.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    Field f = c.getDeclaredField("mContext");
                    f.setAccessible(true);
                    Object v = f.get(wifiConfigManager);
                    if (v instanceof Context) {
                        context = (Context) v;
                        handler.post(this::ensureReceiver);
                    }
                    return;
                } catch (NoSuchFieldException ignored) {
                    // Try the parent class.
                }
            }
        } catch (Throwable ignored) {
            // Optional.
        }
    }

    private void ensureReceiver() {
        if (receiverRegistered) return;
        Context c = context;
        if (c != null) {
            try {
                IntentFilter filter = new IntentFilter(Protocol.ACTION_COMMAND);
                if (Build.VERSION.SDK_INT >= 33) {
                    c.registerReceiver(receiver, filter, Protocol.PERMISSION, handler,
                            Context.RECEIVER_EXPORTED);
                } else {
                    c.registerReceiver(receiver, filter, Protocol.PERMISSION, handler);
                }
                receiverRegistered = true;
                mod.log(Log.INFO, TAG, "App channel ready");
                return;
            } catch (Throwable t) {
                if (receiverTries == 0) mod.log(Log.WARN, TAG, "App channel not ready yet", t);
            }
        }
        if (++receiverTries < RECEIVER_MAX_TRIES) {
            handler.postDelayed(this::ensureReceiver, RECEIVER_RETRY_MS);
        }
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            if (!appTrusted()) return; // ignore anything not from the genuine app
            try {
                String cmd = intent.getStringExtra(Protocol.EXTRA_CMD);
                if (Protocol.CMD_CONFIG.equals(cmd)) {
                    String json = intent.getStringExtra(Protocol.EXTRA_CONFIG);
                    if (json != null) {
                        config = Config.parse(json);
                        onConfigChanged();
                    }
                } else if (Protocol.CMD_ROTATE.equals(cmd)) {
                    rotateNow();
                } else if (Protocol.CMD_RESET_ERRORS.equals(cmd)) {
                    if (hooksInstalled && Protocol.STATE_STOPPED.equals(state)) {
                        errors.set(0);
                        state = Protocol.STATE_READY;
                        detail = "Re-enabled from the app";
                        mod.log(Log.INFO, TAG, detail);
                    }
                }
            } catch (Throwable t) {
                mod.log(Log.ERROR, TAG, "Handling app command failed", t);
            }
            sendStatus();
        }
    };

    private void sendStatus() {
        Context c = context;
        if (c == null || !appTrusted()) return;
        try {
            Intent i = new Intent(Protocol.ACTION_STATUS).setPackage(Protocol.APP_PACKAGE);
            i.putExtra(Protocol.EXTRA_STATE, state);
            i.putExtra(Protocol.EXTRA_DETAIL, detail);
            i.putExtra(Protocol.EXTRA_ERRORS, errors.get());
            i.putExtra(Protocol.EXTRA_APPLIED_COUNT, applied.get());
            i.putExtra(Protocol.EXTRA_CONFIG_RULES, config.rules().size());
            try {
                i.putExtra(Protocol.EXTRA_FRAMEWORK, mod.getFrameworkName() + " "
                        + mod.getFrameworkVersion() + " (API " + mod.getApiVersion() + ")");
            } catch (Throwable ignored) {
                // Optional.
            }

            WifiManager wm = wifi();
            if (wm != null) {
                WifiInfo info = wm.getConnectionInfo();
                if (info != null && info.getNetworkId() != -1) {
                    WifiConfiguration cfg = findConfig(wm, info.getNetworkId());
                    String key = cfg != null ? cfg.getKey() : null;
                    i.putExtra(Protocol.EXTRA_NET_KEY, key);
                    i.putExtra(Protocol.EXTRA_NET_SSID,
                            Ssid.display(cfg != null ? cfg.SSID : info.getSSID()));
                    i.putExtra(Protocol.EXTRA_NET_MAC, info.getMacAddress());
                    String session;
                    synchronized (sessionLock) {
                        session = sessionKey;
                    }
                    if (key != null && key.equals(session) && nextRotateWall > 0) {
                        i.putExtra(Protocol.EXTRA_NEXT_ROTATE, nextRotateWall);
                    }
                }
            }
            i.putExtra(Protocol.EXTRA_LAST_CHANGES, new JSONObject(lastChange).toString());
            c.sendBroadcast(i, Protocol.PERMISSION);
        } catch (Throwable t) {
            mod.log(Log.WARN, TAG, "Sending status failed", t);
        }
    }

    // =====================================================================================
    // Trust: only the genuine app (same signing key as the module Vector loaded) may send
    // commands or receive status. Protects against another app taking over our permission
    // name if this app is uninstalled while the hook is still running.
    // =====================================================================================

    /** Our thread only. Reads the signing certificate of the APK Vector loaded us from. */
    private void pinTrust() {
        if (trustedCert != null || trustFailed) return;
        Context c = context;
        if (c == null) return;
        try {
            String path = mod.getModuleApplicationInfo().sourceDir;
            PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(path,
                    PackageManager.GET_SIGNING_CERTIFICATES);
            Signature[] signers = pi == null || pi.signingInfo == null
                    ? null : pi.signingInfo.getApkContentsSigners();
            if (signers != null && signers.length == 1) {
                trustedCert = signers[0].toByteArray();
                return;
            }
            mod.log(Log.WARN, TAG, "Module signature unreadable; app channel stays closed");
        } catch (Throwable t) {
            mod.log(Log.WARN, TAG, "Reading module signature failed; app channel stays closed", t);
        }
        trustFailed = true;
    }

    /** Our thread only. Fails closed. */
    private boolean appTrusted() {
        pinTrust();
        Context c = context;
        if (trustedCert == null || c == null) return false;
        try {
            PackageManager pm = c.getPackageManager();
            PermissionInfo perm = pm.getPermissionInfo(Protocol.PERMISSION, 0);
            return Protocol.APP_PACKAGE.equals(perm.packageName)
                    && pm.hasSigningCertificate(Protocol.APP_PACKAGE, trustedCert,
                    PackageManager.CERT_INPUT_RAW_X509);
        } catch (Throwable t) {
            return false;
        }
    }

    // =====================================================================================
    // Helpers.
    // =====================================================================================

    private boolean isActive() {
        return hooksInstalled && Protocol.STATE_READY.equals(state);
    }

    private void recordError(String what, Throwable t) {
        mod.log(Log.ERROR, TAG, "Error while " + what + "; Android's normal behaviour used", t);
        int n = errors.incrementAndGet();
        if (n >= Protocol.MAX_ERRORS && Protocol.STATE_READY.equals(state)) {
            state = Protocol.STATE_STOPPED;
            detail = "Stopped after " + n + " errors (last while " + what + ": " + t + ")";
            mod.log(Log.ERROR, TAG, detail);
            handler.post(this::cancelRotation);
        }
    }

    private void setUnsupported(String why) {
        state = Protocol.STATE_UNSUPPORTED;
        detail = why;
        mod.log(Log.WARN, TAG, "Not supported, doing nothing: " + why);
    }

    private WifiManager wifi() {
        Context c = context;
        return c == null ? null : c.getSystemService(WifiManager.class);
    }

    private int connectedNetworkId() {
        WifiManager wm = wifi();
        if (wm == null) return -1;
        WifiInfo info = wm.getConnectionInfo();
        return info == null ? -1 : info.getNetworkId();
    }

    private static WifiConfiguration findConfig(WifiManager wm, int netId) {
        List<WifiConfiguration> list = wm.getConfiguredNetworks();
        if (list == null) return null;
        for (WifiConfiguration c : list) if (c.networkId == netId) return c;
        return null;
    }

    private boolean inCall() {
        Context c = context;
        AudioManager am = c == null ? null : c.getSystemService(AudioManager.class);
        return am != null && am.getMode() != AudioManager.MODE_NORMAL;
    }

    private static Method findMethod(Class<?> c, String name, Class<?>... params) {
        try {
            return c.getDeclaredMethod(name, params);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }
}
