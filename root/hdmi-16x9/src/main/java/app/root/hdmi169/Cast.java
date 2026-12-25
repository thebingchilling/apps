package app.root.hdmi169;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
import android.view.Display;
import android.view.Surface;

import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedModule;

final class Cast {
    static final String ACTION_MENU = "app.root.hdmi169.MENU";
    static final String ACTION_SERVER = "app.root.hdmi169.CAST";
    static final String DISPLAY = "HDMI 16:9 cast";
    static final String TEST_NAME = "Test display";
    private static final String TAG = "HdmiAspect";
    private static final long SERVER_MS = 3_000;

    private final XposedModule module;
    private final Context context;
    private final Handler main;
    private final Messenger inbox;
    private Messenger server;
    private final BroadcastReceiver close = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            if (menu != null) menu.dismiss();
        }
    };
    private final DisplayManager displays;
    private final Runnable asideChanged;
    private CastMenu menu;
    private Run run;
    private Wired wired;
    String problem;
    boolean wifi = true;
    List<String> names = new ArrayList<>();
    private List<String> addresses = new ArrayList<>();

    Cast(XposedModule module, Context context, Handler main, DisplayManager displays, Runnable asideChanged) {
        this.displays = displays;
        this.asideChanged = asideChanged;
        this.module = module;
        this.context = context;
        this.main = main;
        inbox = new Messenger(new SafeHandler(module, main.getLooper(), this::received));
        try {
            BroadcastReceiver open = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    try {
                        PendingIntent from = intent.getParcelableExtra("from");
                        if (from != null && "app.root.hdmi169".equals(from.getCreatorPackage())) open();
                    } catch (Throwable t) {
                        module.log(Log.ERROR, TAG, "cast menu not opened", t);
                    }
                }
            };
            register(open, new IntentFilter(ACTION_MENU), null);
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "cast menu not available", t);
        }
    }

    private void register(BroadcastReceiver receiver, IntentFilter filter, String permission) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, permission, main, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter, permission, main);
        }
    }

    private void open() throws Exception {
        try {
            Object bar = context.getSystemService("statusbar");
            bar.getClass().getMethod("collapsePanels").invoke(bar);
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "panel left open", t);
        }
        if (menu != null) return;
        if (run == null) problem = null;
        CastMenu opened = new CastMenu(context, this, main);
        opened.show();
        menu = opened;
        // Left open behind a dark screen, the menu would keep searching for TVs.
        IntentFilter dark = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        dark.addAction(ServerSide.ACTION);
        dark.addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
        register(close, dark, "android.permission.DEVICE_POWER");
        context.sendBroadcast(new Intent(ACTION_SERVER).setPackage("android").putExtra("client", inbox)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
        main.postDelayed(() -> {
            if (server != null) return;
            problem = "The module isn't loaded in Android itself yet. Check that System Framework is ticked for it in Vector, then restart.";
            changed();
        }, SERVER_MS);
    }

    void closed() {
        menu = null;
        scan();
        context.unregisterReceiver(close);
    }

    private void scan() {
        tell(CastServer.SCAN, menu != null && name() == null ? 1 : 0, 0, null);
    }

    private void changed() {
        if (menu != null) menu.update();
    }

    private void tell(int what, int arg1, int arg2, Bundle data) {
        Messenger to = server;
        if (to == null) return;
        Message m = Message.obtain(null, what, arg1, arg2);
        if (data != null) m.setData(data);
        try {
            to.send(m);
        } catch (RemoteException e) {
            module.log(Log.WARN, TAG, "cast message lost", e);
        }
    }

    private boolean received(Message m) {
        try {
            Bundle data = m.getData();
            switch (m.what) {
                case CastServer.HELLO:
                    server = m.replyTo;
                    if (run == null) problem = null;
                    scan();
                    changed();
                    break;
                case CastServer.NEARBY:
                    wifi = data.getBoolean("wifi");
                    names = data.getStringArrayList("names");
                    addresses = data.getStringArrayList("addresses");
                    changed();
                    break;
                case CastServer.LINKED:
                    if (run == null || run.session != null || run.test != data.containsKey("test")) SharedLink.discard(data);
                    else run.begin(data);
                    break;
                case CastServer.APP_STATE:
                    if (run != null && run.app != null) run.appState = data.getInt("state");
                    if (run == null && wired != null) wired.appState = data.getInt("state");
                    changed();
                    break;
                case CastServer.FAILED:
                    if (run != null) run.fail(data.getString("why"));
                    break;
                default:
                    break;
            }
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "cast message " + m.what + " failed", t);
        }
        return true;
    }

    boolean serverReady() {
        return server != null;
    }

    String name() {
        if (run != null) return run.name;
        return wired == null || wired.off ? null : wired.name;
    }

    boolean connected() {
        return run == null ? name() != null : run.mode != null;
    }

    // A plugged-in display that was disconnected from here.
    String waiting() {
        return wired != null && wired.off ? wired.name : null;
    }

    VideoMode mode() {
        return run == null ? null : run.mode;
    }

    TestDisplay test() {
        return run == null ? null : run.display;
    }

    String app() {
        if (run != null) return run.app;
        return wired == null ? null : wired.app;
    }

    int appState() {
        if (run != null) return run.appState;
        return wired == null ? 0 : wired.appState;
    }

    void castApp(int task, int uid, String name) {
        if (run == null) {
            wiredApp(task, uid, name);
            return;
        }
        if (run.mode == null) return;
        run.app = name;
        run.sound.only(uid);
        run.appState = 0;
        tell(CastServer.APP, task, 0, null);
        if (menu != null) menu.dismiss();
    }

    void castScreen() {
        if (run == null) {
            wiredScreen();
            return;
        }
        if (run.app == null) return;
        run.app = null;
        run.sound.only(0);
        tell(CastServer.WHOLE, 0, 0, null);
        changed();
    }

    void connect(int index) {
        if (run != null || index >= addresses.size()) return;
        run = new Run(names.get(index), false);
        if (wired != null) wired.soundBack();
        problem = null;
        Bundle data = new Bundle();
        data.putString("address", addresses.get(index));
        // Before the search ends: ending it makes Android forget the displays it found.
        tell(CastServer.CONNECT, 0, 0, data);
        scan();
        changed();
    }

    void connectTest() {
        if (run != null || server == null) return;
        run = new Run(TEST_NAME, true);
        if (wired != null) wired.soundBack();
        problem = null;
        scan();
        tell(CastServer.TEST, 0, 0, null);
        changed();
    }

    void disconnect() {
        if (run != null) run.fail(null);
        else if (wired != null) wiredOff();
    }

    void connectWired() {
        if (run == null) wiredScreen();
    }

    // Android's displays changed.
    void plugged() {
        try {
            if (wired != null && displays.getDisplay(wired.display.getDisplayId()) != null) return;
            Wired gone = wired;
            wired = null;
            if (gone != null) release(gone);
            Display found = HdmiAspect.pluggedDisplay(displays);
            if (found != null) wired = new Wired(found);
            if (gone == null && found == null) return;
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "plugged-in display not read", t);
        }
        scan();
        changed();
    }

    private void release(Wired from) {
        if (from.app != null) tell(CastServer.HIDE, 0, 0, null);
        from.app = null;
        from.appState = 0;
        from.off = false;
        attempt("give the sound back", from::soundBack);
        attempt("uncover the display", from::uncover);
        if (HdmiAspect.aside != Display.INVALID_DISPLAY) aside(Display.INVALID_DISPLAY);
    }

    // One step going wrong must not skip the rest.
    private void attempt(String what, Runnable step) {
        try {
            step.run();
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "could not " + what, t);
        }
    }

    private void aside(int display) {
        HdmiAspect.aside = display;
        tell(CastServer.ASIDE, display, 0, null);
        attempt("change the phone's shape", asideChanged);
    }

    private void wiredScreen() {
        if (wired == null) return;
        release(wired);
        scan();
        changed();
    }

    private void cover(Wired on, Wired.Screen screen) {
        try {
            on.cover(context, screen, () -> main.post(() -> {
                if (wired == on) wiredScreen();
            }));
            aside(on.display.getDisplayId());
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "Android didn't allow a picture of its own on the display", t);
            release(on);
            problem = "This phone doesn't allow that on this display, so it shows the whole screen.";
        }
    }

    private void wiredApp(int task, int uid, String name) {
        Wired on = wired;
        if (on == null || on.off || server == null) return;
        boolean another = on.app != null;
        problem = null;
        on.app = name;
        on.appState = 0;
        on.sound(module, context, uid);
        on.task = task;
        if (another) tell(CastServer.APP, task, 0, null);
        else cover(on, (surface, width, height, fps) -> {
            if (wired != on || on.app == null) return;
            attempt("send the app's picture", () -> tell(CastServer.APP, on.task, 0, picture(surface, width, height, fps)));
        });
        if (menu != null && on.app != null) menu.dismiss();
        else changed();
    }

    private void wiredOff() {
        Wired on = wired;
        if (server == null) return;
        if (on.app != null) tell(CastServer.HIDE, 0, 0, null);
        problem = null;
        on.app = null;
        on.off = true;
        on.sound(module, context, 0);
        cover(on, null);
        scan();
        changed();
    }

    private static Bundle picture(Surface surface, int width, int height, int fps) {
        Bundle data = new Bundle();
        data.putParcelable("surface", surface);
        data.putInt("width", width);
        data.putInt("height", height);
        data.putInt("fps", fps);
        return data;
    }

    private final class Run implements CastSession.Listener {
        final String name;
        final boolean test;
        final ScreenSound sound = new ScreenSound(module, context);
        CastSession session;
        volatile TestDisplay display;
        VideoMode mode;
        String app;
        int appState;
        private String why;

        Run(String name, boolean test) {
            this.name = name;
            this.test = test;
        }

        void begin(Bundle links) {
            try {
                if (test) display = new TestDisplay(new SharedLink(links.getBundle("test")));
                CastSession opened = new CastSession(new SharedLink(links.getBundle("display")),
                        new ScreenVideo(this::screen), sound, this);
                if (test) {
                    sound.aloud();
                    display.listen(sound::play);
                    display.start();
                }
                opened.start();
                session = opened;
            } catch (Throwable t) {
                module.log(Log.ERROR, TAG, "cast not started", t);
                SharedLink.discard(links);
                sound.stop();
                ended("Couldn't connect: " + t.getMessage());
            }
        }

        private void screen(Surface surface, VideoMode size) {
            if (surface == null) {
                tell(CastServer.HIDE, 0, 0, null);
                return;
            }
            tell(CastServer.SHOW, 0, 0, picture(surface, size.width, size.height, size.fps));
        }

        void fail(String reason) {
            why = reason;
            if (session != null) session.stop();
            else ended(null);
        }

        @Override
        public void playing(VideoMode size) {
            main.post(() -> {
                if (run != this) return;
                mode = size;
                module.log(Log.INFO, TAG, "casting " + size.width + "x" + size.height);
                changed();
            });
        }

        @Override
        public void ended(String reason) {
            main.post(() -> {
                if (run != this) return;
                run = null;
                if (display != null) display.close();
                problem = why != null ? why : reason;
                module.log(Log.INFO, TAG, "cast ended: " + (problem == null ? "asked to" : problem));
                tell(CastServer.HIDE, 0, 0, null);
                tell(CastServer.DROP, 0, 0, null);
                if (wired != null && wired.off) wired.sound(module, context, 0);
                scan();
                changed();
            });
        }
    }
}
