package app.root.hdmi169;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

// A Material 3 bottom sheet in the phone's own colours, built by hand: modules carry no libraries or resources.
final class CastMenu extends Dialog {
    private static final int TYPE_STATUS_BAR_SUB_PANEL = 2017;
    private static final int MAX_WIDTH_DP = 640;

    private final Cast cast;
    private final Handler handler;
    private final Runnable tick = this::update;
    private final float density;
    private final int surface;
    private final int container;
    private final int text;
    private final int quiet;
    private final int accent;
    private final int onAccent;
    private final int error;
    private LinearLayout sheet;
    private TextView detail;
    private String shown = "";
    private int lastFrames;
    private long lastTick;

    CastMenu(Context context, Cast cast, Handler handler) {
        super(context, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        this.cast = cast;
        this.handler = handler;
        density = context.getResources().getDisplayMetrics().density;
        boolean dark = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        surface = context.getColor(dark ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_50);
        container = context.getColor(dark ? android.R.color.system_neutral1_800 : android.R.color.system_neutral1_100);
        text = context.getColor(dark ? android.R.color.system_neutral1_100 : android.R.color.system_neutral1_900);
        quiet = context.getColor(dark ? android.R.color.system_neutral2_200 : android.R.color.system_neutral2_700);
        accent = context.getColor(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
        onAccent = context.getColor(dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_0);
        error = dark ? 0xfff2b8b5 : 0xffb3261e;
        window(getWindow());
        setCanceledOnTouchOutside(true);
        setOnDismissListener(d -> {
            handler.removeCallbacks(tick);
            handler.post(cast::closed);
        });
        update();
    }

    private void window(Window window) {
        window.setType(TYPE_STATUS_BAR_SUB_PANEL);
        window.setBackgroundDrawable(new ColorDrawable(0));
        window.setDecorFitsSystemWindows(false);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(0.32f);
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        window.setWindowAnimations(android.R.style.Animation_InputMethod);
        window.setTitle("Cast to TV");
        WindowManager.LayoutParams lp = window.getAttributes();
        lp.setFitInsetsTypes(WindowInsets.Type.statusBars());
        window.setAttributes(lp);

        sheet = new LinearLayout(getContext());
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(surface);
        background.setCornerRadii(new float[] {dp(28), dp(28), dp(28), dp(28), 0, 0, 0, 0});
        ScrollView scroll = new ScrollView(getContext());
        scroll.setBackground(background);
        scroll.addView(sheet);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            sheet.setPadding(dp(16), dp(12), dp(16), dp(20)
                    + insets.getInsets(WindowInsets.Type.navigationBars()).bottom);
            return insets;
        });
        setContentView(scroll);
        int width = getContext().getResources().getDisplayMetrics().widthPixels;
        window.setLayout(width > dp(MAX_WIDTH_DP) ? dp(MAX_WIDTH_DP) : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    void update() {
        handler.removeCallbacks(tick);
        // Only what changed is rebuilt, so a row isn't replaced under a finger.
        String state = cast.name() + "|" + (cast.mode() != null) + "|" + cast.problem + "|" + cast.wifi + "|"
                + cast.serverReady() + "|" + (cast.name() == null ? cast.names : "");
        if (!state.equals(shown)) {
            shown = state;
            build();
        }
        if (cast.mode() != null) {
            detail.setText(describe());
            if (cast.test() != null) handler.postDelayed(tick, 1_000);
        }
    }

    private void build() {
        sheet.removeAllViews();
        View handle = new View(getContext());
        handle.setBackground(shape(quiet, 2));
        handle.setAlpha(0.4f);
        LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(dp(32), dp(4));
        bar.gravity = Gravity.CENTER_HORIZONTAL;
        bar.bottomMargin = dp(20);
        sheet.addView(handle, bar);
        String name = cast.name();
        boolean on = cast.mode() != null;
        label(sheet, name == null ? "Cast to TV" : on ? "Casting to " + name : "Connecting to " + name, 24, text, false);
        String hint = !cast.wifi ? "Turn on Wi-Fi to find TVs nearby." : "Looking for TVs nearby. Open screen mirroring on the TV if it isn't listed.";
        detail = label(sheet, name == null ? hint : on ? "" : "Say yes on the TV if it asks.", 14, quiet, false);
        if (cast.problem != null) label(sheet, cast.problem, 14, error, false);
        View gap = new View(getContext());
        sheet.addView(gap, new LinearLayout.LayoutParams(1, dp(16)));
        if (name == null) {
            for (int i = 0; i < cast.names.size(); i++) {
                int index = i;
                row(cast.names.get(i), "Wireless display", () -> cast.connect(index));
            }
            if (cast.serverReady()) row(Cast.TEST_NAME, "On this phone, no TV needed", cast::connectTest);
        } else {
            button(on ? "Disconnect" : "Cancel", cast::disconnect);
        }
    }

    private String describe() {
        VideoMode mode = cast.mode();
        TestDisplay test = cast.test();
        String size = mode.width + " × " + mode.height;
        if (test == null) return size + ", up to " + mode.fps + " pictures a second";
        int frames = test.frames;
        long now = SystemClock.uptimeMillis();
        String rate = lastTick == 0 || now - lastTick < 500 ? ""
                : ", " + Math.round((frames - lastFrames) * 1000f / (now - lastTick)) + " pictures a second";
        lastFrames = frames;
        lastTick = now;
        return size + rate + "\nReceived " + frames + " pictures, "
                + String.format(java.util.Locale.getDefault(), "%.1f", test.bytes / 1e6) + " MB\nLost packets: "
                + test.lost + ", errors: " + test.errors;
    }

    private void row(String title, String about, Runnable action) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setMinimumHeight(dp(72));
        row.setBackground(pressable(container, text, 20));
        ImageView icon = new ImageView(getContext());
        icon.setImageBitmap(CastIcon.draw(dp(24), accent));
        LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(24), dp(24));
        iconSize.setMarginEnd(dp(16));
        row.addView(icon, iconSize);
        LinearLayout words = new LinearLayout(getContext());
        words.setOrientation(LinearLayout.VERTICAL);
        TextView first = label(words, title, 16, text, false);
        first.setMaxLines(1);
        first.setEllipsize(TextUtils.TruncateAt.END);
        label(words, about, 14, quiet, false);
        row.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.setOnClickListener(v -> handler.post(action));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        sheet.addView(row, lp);
    }

    private void button(String title, Runnable action) {
        TextView button = label(sheet, title, 16, onAccent, true);
        button.setGravity(Gravity.CENTER);
        button.setBackground(pressable(accent, onAccent, 28));
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        button.setOnClickListener(v -> handler.post(action));
        button.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
    }

    private TextView label(LinearLayout parent, String words, int sp, int color, boolean strong) {
        TextView view = new TextView(getContext());
        view.setText(words);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(strong ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        if (parent == sheet && !strong) view.setPadding(dp(8), sp > 20 ? 0 : dp(4), dp(8), 0);
        parent.addView(view);
        return view;
    }

    private RippleDrawable pressable(int color, int ripple, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(ripple & 0xffffff | 0x1f000000), shape(color, radius), null);
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private int dp(int value) {
        return Math.round(value * density);
    }
}
