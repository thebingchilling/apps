package app.root.hdmi169;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.net.wifi.WpsInfo;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pGroup;
import android.net.wifi.p2p.WifiP2pManager;
import android.net.wifi.p2p.WifiP2pWfdInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.view.Display;
import android.view.Surface;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.libxposed.api.XposedModule;

// What only system_server may do: find and join a display over Wi-Fi Direct, and copy the screen.
final class CastServer {
    static final int HELLO = 1;
    static final int SCAN = 2;
    static final int CONNECT = 3;
    static final int DROP = 4;
    static final int SHOW = 5;
    static final int HIDE = 6;
    static final int NEARBY = 7;
    static final int LINKED = 8;
    static final int FAILED = 9;
    static final int APP = 10;
    static final int WHOLE = 11;
    static final int APP_STATE = 12;
    static final int TEST = 13;
    static final int ASIDE = 14;
    private static final String TAG = "HdmiAspect";
    private static final int DENSITY = 240;
    private static final int THROUGHPUT_MBPS = 50;
    private static final int TEMPORARY = -1;
    private static final int MIRACAST_OFF = 0;
    private static final int MIRACAST_SOURCE = 1;
    private static final long SCAN_EVERY_MS = 10_000;
    private static final long JOIN_MS = 30_000;
    private static final long CLOSE_AFTER_LEAVING_MS = 2_000;

    private final XposedModule module;
    private final Context context;
    private final Handler handler;
    private final Messenger inbox;
    private final Runnable rescan;
    private final Runnable scan = this::scan;
    private final Runnable timeout = () -> failed("The display didn't answer");
    private Messenger client;
    private WifiP2pManager wifi;
    private WifiP2pManager.Channel channel;
    private BroadcastReceiver changes;
    private VirtualDisplay display;
    private AppCast app;
    private Surface picture;
    private int width;
    private int height;
    private int fps;
    private String target;
    private boolean linked;
    private Doorman door;

