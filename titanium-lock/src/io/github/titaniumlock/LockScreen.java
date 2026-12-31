package io.github.titaniumlock;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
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

/** Full-screen passcode window shown over one Titanium screen. */
final class LockScreen extends Dialog {
    private enum Step { UNLOCK, CHECK_OLD, NEW, CONFIRM }

    private static final int BACKGROUND = 0xFF15181E;
    /** Marks lock windows, so one never tries to climb above another. */
    private static final String TAG = "titanium-lock";

    private final Activity activity;
    private final LockController controller;
    private final Runnable tick = this::refreshWait;
    private Step step;
    private char[] chosen;
    private boolean busy;
    private boolean oldChecked;
    /** Goes up on every reset, so results of work started before it are ignored. */
    private int generation;
    private TextView title;
    private TextView message;
    private EditText input;
    private Button ok;
    private Button change;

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
        window.setBackgroundDrawable(new ColorDrawable(BACKGROUND));
        window.setWindowAnimations(0);
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        window.getDecorView().setTag(TAG);
        setContentView(buildView());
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
        chosen = null;
        go(controller.store.isSet() ? Step.UNLOCK : Step.NEW, null);
    }

    /** Back leaves Titanium; it never reveals the page. */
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

    private View buildView() {
        int pad = dp(24);
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER);
        column.setPadding(pad, pad, pad, pad);

        title = new TextView(getContext());
        title.setTextSize(24);
        title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);
        column.addView(title, row(0));

        message = new TextView(getContext());
        message.setTextSize(15);
        message.setTextColor(0xFFC3C8D2);
        message.setGravity(Gravity.CENTER);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        column.addView(message, row(12));

        input = new EditText(getContext());
        input.setInputType(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setImeOptions(
                EditorInfo.IME_ACTION_DONE
                        | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                        | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setSaveEnabled(false);
        input.setGravity(Gravity.CENTER);
        input.setContentDescription("Passcode");
        input.setOnEditorActionListener(
                (view, action, event) -> {
                    if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) submit();
                    return true;
                });
        column.addView(input, row(24));

        ok = new Button(getContext());
        ok.setOnClickListener(view -> submit());
        column.addView(ok, row(16));

        change = new Button(getContext(), null, android.R.attr.borderlessButtonStyle);
        change.setText("Change passcode");
        change.setOnClickListener(view -> go(Step.CHECK_OLD, null));
        column.addView(change, row(8));

        ScrollView scroll = new ScrollView(getContext());
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(true);
        scroll.addView(column);
        return scroll;
    }

    private LinearLayout.LayoutParams row(int topDp) {
        int width = Math.min(dp(360), getContext().getResources().getDisplayMetrics().widthPixels);
        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(width - dp(48), ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topDp);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getContext().getResources().getDisplayMetrics().density);
    }

    private void go(Step next, String note) {
        step = next;
        input.setText("");
        change.setVisibility(next == Step.UNLOCK ? View.VISIBLE : View.GONE);
        switch (next) {
            case UNLOCK:
                show("Titanium is locked", "Enter your passcode.", "Unlock");
                break;
            case CHECK_OLD:
                show("Change passcode", "Enter your current passcode.", "Next");
                break;
            case NEW:
                show(
                        "Set a passcode",
                        "Use at least " + Passcode.MIN_LENGTH + " letters or numbers. If you "
                                + "forget it, the only way in is to clear Titanium's data.",
                        "Next");
                break;
            case CONFIRM:
                show("Confirm passcode", "Enter it again.", "Save");
                break;
        }
        if (note != null) message.setText(note);
        setBusy(false);
        input.requestFocus();
        refreshWait();
    }

    private void show(String heading, String text, String button) {
        title.setText(heading);
        message.setText(text);
        ok.setText(button);
    }

    private void submit() {
        if (busy || !ok.isEnabled()) return;
        char[] entered = new char[input.length()];
        input.getText().getChars(0, entered.length, entered, 0);
        if (entered.length == 0) return;
        boolean choosing = step == Step.NEW || step == Step.CONFIRM;
        if (choosing && !oldChecked && controller.store.isSet()) {
            reset(); // A passcode was set from another window in the meantime.
            return;
        }
        switch (step) {
            case UNLOCK:
            case CHECK_OLD:
                check(entered);
                break;
            case NEW:
                if (entered.length < Passcode.MIN_LENGTH) {
                    message.setText("Use at least " + Passcode.MIN_LENGTH + " characters.");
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
        input.setEnabled(!value);
        change.setEnabled(!value);
    }

    /** Counts down while attempts are blocked. */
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
