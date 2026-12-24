package app.root.hdmi169;

import android.app.ActivityManager;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceControl;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntConsumer;

import io.github.libxposed.api.XposedModule;

// Copies one app's picture to the TV. Android's own way of sharing one app pauses while it's in the floating window.
final class AppCast {
    static final int FLOATING = 1;
    static final int FULL_SCREEN = 2;
    static final int CLOSED = 3;
    static final int BROKEN = 4;
    private static final String TAG = "HdmiAspect";
    private static final String DISPLAY = "HDMI 16:9 app";
    private static final long EVERY_MS = 250;
    private static final int OPENING_TICKS = 4;
    private static final int FLOAT_TICKS = 24;
    private static final int GONE_TICKS = 8;

    private final XposedModule module;
    private final Handler handler;
    private final IntConsumer state;
    private final Runnable follow = this::follow;
    private final int width;
    private final int height;
    private final Map<String, Method> methods = new HashMap<>();
    private final Object tasks;
    private final Object root;
    private final Object lock;
    private VirtualDisplay display;
    private SurfaceControl container;
    private SurfaceControl copy;
    private SurfaceControl source;
    private Rect shown;
    private Object activity;
    private int taskId;
    private int ticks;
    private int missing;
    private boolean settled;

    AppCast(XposedModule module, Context context, Handler handler, Surface surface, int width, int height, int density,
            int fps, int taskId, IntConsumer state) throws Exception {
        this.module = module;
        this.handler = handler;
        this.width = width;
        this.height = height;
        this.taskId = taskId;
        this.state = state;
        tasks = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                .invoke(null, "activity_task");
        root = HdmiAspect.findField(tasks.getClass(), "mRootWindowContainer").get(tasks);
        lock = HdmiAspect.findField(tasks.getClass(), "mGlobalLock").get(tasks);
        DisplayManager displays = context.getSystemService(DisplayManager.class);
        // Private and never a mirror: no app can open anything on it, and nothing else of the phone gets there.
        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
        try {
            if (CastServer.paced()) {
                display = displays.createVirtualDisplay(new VirtualDisplayConfig.Builder(DISPLAY, width, height, density)
                        .setSurface(surface).setFlags(flags).setRequestedRefreshRate(fps).build());
            } else {
                display = displays.createVirtualDisplay(DISPLAY, width, height, density, surface, flags);
            }
            int stack = (int) Display.class.getMethod("getLayerStack").invoke(display.getDisplay());
            SurfaceControl.Builder builder = new SurfaceControl.Builder().setName(DISPLAY);
            method(SurfaceControl.Builder.class, "setContainerLayer", 0).invoke(builder);
            container = builder.build();
            try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
                method(t.getClass(), "setLayerStack", 2).invoke(t, container, stack);
                t.setLayer(container, 1).setVisibility(container, true).apply();
            }
            context.getSystemService(ActivityManager.class).moveTaskToFront(taskId, 0);
        } catch (Throwable t) {
            stop();
            throw t;
        }
        handler.post(follow);
    }

    private Method method(Class<?> type, String name, int parameters) throws NoSuchMethodException {
        String key = type.getName() + "." + name + parameters;
        Method known = methods.get(key);
        if (known != null) return known;
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(name) || m.getParameterCount() != parameters) continue;
                m.setAccessible(true);
                methods.put(key, m);
                return m;
            }
        }
        throw new NoSuchMethodException(key);
    }

    private Object call(Object on, String name) throws Exception {
        return method(on.getClass(), name, 0).invoke(on);
    }

    // An app changes its page, size and window without telling anyone here, so it's looked up a few times a second.
    private void follow() {
        try {
            int change = 0;
            synchronized (lock) {
                Object task = activity == null ? null : call(activity, "getTask");
                // 0: only tasks that are open; anything else would start a closed app again.
                if (task == null) task = method(root.getClass(), "anyTaskForId", 4).invoke(root, taskId, 0, null, false);
                Object top = task == null ? null : call(task, "getTopNonFinishingActivity");
                activity = top;
                ticks++;
                if (top == null) {
                    show(null, null);
                    if (++missing >= GONE_TICKS) change = CLOSED;
                } else {
                    missing = 0;
                    taskId = HdmiAspect.findField(task.getClass(), "mTaskId").getInt(task);
                    Rect app = new Rect((Rect) call(top, "getBounds"));
                    Rect window = (Rect) call(task, "getBounds");
                    app.offset(-window.left, -window.top);
                    show((SurfaceControl) call(top, "getSurfaceControl"), app);
                    if (!settled && ticks > OPENING_TICKS) change = floatIt(top);
                }
            }
            if (change != 0) state.accept(change);
            if (change != CLOSED && container != null) handler.postDelayed(follow, EVERY_MS);
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "one app: stopped", t);
            stop();
            state.accept(BROKEN);
        }
    }

    // What an app asks for itself when it's minimised into Android's floating window.
    private int floatIt(Object top) {
        try {
            if ((boolean) call(top, "supportsPictureInPicture")) {
                PictureInPictureParams own = (PictureInPictureParams) HdmiAspect.findField(top.getClass(),
                        "pictureInPictureArgs").get(top);
                settled = (boolean) enter(top.getClass()).invoke(tasks, args(top, own));
                if (settled) return FLOATING;
                if (ticks < FLOAT_TICKS) return 0;
            }
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "one app: no floating window", t);
        }
        settled = true;
        return FULL_SCREEN;
    }

    // Newer versions of Android added parameters: whether the app asked itself, and whether by leaving it.
    private Object[] args(Object top, PictureInPictureParams own) throws NoSuchMethodException {
        return Arrays.copyOf(new Object[] {top, own, true, false}, enter(top.getClass()).getParameterCount());
    }

    private Method enter(Class<?> activityType) throws NoSuchMethodException {
        for (int parameters = 2; parameters <= 4; parameters++) {
            try {
                Method m = method(tasks.getClass(), "enterPictureInPictureMode", parameters);
                if (m.getParameterTypes()[0].isAssignableFrom(activityType)) return m;
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException("enterPictureInPictureMode");
    }

    // The app itself is copied, not its window, so dragging the floating window doesn't move the picture on the TV.
    private void show(SurfaceControl from, Rect app) throws Exception {
        boolean same = from == source;
        if (same && (from == null || app.equals(shown))) return;
        try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
            if (!same) {
                if (copy != null) {
                    t.reparent(copy, null).apply();
                    copy.release();
                }
                copy = null;
                source = null;
                if (from == null || !from.isValid() || app.isEmpty()) return;
                copy = (SurfaceControl) SurfaceControl.class.getMethod("mirrorSurface", SurfaceControl.class).invoke(null, from);
                source = from;
                t.reparent(copy, container).setVisibility(copy, true);
            }
            float scale = Math.min((float) width / app.width(), (float) height / app.height());
            SurfaceControl.Transaction.class.getMethod("setMatrix", SurfaceControl.class, float.class, float.class,
                    float.class, float.class).invoke(t, copy, scale, 0f, 0f, scale);
            SurfaceControl.Transaction.class.getMethod("setWindowCrop", SurfaceControl.class, Rect.class).invoke(t, copy, app);
            t.setPosition(copy, (width - scale * app.width()) / 2 - scale * app.left,
                    (height - scale * app.height()) / 2 - scale * app.top).apply();
            shown = app;
        }
    }

    void stop() {
        handler.removeCallbacks(follow);
        SurfaceControl layers = container;
        container = null;
        try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
            if (copy != null) t.reparent(copy, null);
            if (layers != null) t.reparent(layers, null);
            t.apply();
        }
        if (copy != null) copy.release();
        if (layers != null) layers.release();
        copy = null;
        source = null;
        if (display != null) display.release();
        display = null;
    }
}
