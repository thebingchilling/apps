package app.root.hdmi169;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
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
    private CastMenu menu;
    private Run run;
    String problem;
    boolean wifi = true;
    List<String> names = new ArrayList<>();
    private List<String> addresses = new ArrayList<>();

    Cast(XposedModule module, Context context, Handler main) {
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
        tell(CastServer.SCAN, menu != null && run == null ? 1 : 0, 0, null);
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
        return run == null ? null : run.name;
    }

    VideoMode mode() {
        return run == null ? null : run.mode;
    }

    TestDisplay test() {
        return run == null ? null : run.display;
    }

    String app() {
        return run == null ? null : run.app;
    }

    int appState() {
        return run == null ? 0 : run.appState;
    }

    void castApp(int task, int uid, String name) {
        if (run == null || run.mode == null) return;
        run.app = name;
        run.sound.only(uid);
        run.appState = 0;
        tell(CastServer.APP, task, 0, null);
        if (menu != null) menu.dismiss();
    }

    void castScreen() {
        if (run == null || run.app == null) return;
        run.app = null;
        run.sound.only(0);
        tell(CastServer.WHOLE, 0, 0, null);
        changed();
    }

    void connect(int index) {
        if (run != null || index >= addresses.size()) return;
        run = new Run(names.get(index), false);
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
        problem = null;
        scan();
        tell(CastServer.TEST, 0, 0, null);
        changed();
    }

    void disconnect() {
        if (run != null) run.fail(null);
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
            Bundle data = new Bundle();
            data.putParcelable("surface", surface);
            data.putInt("fps", size.fps);
            tell(CastServer.SHOW, size.width, size.height, data);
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
                scan();
                changed();
            });
        }
    }
}
