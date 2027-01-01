package io.github.titaniumlock;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inspector.WindowInspector;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;

final class LockScreen extends Dialog {
    private enum Step { UNLOCK, CHECK_OLD, NEW, CONFIRM }

    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final String TAG = "titanium-lock";

    private final Activity activity;
    private final LockController controller;
    private final Runnable tick = this::refreshWait;
    private Step step;
    private char[] chosen;
    private boolean busy;
    private boolean oldChecked;
    private int generation;
    private TextView title;
    private TextView message;
    private EditText input;
    private TextView ok;
    private Button change;
    private Button letters;
    private View pad;
    private boolean lettersAllowed;

    LockScreen(Activity activity, LockController controller) {
        super(activity, android.R.style.Theme_Material_NoActionBar);
        this.activity = activity;
        this.controller = controller;
        setCancelable(false);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        window.setWindowAnimations(0);
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        window.getDecorView().setTag(TAG);
        build();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher()
                    .registerOnBackInvokedCallback(
                            OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::leave);
        }
        reset();
    }

    /** Back to the start, so nobody can carry on with a passcode change someone else began. */
    void reset() {
        generation++;
        oldChecked = false;
        lettersAllowed = false;
        chosen = null;
        go(controller.store.isSet() ? Step.UNLOCK : Step.NEW, null);
    }

    private void leave() {
        activity.moveTaskToBack(true);
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent event) {
        if (code == KeyEvent.KEYCODE_BACK) {
            leave();
            return true;
        }
        return super.onKeyUp(code, event);
    }

    /** If a page or extension opened a window on top of the lock, move the lock back above it. */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus || !isShowing() || activity.isFinishing()) return;
        View own = getWindow().getDecorView();
        own.post(
                () -> {
                    if (!isShowing() || activity.isFinishing() || !isCovered(own)) return;
                    WindowManager manager = activity.getWindowManager();
                    ViewGroup.LayoutParams params = own.getLayoutParams();
                    manager.removeViewImmediate(own);
                    manager.addView(own, params);
                });
    }

    private static boolean isCovered(View own) {
        List<View> windows = WindowInspector.getGlobalWindowViews(); // Oldest first.
        for (int i = windows.indexOf(own) + 1; i < windows.size(); i++) {
            if (!TAG.equals(windows.get(i).getTag())) return true;
        }
        return false;
    }

    private void build() {
        Palette palette = new Palette(getContext());
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(palette.surface));
        window.setStatusBarColor(palette.surface);
        window.setNavigationBarColor(palette.surface);
        ScrollView scroll =
                new ScrollView(getContext()) {
                    @Override
                    protected void onConfigurationChanged(Configuration config) {
                        post(LockScreen.this::rebuild);
                    }
                };
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(true);
        scroll.addView(buildContent(palette));
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 30) {
            int bars =
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            window.getInsetsController().setSystemBarsAppearance(palette.dark ? 0 : bars, bars);
        }
    }

    /** Picks up a new theme or rotation without losing what has been typed. */
    private void rebuild() {
        if (!isShowing()) return;
        String typed = input.getText().toString();
        boolean wasBusy = busy;
        boolean letters = lettersAllowed;
        CharSequence note = message.getText();
        build();
        go(step, note.toString());
        allowLetters(letters);
        input.setText(typed);
        input.setSelection(typed.length());
        if (wasBusy) setBusy(true);
    }

    private View buildContent(Palette palette) {
        DisplayMetrics metrics = getContext().getResources().getDisplayMetrics();
        boolean sideBySide = metrics.widthPixels > metrics.heightPixels && metrics.heightPixels < dp(600);
        LinearLayout content = new LinearLayout(getContext());
        content.setOrientation(sideBySide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(24), dp(24), dp(24), dp(24));

        LinearLayout header = new LinearLayout(getContext());
        header.setOrientation(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER);
        title = text(28, palette.onSurface);
        header.addView(title);
        message = text(14, palette.onSurfaceVariant);
        message.setMinLines(3);
        message.setPadding(0, dp(12), 0, 0);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        header.addView(message);
        header.addView(buildInput(palette));
        letters = textButton("My passcode has letters", palette);
        letters.setOnClickListener(view -> allowLetters(true));
        header.addView(letters);
        change = textButton("Change passcode", palette);
        change.setOnClickListener(view -> go(Step.CHECK_OLD, null));
        header.addView(change);
        content.addView(header, new LinearLayout.LayoutParams(dp(300), WRAP));

        pad = buildPad(palette);
        LinearLayout.LayoutParams padPlace = new LinearLayout.LayoutParams(WRAP, WRAP);
        if (sideBySide) padPlace.leftMargin = dp(32);
        else padPlace.topMargin = dp(16);
        content.addView(pad, padPlace);
        return content;
    }

    private EditText buildInput(Palette palette) {
        input = new EditText(getContext());
        input.setBackground(null);
        input.setTextColor(palette.onSurface);
        input.setTextSize(28);
        input.setCursorVisible(false);
        input.setImeOptions(
                EditorInfo.IME_ACTION_DONE
                        | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                        | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setSaveEnabled(false);
        input.setGravity(Gravity.CENTER);
        input.setMinWidth(dp(300));
        input.setContentDescription("Passcode");
        input.setOnEditorActionListener(
                (view, action, event) -> {
                    if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) submit();
                    return true;
                });
        return input;
    }

    private LinearLayout buildPad(Palette palette) {
        LinearLayout rows = new LinearLayout(getContext());
        rows.setOrientation(LinearLayout.VERTICAL);
        for (String keys : new String[] {"123", "456", "789"}) {
            LinearLayout row = new LinearLayout(getContext());
            for (char digit : keys.toCharArray()) row.addView(digitKey(digit, palette));
            rows.addView(row);
        }
        LinearLayout last = new LinearLayout(getContext());
        TextView delete = key("\u232B", palette.tonal, palette.onTonal, this::deleteDigit);
        delete.setContentDescription("Delete");
        delete.setOnLongClickListener(
                view -> {
                    if (!busy) input.setText("");
                    return true;
                });
        last.addView(delete);
        last.addView(digitKey('0', palette));
        ok = key("OK", palette.primary, palette.onPrimary, this::submit);
        ok.setTextSize(20);
        last.addView(ok);
        rows.addView(last);
        return rows;
    }

    private TextView digitKey(char digit, Palette palette) {
        return key(
                String.valueOf(digit),
                palette.key,
                palette.onSurface,
                () -> {
                    if (!busy) input.append(String.valueOf(digit));
                });
    }

    private void deleteDigit() {
        int length = input.length();
        if (!busy && length > 0) input.getText().delete(length - 1, length);
    }

    private TextView key(String label, int fill, int ink, Runnable action) {
        TextView key = new Button(getContext());
        key.setText(label);
        key.setTextSize(28);
        key.setTextColor(ink);
        key.setPadding(0, 0, 0, 0);
        key.setStateListAnimator(null);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(fill);
        key.setBackground(ripple(circle, null, ink));
        key.setOnClickListener(
                view -> {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    action.run();
                });
        LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(dp(76), dp(76));
        place.setMargins(dp(8), dp(6), dp(8), dp(6));
        key.setLayoutParams(place);
        return key;
    }

    private Button textButton(String label, Palette palette) {
        Button button = new Button(getContext());
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTextColor(palette.primary);
        button.setStateListAnimator(null);
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(dp(24));
        pill.setColor(Color.WHITE);
        button.setBackground(ripple(null, pill, palette.primary));
        button.setLayoutParams(new LinearLayout.LayoutParams(WRAP, dp(48)));
        button.setPadding(dp(16), 0, dp(16), 0);
        return button;
    }

    private static RippleDrawable ripple(Drawable content, Drawable mask, int ink) {
        return new RippleDrawable(ColorStateList.valueOf(ink & 0x00FFFFFF | 0x1F000000), content, mask);
    }

    private TextView text(int size, int color) {
        TextView view = new TextView(getContext());
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getContext().getResources().getDisplayMetrics().density);
    }

    private void allowLetters(boolean allow) {
        lettersAllowed = allow;
        input.setInputType(
                allow
                        ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                        : InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setShowSoftInputOnFocus(allow);
        boolean checking = step == Step.UNLOCK || step == Step.CHECK_OLD;
        letters.setVisibility(
                checking && !allow && !controller.store.isDigits() ? View.VISIBLE : View.GONE);
        InputMethodManager keyboard = getContext().getSystemService(InputMethodManager.class);
        input.requestFocus();
        if (allow) keyboard.showSoftInput(input, 0);
        else keyboard.hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    private void go(Step next, String note) {
        step = next;
        input.setText("");
        change.setVisibility(next == Step.UNLOCK ? View.VISIBLE : View.GONE);
        switch (next) {
            case UNLOCK:
                show("Titanium is locked", "Enter your passcode.");
                break;
            case CHECK_OLD:
                show("Change passcode", "Enter your current passcode.");
                break;
            case NEW:
                show(
                        "Set a passcode",
                        "Use at least " + Passcode.MIN_LENGTH + " digits. If you forget it, "
                                + "the only way in is to clear Titanium Lock's data.");
                break;
            case CONFIRM:
                show("Confirm passcode", "Enter it again.");
                break;
        }
        if (note != null) message.setText(note);
        boolean checking = next == Step.UNLOCK || next == Step.CHECK_OLD;
        allowLetters(lettersAllowed && checking);
        setBusy(false);
        refreshWait();
    }

    private void show(String heading, String text) {
        title.setText(heading);
        message.setText(text);
    }

    private void submit() {
        if (busy || !ok.isEnabled()) return;
        char[] entered = new char[input.length()];
        input.getText().getChars(0, entered.length, entered, 0);
        if (entered.length == 0) return;
        boolean choosing = step == Step.NEW || step == Step.CONFIRM;
        if (choosing && !oldChecked && controller.store.isSet()) {
            reset();
            return;
        }
        switch (step) {
            case UNLOCK:
            case CHECK_OLD:
                check(entered);
                break;
            case NEW:
                if (entered.length < Passcode.MIN_LENGTH) {
                    message.setText("Use at least " + Passcode.MIN_LENGTH + " digits.");
                } else {
                    chosen = entered;
                    go(Step.CONFIRM, null);
                }
                break;
            case CONFIRM:
                if (Arrays.equals(entered, chosen)) {
                    save(entered);
                } else {
                    go(Step.NEW, "Those didn't match. Choose a passcode again.");
                }
                break;
        }
    }

    private void check(char[] entered) {
        Step from = step;
        inBackground(
                () -> controller.store.check(entered),
                right -> {
                    if (!right) {
                        go(from, "Wrong passcode.");
                    } else if (from == Step.CHECK_OLD) {
                        oldChecked = true;
                        go(Step.NEW, null);
                    } else {
                        controller.unlock();
                    }
                });
    }

    private void save(char[] entered) {
        inBackground(
                () -> {
                    try {
                        return controller.store.save(entered);
                    } catch (GeneralSecurityException e) {
                        return false;
                    }
                },
                saved -> {
                    if (saved) {
                        controller.unlock();
                    } else {
                        go(Step.NEW, "Couldn't save the passcode. Try again.");
                    }
                });
    }

    private interface Task { boolean run(); }

    private interface Result { void accept(boolean value); }

    private void inBackground(Task task, Result result) {
        setBusy(true);
        int startedIn = generation;
        View decor = getWindow().getDecorView();
        new Thread(
                        () -> {
                            boolean value = task.run();
                            decor.post(
                                    () -> {
                                        if (isShowing() && generation == startedIn) result.accept(value);
                                    });
                        },
                        "titanium-lock")
                .start();
    }

    private void setBusy(boolean value) {
        busy = value;
        ok.setEnabled(!value);
        pad.setAlpha(value ? 0.5f : 1f);
        change.setEnabled(!value);
    }

    private void refreshWait() {
        View decor = getWindow().getDecorView();
        decor.removeCallbacks(tick);
        if (busy || (step != Step.UNLOCK && step != Step.CHECK_OLD)) return;
        long seconds = (controller.store.waitMs() + 999) / 1000;
        if (seconds > 0) {
            ok.setEnabled(false);
            message.setText("Too many wrong attempts. Try again in " + seconds + " seconds.");
            decor.postDelayed(tick, 1000);
        } else if (!ok.isEnabled()) {
            ok.setEnabled(true);
            message.setText("Enter your passcode.");
        }
    }
}
