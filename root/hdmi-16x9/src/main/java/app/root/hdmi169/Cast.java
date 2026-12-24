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
import android.provider.Settings;
import android.util.Log;
import android.view.Surface;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedModule;

final class Cast {
    static final String ACTION_MENU = "app.root.hdmi169.MENU";
    static final String ACTION_SERVER = "app.root.hdmi169.CAST";
    static final String DISPLAY = "HDMI 16:9 cast";
    static final String SETTING = "app_root_hdmi169_cast";
    static final String TEST_NAME = "Test display";
    private static final String TAG = "HdmiAspect";
    private static final long SERVER_MS = 3_000;

    private final XposedModule module;
    private final Context context;
    private final Handler main;
    private final Messenger inbox;
    private Messenger server;
    private boolean answered;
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
            announce(null);
            BroadcastReceiver open = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    try {
                        if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                            if (menu != null) menu.dismiss();
                            return;
                        }
                        PendingIntent from = intent.getParcelableExtra("from");
                        if (from != null && "app.root.hdmi169".equals(from.getCreatorPackage())) open();
                    } catch (Throwable t) {
                        module.log(Log.ERROR, TAG, "cast menu not opened", t);
                    }
                }
            };
            IntentFilter filter = new IntentFilter(ACTION_MENU);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(open, filter, null, main, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(open, filter, null, main);
            }
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "cast menu not available", t);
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
        answered = false;
        context.sendBroadcast(new Intent(ACTION_SERVER).setPackage("android").putExtra("client", inbox)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
        main.postDelayed(() -> {
            if (answered) return;
            problem = "The module isn't loaded in Android itself yet. Check that System Framework is ticked for it in Vector, then restart.";
            changed();
        }, SERVER_MS);
    }

    void closed() {
        menu = null;
        scan();
    }

    private void scan() {
        tell(CastServer.SCAN, menu != null && run == null ? 1 : 0, 0, null);
    }

    private void changed() {
        if (menu != null) menu.update();
    }

    private void announce(String name) {
        try {
            Settings.Global.putString(context.getContentResolver(), SETTING, name);
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "tile not updated", t);
        }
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
                    answered = true;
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
                    if (run != null && !run.test && run.session == null) {
                        run.listen(InetAddress.getByAddress(data.getByteArray("address")), CastSession.PORT);
                    }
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
        try {
            run.listen(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0);
        } catch (UnknownHostException e) {
            run.fail(e.toString());
        }
        changed();
    }

    void disconnect() {
        if (run != null) run.fail(null);
    }

    private final class Run implements CastSession.Listener {
        final String name;
        final boolean test;
        CastSession session;
        volatile TestDisplay display;
        VideoMode mode;
        private InetAddress address;
        private String why;

        Run(String name, boolean test) {
            this.name = name;
            this.test = test;
        }

        void listen(InetAddress on, int port) {
            address = on;
            session = new CastSession(on, port, new ScreenVideo(this::screen), this);
            session.start();
        }

        private void screen(Surface surface, VideoMode size) {
            if (surface == null) {
                tell(CastServer.HIDE, 0, 0, null);
                return;
            }
            Bundle data = new Bundle();
            data.putParcelable("surface", surface);
            tell(CastServer.SHOW, size.width, size.height, data);
        }

        void fail(String reason) {
            why = reason;
            if (session != null) session.stop();
            else ended(null);
        }

        @Override
        public void listening(int port) {
            if (!test) return;
            display = new TestDisplay(address, port);
            display.start();
        }

        @Override
        public boolean trusts(Socket client) throws IOException {
            return test ? display.owns(client.getPort()) : !CastSession.isThisPhone(client.getInetAddress());
        }

        @Override
        public void playing(VideoMode size) {
            main.post(() -> {
                if (run != this) return;
                mode = size;
                announce(name);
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
                if (!test) tell(CastServer.DROP, 0, 0, null);
                announce(null);
                scan();
                changed();
            });
        }
    }
}
