package app.wifimac.hook;

import android.net.MacAddress;
import android.net.wifi.WifiConfiguration;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import app.wifimac.core.Mac;
import app.wifimac.core.MacPolicy;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

/**
 * Everything that runs inside the system process. One hook, one rule:
 * forgetting a Wi-Fi network and rejoining it gives it a fresh random MAC.
 *
 * Android stores one random MAC on every saved network. It comes from
 * WifiConfigManager.getPersistentMacAddress(config), which normally works it out from the
 * network's name, so forgetting and rejoining gives the same MAC again. This hook changes only
 * that method's answer:
 *  - network already saved: return the MAC it already has (what Android does anyway);
 *  - newly saved network (stored MAC is Android's placeholder): return a fresh random MAC.
 * Android then stores, applies and keeps that MAC exactly as it does its own.
 *
 * Safety:
 *  - The hook is installed only if the method exists with the exact expected signature.
 *  - On any error, Android's own answer is used. After 3 errors the hook stops acting.
 *  - Nothing is written by this module: no files, partitions, properties or settings.
 *    (Android saves the network's MAC in its own Wi-Fi store, as it always does.)
 *  - The hook only reads memory and never blocks Android's Wi-Fi thread.
 */
final class WifiCore {
    static final String TAG = "WifiMacChanger";

    private static final String SYSTEM_SERVICE_MANAGER = "com.android.server.SystemServiceManager";
    private static final String WIFI_SERVICE = "com.android.server.wifi.WifiService";
    private static final String WIFI_CONFIG_MANAGER = "com.android.server.wifi.WifiConfigManager";
    private static final int MAX_ERRORS = 3;

    private static volatile WifiCore sInstance;

    private final XposedModule mod;
    private final AtomicBoolean wifiSeen = new AtomicBoolean();
    private final AtomicInteger errors = new AtomicInteger();
    private volatile boolean active;
    /** Hidden WifiConfiguration flags for networks Android or apps create, or null. */
    private volatile Field[] managedFlags = new Field[0];
    /** Hidden WifiConfiguration.macRandomizationSetting, or null. */
    private volatile Field macSetting;

    private WifiCore(XposedModule mod) {
        this.mod = mod;
    }

    static void start(XposedModule mod, ClassLoader systemClassLoader) throws Throwable {
        if (sInstance != null) return;
        WifiCore core = new WifiCore(mod);
        sInstance = core;
        core.hookServiceLoading(systemClassLoader);
    }

    // =====================================================================================
    // Step 1: wait for Android to load its Wi-Fi code (it has its own class loader).
    // =====================================================================================

