package app.root.macchanger;

import android.util.Log;

import io.github.libxposed.api.XposedModule;

public final class MacChanger extends XposedModule {
    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        try {
            WifiCore.start(this, param.getClassLoader());
        } catch (Throwable t) {
            log(Log.ERROR, WifiCore.TAG, "Start failed; module stays inactive", t);
        }
    }
}
