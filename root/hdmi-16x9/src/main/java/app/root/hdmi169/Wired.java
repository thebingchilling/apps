package app.root.hdmi169;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Color;
import android.hardware.display.DeviceProductInfo;
import android.view.Display;
import android.view.WindowManager;
import android.widget.FrameLayout;

import io.github.libxposed.api.XposedModule;

// A display Android itself connected: a cable, or the phone's own casting. Android copies the phone to it until a
// window is put on it, so covering it switches it off.
final class Wired {
    final Display display;
    final String name;
    boolean off;
    private Presentation cover;
    private ScreenSound sound;

    Wired(Display display) {
        this.display = display;
        DeviceProductInfo product = display.getDeviceProductInfo();
        String given = product == null ? null : product.getName();
        name = given == null || given.trim().isEmpty() ? display.getName() : given.trim();
    }

    void cover(Context context, Runnable closed) {
        if (cover != null) return;
        Presentation made = new Presentation(context, display);
        made.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        made.getWindow().setTitle("HdmiOff");
        FrameLayout black = new FrameLayout(made.getContext());
        black.setBackgroundColor(Color.BLACK);
        made.setContentView(black);
        made.setOnDismissListener(d -> {
            if (cover != made) return;
            cover = null;
            closed.run();
        });
        made.show();
        cover = made;
    }

    void uncover() {
        Presentation old = cover;
        cover = null;
        if (old != null) old.dismiss();
    }

    // What Android would play on the display goes to the phone's speaker.
    void sound(XposedModule module, Context context) {
        if (sound != null) return;
        sound = new ScreenSound(module, context);
        sound.keepOffTv();
    }

    void soundBack() {
        if (sound != null) sound.endKeepOffTv();
        sound = null;
    }
}
