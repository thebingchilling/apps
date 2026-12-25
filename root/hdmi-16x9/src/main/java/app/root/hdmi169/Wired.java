package app.root.hdmi169;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Color;
import android.hardware.display.DeviceProductInfo;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import io.github.libxposed.api.XposedModule;

// A display Android itself connected: a cable, or the phone's own casting. Android copies the phone to it until a
// window is put on it, so one app, or nothing, is shown by covering it.
final class Wired {
    private static final int MOST_PIXELS = 1080;

    interface Screen {
        void ready(Surface surface, int width, int height, int fps);
    }

    final Display display;
    final String name;
    String app;
    int appState;
    int task;
    boolean off;
    private Presentation cover;
    private SurfaceView picture;
    private ScreenSound sound;

    Wired(Display display) {
        this.display = display;
        DeviceProductInfo product = display.getDeviceProductInfo();
        String given = product == null ? null : product.getName();
        name = given == null || given.trim().isEmpty() ? display.getName() : given.trim();
    }

    // Without a screen it's plain black. The window stays if there is one: without it the whole phone would show for a moment.
    void cover(Context context, Screen screen, Runnable closed) {
        if (cover != null) {
            if (picture != null) picture.setVisibility(View.GONE);
            return;
        }
        Presentation made = new Presentation(context, display);
        made.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        made.getWindow().setTitle("HdmiOneApp");
        FrameLayout black = new FrameLayout(made.getContext());
        black.setBackgroundColor(Color.BLACK);
        if (screen != null) black.addView(picture(made.getContext(), screen), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        made.setContentView(black);
        made.setOnDismissListener(d -> {
            if (cover != made) return;
            cover = null;
            closed.run();
        });
        made.show();
        cover = made;
    }

    private SurfaceView picture(Context context, Screen screen) {
        Display.Mode mode = display.getMode();
        int wide = mode.getPhysicalWidth();
        int high = mode.getPhysicalHeight();
        float fit = Math.min(1, (float) MOST_PIXELS / Math.min(wide, high));
        int width = Math.round(wide * fit) & ~1;
        int height = Math.round(high * fit) & ~1;
        picture = new SurfaceView(context);
        picture.getHolder().setFixedSize(width, height);
        picture.getHolder().addCallback(new SurfaceHolder.Callback() {
            private boolean fresh;

            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                fresh = true;
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
                if (!fresh || w != width || h != height) return;
                fresh = false;
                screen.ready(holder.getSurface(), width, height, Math.round(mode.getRefreshRate()));
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
            }
        });
        return picture;
    }

    void uncover() {
        Presentation old = cover;
        cover = null;
        picture = null;
        if (old != null) old.dismiss();
    }

    // The app keeps the TV's own sound, straight from Android; everything else moves to the phone's speaker.
    void sound(XposedModule module, Context context, int uid) {
        if (sound == null) {
            sound = new ScreenSound(module, context);
            sound.keepOffTv(uid);
        } else {
            sound.only(uid);
        }
    }

    void soundBack() {
        if (sound != null) sound.endKeepOffTv();
        sound = null;
    }
}
