package app.root.hdmi169;

import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.Log;

import io.github.libxposed.api.XposedModule;

// An uncaught error on a thread of system_server restarts Android, and one in System UI restarts that.
final class SafeHandler extends Handler {
    private final XposedModule module;

    SafeHandler(XposedModule module, Looper looper) {
        super(looper);
        this.module = module;
    }

    @Override
    public void dispatchMessage(Message m) {
        try {
            super.dispatchMessage(m);
        } catch (Throwable t) {
            module.log(Log.ERROR, "HdmiAspect", "stopped an error on " + Thread.currentThread().getName(), t);
        }
    }
}
