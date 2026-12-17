package app.wifimac.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import app.wifimac.core.Config;
import app.wifimac.core.Mac;
import app.wifimac.core.Protocol;
import app.wifimac.core.Rule;
import io.github.libxposed.service.XposedService;

/** The single screen: status, current network, and the list of networks to randomize. */
public final class MainActivity extends Activity implements ConfigStore.Listener {
    private static final long POLL_MS = 3_000;
    private static final long NO_ANSWER_MS = 2_500;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ConfigStore store;

    private TextView statusView;
    private Button reEnableButton;
    private TextView vectorView;
    private Button scopeButton;
    private TextView networkView;
    private Button networkButton;
    private LinearLayout listView;

    /** Latest status from the hook, or null if it hasn't answered. */
    private Bundle status;
    private long lastAnswerAt;
    private boolean receiverOn;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = ConfigStore.get(this);
        setContentView(buildLayout());
    }

    @Override
    protected void onResume() {
        super.onResume();
        store.setListener(this);
        IntentFilter f = new IntentFilter(Protocol.ACTION_STATUS);
        // Only senders holding our signature permission (the system process) can reach this.
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, f, Protocol.PERMISSION, null, RECEIVER_EXPORTED);
        } else {
            registerReceiver(statusReceiver, f, Protocol.PERMISSION, null);
        }
        receiverOn = true;
        poll.run();
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        store.setListener(null);
        handler.removeCallbacks(poll);
        if (receiverOn) {
            unregisterReceiver(statusReceiver);
            receiverOn = false;
        }
    }

    @Override
    public void onServiceChanged() {
        render();
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            store.sendCommand(Protocol.CMD_STATUS);
            handler.postDelayed(MainActivity.this::render, NO_ANSWER_MS);
            handler.postDelayed(this, POLL_MS);
        }
    };

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            Bundle extras = intent.getExtras();
            status = extras == null ? new Bundle() : extras;
            lastAnswerAt = System.currentTimeMillis();
            render();
        }
    };

    // ---------------------------------------------------------------------------------
    // Rendering
    // ---------------------------------------------------------------------------------

    private void render() {
        boolean answering = status != null
                && System.currentTimeMillis() - lastAnswerAt < POLL_MS + NO_ANSWER_MS;
        String state = answering ? status.getString(Protocol.EXTRA_STATE, "") : "";
        boolean ready = Protocol.STATE_READY.equals(state);

        // Hook status
        StringBuilder s = new StringBuilder();
        if (!answering) {
            s.append("Hook: not active\n");
            s.append("Enable this module in Vector with the System Framework scope, then "
                    + "restart. Until then nothing on your phone is changed.");
        } else {
            switch (state) {
                case Protocol.STATE_READY:
                    s.append("Hook: ready");
                    break;
                case Protocol.STATE_UNSUPPORTED:
                    s.append("Hook: not supported on this ROM (doing nothing)");
                    break;
                case Protocol.STATE_STOPPED:
                    s.append("Hook: stopped after errors (Android's normal behaviour is back)");
                    break;
                default:
                    s.append("Hook: waiting for Wi-Fi to start");
                    break;
            }
            String detail = status.getString(Protocol.EXTRA_DETAIL, "");
            if (!detail.isEmpty()) s.append('\n').append(detail);
            String fw = status.getString(Protocol.EXTRA_FRAMEWORK);
            if (fw != null) s.append("\nFramework: ").append(fw);
            s.append("\nMACs applied since boot: ").append(status.getLong(Protocol.EXTRA_APPLIED_COUNT));
            int hookRules = status.getInt(Protocol.EXTRA_CONFIG_RULES, -1);
            int localRules = store.load().rules().size();
            if (hookRules >= 0 && hookRules != localRules) {
                s.append("\nHook sees ").append(hookRules).append(" network(s), app has ")
                        .append(localRules).append(": open Vector, then reopen this app.");
            }
        }
        statusView.setText(s);
        reEnableButton.setVisibility(Protocol.STATE_STOPPED.equals(state) ? View.VISIBLE : View.GONE);

        // Vector connection
        XposedService svc = store.service();
        if (svc == null) {
            vectorView.setText("Vector: not connected. Enable this module in Vector. Changes are "
                    + "saved on this phone but the hook can't read them after a restart.");
            scopeButton.setVisibility(View.GONE);
        } else if (!store.hasSystemScope()) {
            vectorView.setText("Vector: connected, but System Framework is not in scope.");
            scopeButton.setVisibility(View.VISIBLE);
        } else {
            vectorView.setText("Vector: connected, scope System Framework ✓");
            scopeButton.setVisibility(View.GONE);
        }

        // Current network
        Config config = store.load();
        String key = answering ? status.getString(Protocol.EXTRA_NET_KEY) : null;
        String ssid = answering ? status.getString(Protocol.EXTRA_NET_SSID) : null;
        Rule current = config.find(key);
        Map<String, Long> changes = lastChanges();
        if (key == null) {
            networkView.setText(answering ? "Not connected to Wi-Fi" : "Unknown (hook not active)");
            networkButton.setVisibility(View.GONE);
        } else {
            StringBuilder n = new StringBuilder();
            n.append(ssid).append('\n');
            n.append("MAC: ").append(status.getString(Protocol.EXTRA_NET_MAC, "?"));
            if (current == null) {
                n.append("\nNot on your list: Android's normal MAC is used.");
            } else {
                Long at = changes.get(key);
                if (at != null) n.append("\nLast changed ").append(ago(at));
                long next = status.getLong(Protocol.EXTRA_NEXT_ROTATE, 0);
                if (next > 0) {
                    n.append("\nNext new MAC ").append(DateUtils.getRelativeTimeSpanString(
                            next, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
                }
            }
            networkView.setText(n);
            networkButton.setVisibility(ready && (current == null || current.isRandom())
                    ? View.VISIBLE : View.GONE);
            if (current == null) {
                networkButton.setText("Add this network");
                final String k = key;
                final String name = ssid;
                networkButton.setOnClickListener(v -> editRule(Rule.random(k, name, 0), true));
            } else {
                networkButton.setText("New MAC now");
                networkButton.setOnClickListener(v -> {
                    store.sendCommand(Protocol.CMD_ROTATE);
                    toast("Reconnecting with a new MAC…");
                });
            }
        }

        // Network list
        listView.removeAllViews();
        if (config.isEmpty()) {
            listView.addView(text("No networks yet. Connect to a network that throttles you and "
                    + "tap \"Add this network\".", false));
        }
        for (Rule r : config.rules()) listView.addView(row(r, changes.get(r.key)));
    }

    private View row(Rule r, Long changedAt) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        row.addView(text(r.ssid.isEmpty() ? r.key : r.ssid, true));
        String d;
        if (r.isRandom()) {
            d = "Random MAC on every connect";
            if (r.rotateMinutes > 0) d += ", new one every " + r.rotateMinutes + " min";
        } else {
            d = "Custom MAC " + r.customMac;
        }
        if (changedAt != null) d += "\nLast changed " + ago(changedAt);
        row.addView(text(d, false));
        LinearLayout buttons = new LinearLayout(this);
        buttons.addView(button("Edit", v -> editRule(r, false)));
        buttons.addView(button("Remove", v -> new AlertDialog.Builder(this)
                .setMessage("Stop changing the MAC for " + r.ssid + "?")
                .setPositiveButton("Remove", (dlg, w) -> save(store.load().without(r.key)))
                .setNegativeButton("Cancel", null)
                .show()));
        row.addView(buttons);
        return row;
    }

    // ---------------------------------------------------------------------------------
    // Edit dialog
    // ---------------------------------------------------------------------------------

    private void editRule(Rule rule, boolean isNew) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);

        RadioGroup modes = new RadioGroup(this);
        RadioButton random = new RadioButton(this);
        random.setId(View.generateViewId());
        random.setText("Random MAC (new on every connect)");
        RadioButton custom = new RadioButton(this);
        custom.setId(View.generateViewId());
        custom.setText("Custom MAC (advanced)");
        modes.addView(random);
        modes.addView(custom);
        box.addView(modes);

        EditText rotate = new EditText(this);
        rotate.setInputType(InputType.TYPE_CLASS_NUMBER);
        rotate.setHint("Rotate every … minutes (blank = never)");
        if (rule.rotateMinutes > 0) rotate.setText(String.valueOf(rule.rotateMinutes));
        box.addView(rotate);
        TextView rotateHelp = text("Set it just under the network's time limit, e.g. 28 for "
                + "\"30 minutes free\". Wi-Fi drops for a few seconds each time; it waits while "
                + "you're on a call.", false);
        box.addView(rotateHelp);

        EditText mac = new EditText(this);
        mac.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        mac.setHint("aa:bb:cc:dd:ee:ff");
        mac.setText(rule.isCustom() ? rule.customMac : Mac.random());
        box.addView(mac);
        Button fill = button("Fill with a random MAC", v -> mac.setText(Mac.random()));
        box.addView(fill);

        Runnable sync = () -> {
            boolean isRandom = random.isChecked();
            rotate.setVisibility(isRandom ? View.VISIBLE : View.GONE);
            rotateHelp.setVisibility(isRandom ? View.VISIBLE : View.GONE);
            mac.setVisibility(isRandom ? View.GONE : View.VISIBLE);
            fill.setVisibility(isRandom ? View.GONE : View.VISIBLE);
        };
        modes.check(rule.isCustom() ? custom.getId() : random.getId());
        modes.setOnCheckedChangeListener((g, id) -> sync.run());
        sync.run();

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(rule.ssid)
                .setView(scroll)
                .setPositiveButton(isNew ? "Add" : "Save", null)
                .setNegativeButton("Cancel", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    Rule updated;
                    if (random.isChecked()) {
                        String txt = rotate.getText().toString().trim();
                        int minutes = 0;
                        if (!txt.isEmpty()) {
                            try {
                                minutes = Integer.parseInt(txt);
                            } catch (NumberFormatException e) {
                                minutes = -1;
                            }
                            if (minutes < 1 || minutes > Rule.MAX_ROTATE_MINUTES) {
                                rotate.setError("1 to " + Rule.MAX_ROTATE_MINUTES + " minutes");
                                return;
                            }
                        }
                        updated = Rule.random(rule.key, rule.ssid, minutes);
                    } else {
                        String problem = Mac.validateCustom(mac.getText().toString());
                        if (problem != null) {
                            mac.setError(problem);
                            return;
                        }
                        updated = Rule.custom(rule.key, rule.ssid, mac.getText().toString());
                    }
                    save(store.load().with(updated));
                    dialog.dismiss();
                    if (isNew) {
                        toast("Added. Tap \"New MAC now\" (or reconnect) to switch MAC.");
                    }
                }));
        dialog.show();
    }

    private void save(Config config) {
        if (!store.save(config)) {
            toast("Saved on this phone, but Vector isn't connected: the hook won't see it "
                    + "after a restart until Vector is enabled.");
        }
        handler.postDelayed(() -> store.sendCommand(Protocol.CMD_STATUS), 300);
        render();
    }

    // ---------------------------------------------------------------------------------
    // Layout helpers
    // ---------------------------------------------------------------------------------

    private View buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));

        root.addView(header("Status"));
        statusView = text("", false);
        root.addView(statusView);
        reEnableButton = button("Re-enable", v -> {
            store.sendCommand(Protocol.CMD_RESET_ERRORS);
            toast("Re-enabled");
        });
        root.addView(reEnableButton);
        vectorView = text("", false);
        vectorView.setPadding(0, dp(8), 0, 0);
        root.addView(vectorView);
        scopeButton = button("Request System Framework scope", v -> requestScope());
        root.addView(scopeButton);

        root.addView(header("Current network"));
        networkView = text("", false);
        root.addView(networkView);
        networkButton = button("", null);
        root.addView(networkButton);

        root.addView(header("Networks that get a new MAC"));
        listView = new LinearLayout(this);
        listView.setOrientation(LinearLayout.VERTICAL);
        root.addView(listView);

        root.addView(header("Good to know"));
        root.addView(text("• Networks not on this list are never touched.\n"
                + "• Your phone's real MAC is never changed. Remove a network, or turn the "
                + "module off in Vector, and everything is back to normal.\n"
                + "• A new MAC is a new device: sign-in pages (\"accept terms\") will show again.\n"
                + "• Some networks also track the device name or a login. On Android 15+, turn "
                + "off \"Send device name\" for the network in Wi-Fi settings.", false));

        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        return scroll;
    }

    private void requestScope() {
        XposedService svc = store.service();
        if (svc == null) return;
        try {
            svc.requestScope(Collections.singletonList("system"),
                    new XposedService.OnScopeEventListener() {
                        @Override
                        public void onScopeRequestApproved(java.util.List<String> approved) {
                            runOnUiThread(() -> {
                                toast("Scope granted. Restart for it to take effect.");
                                render();
                            });
                        }

                        @Override
                        public void onScopeRequestFailed(String message) {
                            runOnUiThread(() -> toast("Scope request failed: " + message));
                        }
                    });
            toast("Approve the request in Vector's notification.");
        } catch (Throwable t) {
            toast("Couldn't request scope: " + t.getMessage());
        }
    }

    private Map<String, Long> lastChanges() {
        Map<String, Long> out = new HashMap<>();
        if (status == null) return out;
        try {
            JSONObject o = new JSONObject(status.getString(Protocol.EXTRA_LAST_CHANGES, "{}"));
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                out.put(k, o.getLong(k));
            }
        } catch (Exception ignored) {
            // Leave empty.
        }
        return out;
    }

    private CharSequence ago(long when) {
        return DateUtils.getRelativeTimeSpanString(when, System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS);
    }

    private TextView header(String s) {
        TextView t = text(s, true);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.setPadding(0, dp(20), 0, dp(6));
        return t;
    }

    private TextView text(String s, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
