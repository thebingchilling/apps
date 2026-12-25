package app.root.hdmi169;

import android.app.ActivityManager;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;
import android.util.Rational;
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
    private static final int PINNED = 2;
    private static final float WIDEST = 2.38f;
    private static final float SAME_SHAPE = 0.03f;
    private static final int FLAG_SUPPORTS_PICTURE_IN_PICTURE = 0x400000;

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
    private boolean plain;
    private Object prepared;
    private boolean forced;
    private boolean itself;
    private Object enlarged;
    private boolean kept;
    private Configuration size;
    private Rect seen;
    private Rect inner;
    private Rect bars;
    private float shownScale = 1;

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
                    boolean floating = (int) call(task, "getWindowingMode") == PINNED;
                    if (!plain) sharpen(top, app, window, floating);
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
            if (!plain && prepared != top) {
                try {
                    prepare(top);
                } catch (Throwable t) {
                    giveUp(t);
                }
            }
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

    private void sharpen(Object top, Rect app, Rect window, boolean floating) {
        try {
            if (settled && prepared != top) prepare(top);
            if (kept && !floating && (window.width() != inner.width() || window.height() != inner.height())) {
                shrink();
                keepSize(top);
            }
            if (floating || kept) enlarge(top, app, window);
            else if (enlarged == top) shrink();
        } catch (Throwable t) {
            giveUp(t);
        }
    }

    // A phone that does this differently still casts the app, at the size of its window.
    private void giveUp(Throwable why) {
        plain = true;
        module.log(Log.WARN, TAG, "one app: at its window's size", why);
        try {
            unprepare();
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "one app: size not given back", t);
        }
    }

    // Any app may float while it's cast, and does so again when it's left after being opened full screen.
    private void prepare(Object top) throws Exception {
        unprepare();
        prepared = top;
        ActivityInfo info = info(top);
        forced = (info.flags & FLAG_SUPPORTS_PICTURE_IN_PICTURE) == 0;
        if (forced) {
            info.flags |= FLAG_SUPPORTS_PICTURE_IN_PICTURE;
            keepSize(top);
        }
        leaves(top, true);
    }

    private void unprepare() throws Exception {
        Object top = prepared;
        prepared = null;
        if (top == null || call(top, "getTask") == null) {
            enlarged = null;
            kept = false;
            shownScale = 1;
            return;
        }
        undo("size", this::shrink);
        undo("floating when left", () -> leaves(top, false));
        if (forced) undo("floating window", () -> info(top).flags &= ~FLAG_SUPPORTS_PICTURE_IN_PICTURE);
    }

    private interface Step {
        void run() throws Exception;
    }

    // One step going wrong must not leave the app with the rest.
    private void undo(String what, Step step) {
        try {
            step.run();
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "one app: " + what + " not given back", t);
        }
    }

    private void leaves(Object top, boolean floating) throws Exception {
        PictureInPictureParams own = (PictureInPictureParams) HdmiAspect.findField(top.getClass(), "pictureInPictureArgs").get(top);
        boolean already = (boolean) PictureInPictureParams.class.getMethod("isAutoEnterEnabled").invoke(own);
        if (floating) itself = already;
        if (already == floating || itself) return;
        method(top.getClass(), "setPictureInPictureParams", 1).invoke(top,
                new PictureInPictureParams.Builder().setAutoEnterEnabled(floating).build());
    }

    private static ActivityInfo info(Object top) throws ReflectiveOperationException {
        return (ActivityInfo) HdmiAspect.findField(top.getClass(), "info").get(top);
    }

    // An app draws at the size of its window, which is far smaller than the TV: here it draws at the TV's size and
    // Android's window shows it scaled down.
    private void enlarge(Object top, Rect app, Rect window) throws Exception {
        if (enlarged == top && !kept && Math.abs((float) window.width() * inner.height() / window.height() / inner.width() - 1) > SAME_SHAPE) {
            shrink();
        }
        if (enlarged != top) {
            boolean still = window.equals(seen);
            seen = new Rect(window);
            // Android calls the window floating while it still has the size of the screen.
            if (window.isEmpty() || !still) return;
            shrink();
            float fit = Math.min((float) width / window.width(), (float) height / window.height());
            if (fit <= 1) return;
            size = new Configuration();
            inner = new Rect(0, 0, Math.round(window.width() * fit), Math.round(window.height() * fit));
            bars = new Rect(inner);
            enlarged = top;
        }
        Rect wanted = new Rect(inner);
        wanted.offsetTo(window.left, window.top);
        float scale = Math.min((float) window.width() / inner.width(), (float) window.height() / inner.height());
        if (!wanted.equals(app)) resize(top, wanted);
        SurfaceControl surface = (SurfaceControl) call(top, "getSurfaceControl");
        if (scale != shownScale && surface != null && surface.isValid()) {
            scale(surface, scale);
            shownScale = scale;
        }
        app.set(window.left, window.top, window.left + Math.round(inner.width() * scale),
                window.top + Math.round(inner.height() * scale));
    }

    // An app that never expected a floating window may restart when its size changes, so it keeps the one it has.
    private void keepSize(Object top) throws Exception {
        Configuration now = (Configuration) call(top, "getConfiguration");
        size = new Configuration();
        size.screenWidthDp = now.screenWidthDp;
        size.screenHeightDp = now.screenHeightDp;
        size.smallestScreenWidthDp = now.smallestScreenWidthDp;
        size.screenLayout = now.screenLayout;
        inner = new Rect((Rect) call(top, "getBounds"));
        Object window = Configuration.class.getField("windowConfiguration").get(now);
        bars = new Rect((Rect) window.getClass().getMethod("getAppBounds").invoke(window));
        bars.offset(-inner.left, -inner.top);
        inner.offsetTo(0, 0);
        enlarged = top;
        kept = true;
        resize(top, (Rect) call(top, "getBounds"));
        float shape = Math.max(1 / WIDEST, Math.min(WIDEST, (float) inner.width() / inner.height()));
        method(top.getClass(), "setPictureInPictureParams", 1).invoke(top, new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(Math.round(shape * 1000), 1000)).build());
    }

    private void resize(Object top, Rect bounds) throws Exception {
        Object window = Configuration.class.getField("windowConfiguration").get(size);
        window.getClass().getMethod("setBounds", Rect.class).invoke(window, bounds);
        Rect inside = new Rect(bars);
        inside.offset(bounds.left, bounds.top);
        window.getClass().getMethod("setAppBounds", Rect.class).invoke(window, inside);
        method(top.getClass(), "onRequestedOverrideConfigurationChanged", 1).invoke(top, size);
        settle(top);
    }

    private void settle(Object top) throws Exception {
        try {
            method(top.getClass(), "ensureActivityConfiguration", 2).invoke(top, 0, false);
        } catch (NoSuchMethodException e) {
            method(top.getClass(), "ensureActivityConfiguration", 0).invoke(top);
        }
    }

    private void shrink() throws Exception {
        Object top = enlarged;
        enlarged = null;
        kept = false;
        if (top == null) return;
        try {
            SurfaceControl surface = (SurfaceControl) call(top, "getSurfaceControl");
            if (shownScale != 1 && surface != null && surface.isValid()) scale(surface, 1);
        } finally {
            shownScale = 1;
            method(top.getClass(), "onRequestedOverrideConfigurationChanged", 1).invoke(top, new Configuration());
            settle(top);
        }
    }

    private static void scale(SurfaceControl surface, float by) throws Exception {
        try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
            SurfaceControl.Transaction.class.getMethod("setMatrix", SurfaceControl.class, float.class, float.class,
                    float.class, float.class).invoke(t, surface, by, 0f, 0f, by);
            t.apply();
        }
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
        try {
            synchronized (lock) {
                unprepare();
            }
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "one app: size not given back", t);
        }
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
