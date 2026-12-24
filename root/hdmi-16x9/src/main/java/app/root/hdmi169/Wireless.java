package app.root.hdmi169;

import android.util.Log;
import android.view.Display;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

final class Wireless {
    static final int TYPE_WIFI = 3;
    private static final String TAG = "HdmiAspect";
    private static final int TYPE_EXTERNAL = 2;
    private static final int TYPE_VIRTUAL = 5;
    private static final String ID_PREFIX = "wifi:";

    private final XposedModule module;

    Wireless(XposedModule module) {
        this.module = module;
    }

    void install(ClassLoader loader) {
        try {
            Class<?> device = loader.loadClass("com.android.server.display.WifiDisplayAdapter$WifiDisplayDevice");
            // Without these two the wired type would add a confirm step or be remembered, so they go first.
            keepConnecting(loader, device);
            int desktopFlag = desktopFlag(loader);
            if (desktopFlag != 0) forgetDesktop(loader);
            reportWired(loader, device, desktopFlag);
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "wireless displays stay wireless", t);
        }
    }

    private static int desktopFlag(ClassLoader loader) throws Exception {
        try {
            return HdmiAspect.findField(loader.loadClass("com.android.server.display.DisplayDeviceInfo"),
                    "FLAG_ALLOWS_CONTENT_MODE_SWITCH").getInt(null);
        } catch (NoSuchFieldException e) {
            return 0;
        }
    }

    // Runs under the display lock: nothing here may call out of system_server's display code.
    private void reportWired(ClassLoader loader, Class<?> device, int desktopFlag) throws Exception {
        Class<?> info = loader.loadClass("com.android.server.display.DisplayDeviceInfo");
        Field type = HdmiAspect.findField(info, "type");
        Field flags = HdmiAspect.findField(info, "flags");
        Method getInfo = device.getDeclaredMethod("getDisplayDeviceInfoLocked");
        module.hook(getInfo).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            if (result != null && type.getInt(result) == TYPE_WIFI) {
                boolean desktop = desktopFlag != 0 && desktopManaged(chain.getThisObject());
                if (desktop) flags.setInt(result, flags.getInt(result) | desktopFlag);
                type.setInt(result, TYPE_EXTERNAL);
                module.log(Log.INFO, TAG, "wireless display reported as wired, desktop switch=" + desktop);
            }
            return result;
        });
    }

    // Wired displays only get the flag when this Android manages mirroring and desktop itself.
    private boolean desktopManaged(Object device) {
        try {
            Object adapter = HdmiAspect.findField(device.getClass(), "mDisplayAdapter").get(device);
            Method getFeatures = adapter.getClass().getMethod("getFeatureFlags");
            getFeatures.setAccessible(true);
            Object features = getFeatures.invoke(adapter);
            return (boolean) features.getClass().getMethod("isDisplayContentModeManagementEnabled").invoke(features);
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "desktop switch not offered on wireless", t);
            return false;
        }
    }

    // A new wired display is switched off until the user confirms it; a wireless one was already picked.
    private void keepConnecting(ClassLoader loader, Class<?> device) throws Exception {
        Class<?> policy;
        try {
            policy = loader.loadClass("com.android.server.display.ExternalDisplayPolicy");
        } catch (ClassNotFoundException e) {
            return;
        }
        Class<?> logical = loader.loadClass("com.android.server.display.LogicalDisplay");
        Method primary = logical.getDeclaredMethod("getPrimaryDisplayDeviceLocked");
        primary.setAccessible(true);
        Method connected = policy.getDeclaredMethod("handleExternalDisplayConnectedLocked", logical);
        module.hook(connected).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain ->
                device.isInstance(primary.invoke(chain.getArg(0))) ? null : chain.proceed());
    }

    // Android saves mirror or desktop per display, which would outlive the module. It never saves
    // a virtual display's settings and drops them on disconnect, so wireless ones are filed as that.
    private void forgetDesktop(ClassLoader loader) throws Exception {
        Class<?> info = loader.loadClass("android.view.DisplayInfo");
        Constructor<?> copy = info.getConstructor(info);
        Field type = info.getField("type");
        Field id = info.getField("uniqueId");
        Class<?> provider = loader.loadClass("com.android.server.wm.DisplayWindowSettingsProvider");
        int hooked = 0;
        for (Method m : provider.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (m.isBridge() || p.length == 0 || p[0] != info
                    || !(m.getName().equals("getOverrideSettings") || m.getName().equals("updateOverrideSettings"))) continue;
            module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object display = chain.getArg(0);
                String name = (String) id.get(display);
                if (name == null || !name.startsWith(ID_PREFIX)) return chain.proceed();
                Object[] args = chain.getArgs().toArray();
                args[0] = copy.newInstance(display);
                type.setInt(args[0], TYPE_VIRTUAL);
                return chain.proceed(args);
            });
            hooked++;
        }
        if (hooked != 2) throw new NoSuchMethodException("display settings methods found: " + hooked);
    }

    static String describe(Display d) {
        try {
            String id = (String) Display.class.getMethod("getUniqueId").invoke(d);
            String desktop;
            try {
                desktop = String.valueOf(Display.class.getMethod("canHostTasks").invoke(d));
            } catch (NoSuchMethodException e) {
                desktop = "unknown";
            }
            return "display type " + Display.class.getMethod("getType").invoke(d) + " wireless="
                    + (id != null && id.startsWith(ID_PREFIX)) + " desktop=" + desktop
                    + " flags=0x" + Integer.toHexString(d.getFlags());
        } catch (Throwable t) {
            return "display details unavailable: " + t;
        }
    }
}
