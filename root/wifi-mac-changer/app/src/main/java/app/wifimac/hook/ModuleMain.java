package app.wifimac.hook;

import android.util.Log;

import io.github.libxposed.api.XposedModule;

/**
 * Vector (libxposed API 101) entry point. Scope is the system process only
 * (META-INF/xposed/scope.list = "system").
 */
public final class ModuleMain extends XposedModule {

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        try {
            WifiCore.start(this, param.getClassLoader());
        } catch (Throwable t) {
            // Never let anything escape into system server start-up.
            log(Log.ERROR, WifiCore.TAG, "Start failed; module stays inactive", t);
        }
    }
}