    private void hookServiceLoading(ClassLoader cl) throws Throwable {
        Class<?> ssm = cl.loadClass(SYSTEM_SERVICE_MANAGER);
        int hooked = 0;

        Method fromJar = findMethod(ssm, "startServiceFromJar", String.class, String.class);
        if (fromJar != null) {
            mod.hook(fromJar).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object service = chain.proceed();
                try {
                    if (WIFI_SERVICE.equals(chain.getArg(0)) && service != null) {
                        onWifiClassLoader(service.getClass().getClassLoader());
                    }
                } catch (Throwable t) {
                    mod.log(Log.ERROR, TAG, "Handling Wi-Fi service start failed", t);
                }
                return service;
            });
            hooked++;
        }

        // Backup, in case the call above is inlined on this ROM.
        Method loadClass = findMethod(ssm, "loadClassFromLoader", String.class, ClassLoader.class);
        if (loadClass != null) {
            mod.hook(loadClass).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    if (WIFI_SERVICE.equals(chain.getArg(0)) && result instanceof Class) {
                        onWifiClassLoader(((Class<?>) result).getClassLoader());
                    }
                } catch (Throwable t) {
                    mod.log(Log.ERROR, TAG, "Handling Wi-Fi class load failed", t);
                }
                return result;
            });
            hooked++;
        }

        if (hooked == 0) {
            mod.log(Log.WARN, TAG, "Not supported, doing nothing: system service loader not found");
        }
    }

    private void onWifiClassLoader(ClassLoader wifiClassLoader) {
        if (!wifiSeen.compareAndSet(false, true)) return;
        installHook(wifiClassLoader);
    }

    // =====================================================================================
    // Step 2: check the target exactly, then hook it.
    // =====================================================================================

    private void installHook(ClassLoader cl) {
        Method target;
        try {
            Class<?> wcm = Class.forName(WIFI_CONFIG_MANAGER, false, cl);
            target = wcm.getDeclaredMethod("getPersistentMacAddress", WifiConfiguration.class);
            if (target.getReturnType() != MacAddress.class) {
                throw new NoSuchMethodException("getPersistentMacAddress returns "
                        + target.getReturnType().getName());
            }
        } catch (Throwable t) {
            mod.log(Log.WARN, TAG, "Not supported, doing nothing: Wi-Fi code on this ROM "
                    + "doesn't match (" + t + ")");
            return;
        }

        java.util.List<Field> flags = new java.util.ArrayList<>();
        for (String name : new String[]{
                "ephemeral", "fromWifiNetworkSuggestion", "fromWifiNetworkSpecifier"}) {
            try {
                Field f = WifiConfiguration.class.getField(name);
                if (f.getType() == boolean.class) flags.add(f);
            } catch (Throwable ignored) {
                // Missing on this version: that kind of network is treated as user-saved.
            }
        }
        managedFlags = flags.toArray(new Field[0]);
        try {
            Field f = WifiConfiguration.class.getField("macRandomizationSetting");
            macSetting = f.getType() == int.class ? f : null;
        } catch (Throwable ignored) {
            macSetting = null;
        }

        try {
            mod.hook(target).setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(this::onGetPersistentMac);
        } catch (Throwable t) {
            mod.log(Log.WARN, TAG, "Not supported, doing nothing: couldn't hook (" + t + ")");
            return;
        }
        active = true;
        mod.log(Log.INFO, TAG, "Ready: forgetting a network now gives it a new MAC on rejoin");
    }

    // =====================================================================================
    // Step 3: the hook. Runs on Android's Wi-Fi thread; only reads memory.
    // =====================================================================================

    /** WifiConfigManager.getPersistentMacAddress(WifiConfiguration config) */
    private Object onGetPersistentMac(XposedInterface.Chain chain) throws Throwable {
        if (!active) return chain.proceed();
        MacAddress ours = null;
        try {
            WifiConfiguration cfg = (WifiConfiguration) chain.getArg(0);
            if (cfg != null) {
                MacAddress stored = cfg.getRandomizedMacAddress();
                String storedText = stored == null ? null : stored.toString();
                switch (MacPolicy.decide(storedText, managedByAndroid(cfg))) {
                    case KEEP_STORED:
                        ours = stored;
                        break;
                    case NEW_RANDOM:
                        ours = MacAddress.fromString(Mac.random());
                        // "Phone MAC" networks get one too (unused until switched back), so
                        // only log the ones that will really connect with it. No SSID: the log
                        // would otherwise keep a list of every network joined.
                        if (!usesPhoneMac(cfg)) {
                            mod.log(Log.INFO, TAG, "Newly saved network: fresh random MAC");
                        }
                        break;
                    default:
                        break;
                }
            }
        } catch (Throwable t) {
            recordError(t);
            ours = null;
        }
        return ours != null ? ours : chain.proceed();
    }

    /** Passpoint, app-suggested or app-requested networks: Android re-creates these itself. */
    private boolean managedByAndroid(WifiConfiguration cfg) {
        if (cfg.isPasspoint()) return true;
        for (Field f : managedFlags) {
            try {
                if (f.getBoolean(cfg)) return true;
            } catch (Throwable ignored) {
                // Treat as not set.
            }
        }
        return false;
    }

    /** RANDOMIZATION_NONE is 0 in every Android version. */
    private boolean usesPhoneMac(WifiConfiguration cfg) {
        Field f = macSetting;
        try {
            return f != null && f.getInt(cfg) == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void recordError(Throwable t) {
        mod.log(Log.ERROR, TAG, "Error; Android's normal MAC used", t);
        if (errors.incrementAndGet() >= MAX_ERRORS && active) {
            active = false;
            mod.log(Log.ERROR, TAG, "Stopped after " + MAX_ERRORS
                    + " errors; Android's normal behaviour until restart");
        }
    }

    private static Method findMethod(Class<?> c, String name, Class<?>... params) {
        try {
            return c.getDeclaredMethod(name, params);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }
}
