package app.root.hdmi169;

import android.app.ActivityManager;
import android.app.Dialog;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.SystemClock;
import android.os.UserHandle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.InvocationTargetException;

// A Material 3 bottom sheet in the phone's own colours, built by hand: modules carry no libraries or resources.
final class CastMenu extends Dialog {
    private static final int TYPE_STATUS_BAR_SUB_PANEL = 2017;
    private static final int MAX_WIDTH_DP = 640;
    private static final int ACTIVITY_TYPE_STANDARD = 1;
    private static final int MAX_TASKS = 30;
    private static final int MAX_APPS = 8;
    private static final int AUDIBLE = 30;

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
    private boolean choosing;
    private TestDisplay watched;
    private Preview preview;
    private PopupWindow more;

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
            unwatch();
            handler.post(cast::closed);
        });
        update();
    }

    private void window(Window window) {
        window.setType(TYPE_STATUS_BAR_SUB_PANEL);
        window.setBackgroundDrawable(new ColorDrawable(0));
        window.setDecorFitsSystemWindows(false);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
        window.setDimAmount(0.32f);
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        window.setWindowAnimations(android.R.style.Animation_InputMethod);
        window.setTitle("Cast to TV");
        WindowManager.LayoutParams lp = window.getAttributes();
        lp.setFitInsetsTypes(WindowInsets.Type.systemBars());
        window.setAttributes(lp);

        sheet = new LinearLayout(getContext());
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(surface);
        background.setCornerRadius(dp(28));
        ScrollView scroll = new ScrollView(getContext());
        // Clear of the navigation bar and the edges.
        scroll.setBackground(new InsetDrawable(background, dp(8), 0, dp(8), dp(8)));
        scroll.addView(sheet);
        sheet.setPadding(dp(16), dp(12), dp(16), dp(20));
        setContentView(scroll);
        int width = getContext().getResources().getDisplayMetrics().widthPixels;
        window.setLayout(width > dp(MAX_WIDTH_DP) ? dp(MAX_WIDTH_DP) : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    void update() {
        handler.removeCallbacks(tick);
        // Only what changed is rebuilt, so a row isn't replaced under a finger.
        String state = cast.name() + "|" + (cast.mode() != null) + "|" + cast.problem + "|" + cast.wifi + "|"
                + cast.serverReady() + "|" + (cast.name() == null ? cast.names : "") + "|" + cast.app() + "|"
                + cast.appState() + "|" + choosing + "|" + cast.waiting() + "|" + cast.connected();
        if (!state.equals(shown)) {
            shown = state;
            build();
        }
        if (cast.connected()) {
            detail.setText(describe());
            if (cast.test() != null) handler.postDelayed(tick, 1_000);
        }
    }

    private void build() {
        unwatch();
        sheet.removeAllViews();
        View handle = new View(getContext());
        handle.setBackground(shape(quiet, 2));
        handle.setAlpha(0.4f);
        LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(dp(32), dp(4));
        bar.gravity = Gravity.CENTER_HORIZONTAL;
        bar.bottomMargin = dp(20);
        sheet.addView(handle, bar);
        String name = cast.name();
        boolean on = cast.connected();
        if (name != null && more != null) more.dismiss();
        if (!on) choosing = false;
        if (choosing) {
            chooseApp();
            return;
        }
        TextView title = label(sheet, name == null ? "Cast to TV" : on ? "Casting to " + name : "Connecting to " + name, 24, text, false);
        if (name == null && cast.serverReady()) moreButton(title);
        String hint = !cast.wifi ? "Turn on Wi-Fi to find TVs nearby." : "Looking for TVs nearby. Open screen mirroring on the TV if it isn't listed.";
        detail = label(sheet, name == null ? hint : on ? "" : "Say yes on the TV if it asks.", 14, quiet, false);
        if (cast.problem != null) label(sheet, cast.problem, 14, error, false);
        View gap = new View(getContext());
        sheet.addView(gap, new LinearLayout.LayoutParams(1, dp(16)));
        if (name == null) {
            if (cast.waiting() != null) row(cast.waiting(), "Plugged in", icon(), cast::connectWired);
            for (int i = 0; i < cast.names.size(); i++) {
                int index = i;
                row(cast.names.get(i), "Wireless display", icon(), () -> cast.connect(index));
            }
        } else {
            if (on) {
                if (cast.test() != null) preview();
                if (cast.app() != null) row("Whole screen", "Everything on the phone, in 16:9", icon(), cast::castScreen);
                row(cast.app() == null ? "One app" : "Another app", "Only the app, in Android's floating window", icon(),
                        () -> choose(true));
            }
            button(on ? "Disconnect" : "Cancel", cast::disconnect);
        }
    }

    // Out of the way, so it isn't picked by accident.
    private void moreButton(TextView title) {
        sheet.removeView(title);
        LinearLayout top = new LinearLayout(getContext());
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView dots = new TextView(getContext());
        dots.setText("\u22ee");
        dots.setTextSize(24);
        dots.setTextColor(quiet);
        dots.setGravity(Gravity.CENTER);
        dots.setContentDescription("More options");
        dots.setBackground(pressable(0, text, 24));
        dots.setOnClickListener(this::openMore);
        top.addView(dots, new LinearLayout.LayoutParams(dp(48), dp(48)));
        sheet.addView(top);
    }

    private void openMore(View from) {
        TextView test = new TextView(getContext());
        test.setText(Cast.TEST_NAME);
        test.setTextSize(16);
        test.setTextColor(text);
        test.setGravity(Gravity.CENTER_VERTICAL);
        test.setPadding(dp(16), 0, dp(16), 0);
        test.setBackground(pressable(container, text, 12));
        more = new PopupWindow(test, dp(200), dp(56), true);
        more.setElevation(dp(3));
        test.setOnClickListener(v -> {
            more.dismiss();
            handler.post(cast::connectTest);
        });
        more.showAsDropDown(from, 0, 0, Gravity.END);
    }

    @Override
    public void dismiss() {
        if (more != null) more.dismiss();
        super.dismiss();
    }

    private void choose(boolean on) {
        choosing = on;
        update();
    }

    private void chooseApp() {
        label(sheet, "Cast one app", 24, text, false);
        detail = label(sheet, "", 14, quiet, false);
        sheet.addView(new View(getContext()), new LinearLayout.LayoutParams(1, dp(16)));
        PackageManager packages = getContext().getPackageManager();
        int added = 0;
        for (ActivityManager.RunningTaskInfo task : getContext().getSystemService(ActivityManager.class).getRunningTasks(MAX_TASKS)) {
            if (added == MAX_APPS || task.topActivity == null || !isApp(task)) continue;
            try {
                ApplicationInfo app = app(packages, task);
                String name = packages.getApplicationLabel(app).toString();
                int id = task.taskId;
                row(name, null, packages.getUserBadgedIcon(packages.getApplicationIcon(app),
                        UserHandle.getUserHandleForUid(app.uid)), () -> cast.castApp(id, app.uid, name));
                added++;
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        button("Back", () -> choose(false));
    }

    // A work profile's or second copy of an app has the same name but its own uid, which its sound is found by.
    private static ApplicationInfo app(PackageManager packages, ActivityManager.RunningTaskInfo task)
            throws PackageManager.NameNotFoundException {
        String name = task.topActivity.getPackageName();
        try {
            int user = task.getClass().getField("userId").getInt(task);
            return (ApplicationInfo) PackageManager.class.getMethod("getApplicationInfoAsUser", String.class, int.class, int.class)
                    .invoke(packages, name, 0, user);
        } catch (InvocationTargetException e) {
            throw new PackageManager.NameNotFoundException(name);
        } catch (ReflectiveOperationException e) {
            return packages.getApplicationInfo(name, 0);
        }
    }

    // Not the home screen or the list of recent apps.
    private static boolean isApp(ActivityManager.RunningTaskInfo task) {
        try {
            return task.getClass().getField("topActivityType").getInt(task) == ACTIVITY_TYPE_STANDARD;
        } catch (ReflectiveOperationException e) {
            return true;
        }
    }

    // What a TV would show, played from what the test display received.
    private void preview() {
        TestDisplay test = cast.test();
        VideoMode mode = cast.mode();
        TextureView video = new TextureView(getContext());
        video.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(16));
            }
        });
        video.setClipToOutline(true);
        video.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
                try {
                    texture.setDefaultBufferSize(mode.width, mode.height);
                    preview = new Preview(new Surface(texture), mode);
                    watched = test;
                    test.watch(preview);
                } catch (Exception e) {
                    video.setVisibility(View.GONE);
                }
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
                unwatch();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture texture) {
            }
        });
        int width = Math.min(getContext().getResources().getDisplayMetrics().widthPixels, dp(MAX_WIDTH_DP)) - dp(48);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(width, width * mode.height / mode.width);
        size.bottomMargin = dp(16);
        sheet.addView(video, size);
    }

    private void unwatch() {
        if (watched != null) watched.watch(null);
        if (preview != null) preview.close();
        watched = null;
        preview = null;
    }

    private String describe() {
        if (choosing) return "Pick from the apps that are open. Notifications and the rest of the phone stay off the TV.";
        return subject() + size();
    }

    private String subject() {
        String app = cast.app();
        if (app == null) return "";
        switch (cast.appState()) {
            case AppCast.FLOATING:
                return "Only " + app + ". The rest of the phone is yours.\n";
            case AppCast.FULL_SCREEN:
                return "Only " + app + ". It has no floating window, so the TV goes black when you leave it.\n";
            case AppCast.CLOSED:
                return app + " was closed, so the TV is black.\n";
            case AppCast.BROKEN:
                return "This phone couldn't cast " + app + " on its own, so the TV is black.\n";
            default:
                return "Opening " + app + "\u2026\n";
        }
    }

    private String size() {
        VideoMode mode = cast.mode();
        if (mode == null) return cast.app() == null ? "The TV shows everything on the phone." : "";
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
                + test.lost + ", errors: " + test.errors + "\nSound: "
                + (test.sounds == 0 ? "none" : test.loudest > AUDIBLE ? "playing" : "silent");
    }

    private Drawable icon() {
        return new BitmapDrawable(getContext().getResources(), CastIcon.draw(dp(24), accent));
    }

    private void row(String title, String about, Drawable picture, Runnable action) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setMinimumHeight(dp(72));
        row.setBackground(pressable(container, text, 20));
        ImageView icon = new ImageView(getContext());
        icon.setImageDrawable(picture);
        int side = dp(about == null ? 40 : 24);
        LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(side, side);
        iconSize.setMarginEnd(dp(16));
        row.addView(icon, iconSize);
        LinearLayout words = new LinearLayout(getContext());
        words.setOrientation(LinearLayout.VERTICAL);
        TextView first = label(words, title, 16, text, false);
        first.setMaxLines(1);
        first.setEllipsize(TextUtils.TruncateAt.END);
        if (about != null) label(words, about, 14, quiet, false);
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