    CastServer(XposedModule module, Context context, Handler handler, Runnable rescan) {
        this.rescan = rescan;
        this.module = module;
        this.context = context;
        this.handler = handler;
        inbox = new Messenger(new SafeHandler(module, handler.getLooper(), this::received));
        try {
            register(new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    try {
                        greet(intent.getParcelableExtra("client"));
                    } catch (Throwable t) {
                        module.log(Log.ERROR, TAG, "casting not available", t);
                    }
                }
            }, new IntentFilter(Cast.ACTION_SERVER), "android.permission.STATUS_BAR_SERVICE");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "casting not available", t);
        }
    }

    // For cleaning up: one step going wrong must not skip the rest.
    private void attempt(String what, Runnable step) {
        try {
            step.run();
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "cast: could not " + what, t);
        }
    }

    private void register(BroadcastReceiver receiver, IntentFilter filter, String permission) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, permission, handler, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter, permission, handler);
        }
    }

    private void greet(Messenger from) throws RemoteException {
        if (from == null) return;
        if (client == null || !client.getBinder().equals(from.getBinder())) {
            reset();
            IBinder binder = from.getBinder();
            binder.linkToDeath(() -> handler.post(() -> {
                if (client != null && client.getBinder().equals(binder)) reset();
            }), 0);
            client = from;
        }
        Message hello = Message.obtain(null, HELLO);
        hello.replyTo = inbox;
        client.send(hello);
    }

    // System UI restarted or crashed: nothing of the cast may stay behind.
    private void reset() {
        client = null;
        hide();
        drop();
        stopScan();
        aside(Display.INVALID_DISPLAY);
    }

    private void aside(int displayId) {
        HdmiAspect.aside = displayId;
        rescan.run();
    }

    private boolean received(Message m) {
        try {
            Bundle data = m.getData();
            switch (m.what) {
                case SCAN:
                    if (m.arg1 == 1) scan();
                    else stopScan();
                    break;
                case CONNECT:
                    connect(data.getString("address"));
                    break;
                case TEST:
                    drop();
                    open(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0, true);
                    break;
                case DROP:
                    drop();
                    break;
                case SHOW:
                    take(data);
                    whole();
                    break;
                case WHOLE:
                    clear();
                    whole();
                    break;
                case APP:
                    clear();
                    if (data.containsKey("surface")) take(data);
                    if (picture == null) break;
                    app = new AppCast(module, context, handler, copy(picture), width, height, DENSITY, fps, m.arg1, this::appState);
                    break;
                case HIDE:
                    hide();
                    break;
                case ASIDE:
                    aside(m.arg1);
                    break;
                default:
                    break;
            }
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "cast request " + m.what + " failed", t);
            if (m.what == APP) appState(AppCast.BROKEN);
            else if (m.what != SCAN) failed("Something went wrong: " + t.getClass().getSimpleName());
        }
        return true;
    }

    private void take(Bundle data) {
        data.setClassLoader(Surface.class.getClassLoader());
        hide();
        picture = data.getParcelable("surface");
        width = data.getInt("width");
        height = data.getInt("height");
        fps = data.getInt("fps");
    }

    private void tell(int what, Bundle data) {
        if (client == null) return;
        Message m = Message.obtain(null, what);
        m.setData(data);
        try {
            client.send(m);
        } catch (RemoteException e) {
            reset();
        }
    }

    private void failed(String why) {
        drop();
        Bundle data = new Bundle();
        data.putString("why", why);
        tell(FAILED, data);
    }

    private void appState(int state) {
        Bundle data = new Bundle();
        data.putInt("state", state);
        tell(APP_STATE, data);
    }

    private void whole() {
        if (picture == null) return;
        DisplayManager displays = context.getSystemService(DisplayManager.class);
        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR;
        if (paced()) {
            display = displays.createVirtualDisplay(new VirtualDisplayConfig.Builder(Cast.DISPLAY, width, height, DENSITY)
                    .setSurface(copy(picture)).setFlags(flags).setRequestedRefreshRate(fps).build());
        } else {
            display = displays.createVirtualDisplay(Cast.DISPLAY, width, height, DENSITY, copy(picture), flags);
        }
        if (display == null) failed("Android didn't allow copying the screen");
    }

    // Android 14 can do this too, but its screen compositor crashes, and Android with it, when windows change
    // in a frame it skips for the display.
    static boolean paced() {
        return Build.VERSION.SDK_INT >= 35;
    }

    // Android destroys the surface along with the display it was given to.
    private static Surface copy(Surface of) {
        Parcel parcel = Parcel.obtain();
        try {
            of.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return Surface.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    private void hide() {
        clear();
        if (picture != null) picture.release();
        picture = null;
    }

    private void clear() {
        AppCast one = app;
        app = null;
        if (one != null) attempt("stop casting one app", one::stop);
        VirtualDisplay old = display;
        display = null;
        if (old != null) attempt("remove the display", old::release);
    }

    private boolean ready() {
        WifiManager w = context.getSystemService(WifiManager.class);
        if (w == null || !w.isWifiEnabled()) return false;
        if (channel != null) return true;
        wifi = context.getSystemService(WifiP2pManager.class);
        if (wifi == null) return false;
        WifiP2pManager.Channel[] opened = new WifiP2pManager.Channel[1];
        opened[0] = wifi.initialize(context, handler.getLooper(), () -> {
            if (channel == opened[0]) channel = null;
        });
        channel = opened[0];
        if (channel == null) return false;
        try {
            announce();
        } catch (RuntimeException e) {
            forget();
            throw e;
        }
        return true;
    }

    private void announce() {
        WifiP2pWfdInfo us = new WifiP2pWfdInfo();
        us.setEnabled(true);
        us.setDeviceType(WifiP2pWfdInfo.DEVICE_TYPE_WFD_SOURCE);
        us.setSessionAvailable(true);
        us.setControlPort(CastSession.PORT);
        us.setMaxThroughput(THROUGHPUT_MBPS);
        wifi.setWfdInfo(channel, us, result("announce"));
        if (changes == null) {
            changes = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    try {
                        changed(intent);
                    } catch (Throwable t) {
                        module.log(Log.ERROR, TAG, "Wi-Fi Direct change missed", t);
                    }
                }
            };
            IntentFilter filter = new IntentFilter(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION);
            filter.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
            register(changes, filter, null);
        }
    }

    private WifiP2pManager.ActionListener result(String what) {
        return new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
            }

            @Override
            public void onFailure(int reason) {
                module.log(Log.WARN, TAG, "Wi-Fi Direct " + what + " failed, reason " + reason);
                if (!what.equals("join")) return;
                handler.post(() -> {
                    if (target != null) failed("Wi-Fi couldn't reach the display (" + reason + ")");
                });
            }
        };
    }

    private void scan() {
        handler.removeCallbacks(scan);
        handler.postDelayed(scan, SCAN_EVERY_MS);
        if (!ready()) {
            nearby(false, Collections.emptyList());
            return;
        }
        if (target != null) return;
        wifi.discoverPeers(channel, result("search"));
        peers();
    }

    private void stopScan() {
        handler.removeCallbacks(scan);
        if (channel != null && target == null) {
            attempt("stop the search", () -> wifi.stopPeerDiscovery(channel, null));
            forget();
        }
    }

    private void forget() {
        BroadcastReceiver receiver = changes;
        WifiP2pManager.Channel old = channel;
        changes = null;
        channel = null;
        if (receiver != null) attempt("stop listening to Wi-Fi", () -> context.unregisterReceiver(receiver));
        if (old != null) handler.postDelayed(old::close, CLOSE_AFTER_LEAVING_MS);
    }

    private void peers() {
        wifi.requestPeers(channel, list -> handler.post(() -> {
            List<WifiP2pDevice> found = new ArrayList<>();
            for (WifiP2pDevice d : list.getDeviceList()) {
                WifiP2pWfdInfo info = d.getWfdInfo();
                if (info != null && info.isEnabled() && (info.getDeviceType() == WifiP2pWfdInfo.DEVICE_TYPE_PRIMARY_SINK
                        || info.getDeviceType() == WifiP2pWfdInfo.DEVICE_TYPE_SOURCE_OR_PRIMARY_SINK)) found.add(d);
            }
            nearby(true, found);
        }));
    }

    private void nearby(boolean on, List<WifiP2pDevice> found) {
        Bundle data = new Bundle();
        ArrayList<String> names = new ArrayList<>();
        ArrayList<String> addresses = new ArrayList<>();
        for (WifiP2pDevice d : found) {
            names.add(d.deviceName == null || d.deviceName.isEmpty() ? "Unnamed display" : d.deviceName);
            addresses.add(d.deviceAddress);
        }
        data.putBoolean("wifi", on);
        data.putStringArrayList("names", names);
        data.putStringArrayList("addresses", addresses);
        tell(NEARBY, data);
    }

    private void connect(String address) {
        if (!ready() || address == null) {
            failed("Wi-Fi is off");
            return;
        }
        drop();
        if (!ready()) return;
        target = address;
        WifiP2pConfig config = new WifiP2pConfig();
        config.deviceAddress = address;
        config.wps.setup = WpsInfo.PBC;
        // Lets the phone stay on its own Wi-Fi network as well.
        config.groupOwnerIntent = WifiP2pConfig.GROUP_OWNER_INTENT_MIN;
        dontRemember(config);
        handler.postDelayed(timeout, JOIN_MS);
        wifi.connect(channel, config, result("join"));
    }

    // Android otherwise saves the TV in its list of Wi-Fi Direct devices, where it outlives this module.
    private void dontRemember(WifiP2pConfig config) {
        try {
            WifiP2pConfig.class.getField("netId").setInt(config, TEMPORARY);
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "Android will remember this display", t);
        }
    }

    private void changed(Intent intent) {
        if (channel == null) return;
        if (WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION.equals(intent.getAction())) {
            if (target == null) peers();
            return;
        }
        NetworkInfo network = intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO);
        if (target == null || network == null) return;
        if (network.isConnected()) {
            wifi.requestGroupInfo(channel, group -> handler.post(() -> joined(group)));
        } else if (linked && !network.isConnectedOrConnecting()) {
            failed("The connection was lost");
        }
    }

    private void joined(WifiP2pGroup group) {
        if (group == null || target == null || linked || !contains(group, target)) return;
        try {
            InetAddress ours = null;
            for (InetAddress a : Collections.list(NetworkInterface.getByName(group.getInterface()).getInetAddresses())) {
                if (a instanceof Inet4Address) ours = a;
            }
            if (ours == null) {
                failed("The display gave no network address");
                return;
            }
            handler.removeCallbacks(timeout);
            linked = true;
            miracast(MIRACAST_SOURCE);
            open(ours, CastSession.PORT, false);
        } catch (Exception e) {
            failed("Couldn't connect: " + e.getMessage());
        }
    }

    private void open(InetAddress on, int port, boolean test) throws IOException {
        Doorman opened = new Doorman(on, port);
        door = opened;
        new Thread(() -> {
            Bundle links = new Bundle();
            String problem = null;
            try {
                if (test) {
                    try (Socket us = opened.call(); DatagramSocket packets = new DatagramSocket(0, on)) {
                        packets.setReceiveBufferSize(1 << 22);
                        links.putBundle("test", SharedLink.pack(us, packets));
                    }
                }
                opened.await((talk, packets) -> links.putBundle("display", SharedLink.pack(talk, packets)));
            } catch (SocketTimeoutException e) {
                problem = "The display didn't answer";
            } catch (Throwable t) {
                problem = "Couldn't connect: " + t.getMessage();
            }
            String why = problem;
            handler.post(() -> {
                boolean wanted = door == opened;
                if (wanted) door = null;
                if (wanted && why == null) tell(LINKED, links);
                if (wanted && why != null) failed(why);
                SharedLink.discard(links);
            });
        }, "hdmi169-door").start();
    }

    private void shut() {
        Doorman old = door;
        door = null;
        if (old == null) return;
        try {
            old.close();
        } catch (IOException e) {
            module.log(Log.WARN, TAG, "cast: port left open", e);
        }
    }

    private static boolean contains(WifiP2pGroup group, String address) {
        if (group.getOwner() != null && address.equalsIgnoreCase(group.getOwner().deviceAddress)) return true;
        for (WifiP2pDevice d : group.getClientList()) {
            if (address.equalsIgnoreCase(d.deviceAddress)) return true;
        }
        return false;
    }

    // Tells the Wi-Fi chip to favour the picture over scans for other networks.
    private void miracast(int mode) {
        try {
            WifiP2pManager.class.getMethod("setMiracastMode", int.class).invoke(wifi, mode);
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "no Miracast mode for Wi-Fi", t);
        }
    }

    // One that joined just before the cancel stays connected unless that connection is ended too.
    private void leave(WifiP2pManager.Channel on, String address, boolean joined) {
        if (joined) {
            wifi.removeGroup(on, result("leave"));
            return;
        }
        wifi.cancelConnect(on, result("cancel"));
        wifi.requestGroupInfo(on, group -> handler.post(() -> {
            if (group != null && contains(group, address)) wifi.removeGroup(on, result("leave"));
        }));
    }

    private void drop() {
        handler.removeCallbacks(timeout);
        shut();
        if (target == null) return;
        boolean joined = linked;
        String left = target;
        target = null;
        linked = false;
        if (joined) miracast(MIRACAST_OFF);
        if (channel != null) attempt("leave the display", () -> leave(channel, left, joined));
    }
}
