package app.root.fontoverlay;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.graphics.text.PositionedGlyphs;
import android.graphics.text.TextRunShaper;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.TypedValue;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

public class MainActivity extends Activity {
    private record Slot(String name, String label, int weight, String probe, String sample, String missing) {
    }

    private static final Slot[] SLOTS = {
            new Slot(Fonts.LATIN, "Latin (Regular, or one variable font)", 400, "A",
                    "The quick brown fox 0123", "Latin letters"),
            new Slot(Fonts.LATIN_MEDIUM, "Latin Medium (optional)", 500, "A",
                    "The quick brown fox 0123", "Latin letters"),
            new Slot(Fonts.LATIN_BOLD, "Latin Bold (optional)", 700, "A",
                    "The quick brown fox 0123", "Latin letters"),
            new Slot(Fonts.CJK, "CJK", 400, "永", "永 中文 日本語 한국어", "CJK characters"),
            new Slot(Fonts.EMOJI, "Emoji", 400, "😀", "😀 👍🏽 ❤️ 🇯🇵 👩‍💻", "emoji"),
    };

    private static boolean sListening;
    private static volatile XposedService sService;
    private static MainActivity sShown;

    private final TextView[] states = new TextView[SLOTS.length];
    private final TextView[] samples = new TextView[SLOTS.length];
    private final Button[] removes = new Button[SLOTS.length];
    private final Button[] chooses = new Button[SLOTS.length];
    private TextView status;
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(layout());
        if (!sListening) {
            sListening = true;
            XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
                @Override
                public void onServiceBind(XposedService service) {
                    sService = service;
                    refreshShown();
                }

                @Override
                public void onServiceDied(XposedService service) {
                    sService = null;
                    refreshShown();
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        sShown = this;
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sShown == this) sShown = null;
    }

    private static void refreshShown() {
        MainActivity shown = sShown;
        if (shown != null) shown.runOnUiThread(shown::refresh);
    }

    private View layout() {
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return WindowInsets.CONSUMED;
        });

        status = text(root, "", 14);
        for (int i = 0; i < SLOTS.length; i++) {
            final int index = i;
            TextView label = text(root, SLOTS[i].label(), 18);
            label.setPadding(0, dp(20), 0, 0);
            states[i] = text(root, "", 14);
            samples[i] = text(root, SLOTS[i].sample(), 24);
            LinearLayout buttons = new LinearLayout(this);
            chooses[i] = button(buttons, "Choose file", v -> choose(index));
            removes[i] = button(buttons, "Remove", v -> remove(index));
            root.addView(buttons);
        }
        TextView note = text(root, "Your fonts are copied into Vector, so you can delete the files you picked. "
                + "Changes reach the apps you tick in Vector the next time each one starts: "
                + "restart those apps, or restart the phone.", 14);
        note.setPadding(0, dp(24), 0, 0);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        return scroll;
    }

    private TextView text(LinearLayout parent, String value, int sp) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        parent.addView(view);
        return view;
    }

    private Button button(LinearLayout parent, String label, View.OnClickListener onClick) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(onClick);
        parent.addView(button);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void refresh() {
        XposedService service = sService;
        Set<String> saved = new HashSet<>();
        if (service == null) {
            status.setText("Not connected to Vector. Enable Font Overlay in Vector, then open this again.");
        } else {
            try {
                saved.addAll(Arrays.asList(service.listRemoteFiles()));
                status.setText("Connected to Vector.");
            } catch (RuntimeException e) {
                status.setText("Vector didn't answer: " + e.getMessage());
            }
        }
        for (int i = 0; i < SLOTS.length; i++) {
            boolean has = saved.contains(SLOTS[i].name());
            states[i].setText(has ? "Saved" : "Not set: the system font is used");
            samples[i].setTypeface(has ? savedTypeface(service, SLOTS[i]) : Typeface.DEFAULT);
            chooses[i].setEnabled(service != null && !busy);
            removes[i].setEnabled(service != null && has && !busy);
        }
        if (!saved.contains(Fonts.LATIN) && (saved.contains(Fonts.LATIN_MEDIUM) || saved.contains(Fonts.LATIN_BOLD))) {
            states[0].setText("Not set: Medium and Bold are only used with a Regular font");
        }
    }

    private Typeface savedTypeface(XposedService service, Slot slot) {
        try {
            Font font = Fonts.font(service.openRemoteFile(slot.name()), slot.weight());
            return new Typeface.CustomFallbackBuilder(Fonts.family(font, null, null))
                    .setSystemFallback("sans-serif").build();
        } catch (IOException | RuntimeException e) {
            return Typeface.DEFAULT;
        }
    }

    private void choose(int index) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        startActivityForResult(intent, index);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode < 0 || requestCode >= SLOTS.length) return;
        Slot slot = SLOTS[requestCode];
        Uri uri = data.getData();
        run(slot.label() + ": checking…", () -> save(slot, uri));
    }

    private void remove(int index) {
        Slot slot = SLOTS[index];
        run(slot.label() + ": removing…", () -> {
            XposedService service = requireService();
            service.deleteRemoteFile(slot.name());
            return slot.label() + " removed.";
        });
    }

    private interface Job {
        String run() throws Exception;
    }

    private void run(String working, Job job) {
        busy = true;
        status.setText(working);
        refreshButtons();
        new Thread(() -> {
            String result;
            try {
                result = job.run();
            } catch (Exception e) {
                result = "Failed: " + e.getMessage();
            }
            String message = result;
            runOnUiThread(() -> {
                busy = false;
                refresh();
                status.setText(message);
            });
        }).start();
    }

    private void refreshButtons() {
        for (int i = 0; i < SLOTS.length; i++) {
            chooses[i].setEnabled(false);
            removes[i].setEnabled(false);
        }
    }

    private XposedService requireService() throws IOException {
        XposedService service = sService;
        if (service == null) throw new IOException("not connected to Vector");
        return service;
    }

    private String save(Slot slot, Uri uri) throws Exception {
        XposedService service = requireService();
        File copy = new File(getCacheDir(), slot.name());
        try {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("the file couldn't be opened");
                Files.copy(in, copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            String problem = problem(slot, copy);
            if (problem != null) return slot.label() + " not saved: " + problem;
            try (ParcelFileDescriptor fd = service.openRemoteFile(slot.name());
                 FileOutputStream out = new FileOutputStream(fd.getFileDescriptor());
                 InputStream in = new FileInputStream(copy)) {
                out.getChannel().truncate(0);
                copy(in, out);
            }
            return slot.label() + " saved. You can delete the file you picked.";
        } finally {
            copy.delete();
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[1 << 16];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
    }

    /** Asks Android's own font stack, so any format it can draw passes and nothing else does. */
    private static String problem(Slot slot, File file) {
        Font font;
        try {
            font = new Font.Builder(file).setWeight(slot.weight()).build();
        } catch (IOException | RuntimeException e) {
            return "Android can't read this file. Pick a .ttf, .otf or .ttc font.";
        }
        Typeface typeface = new Typeface.CustomFallbackBuilder(new FontFamily.Builder(font).build()).build();
        Paint paint = new Paint();
        paint.setTypeface(typeface);
        paint.setTextSize(96);

        String probe = slot.probe();
        PositionedGlyphs glyphs = TextRunShaper.shapeTextRun(probe, 0, probe.length(), 0, probe.length(),
                0f, 0f, false, paint);
        boolean covered = false;
        for (int i = 0; i < glyphs.glyphCount(); i++) {
            if (font.equals(glyphs.getFont(i)) && glyphs.getGlyphId(i) != 0) covered = true;
        }
        if (!covered) return "it has no " + slot.missing() + ".";

        Bitmap bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888);
        new Canvas(bitmap).drawText(probe, 16, 120, paint);
        int[] pixels = new int[bitmap.getWidth() * bitmap.getHeight()];
        bitmap.getPixels(pixels, 0, bitmap.getWidth(), 0, 0, bitmap.getWidth(), bitmap.getHeight());
        bitmap.recycle();
        for (int pixel : pixels) {
            if ((pixel >>> 24) != 0) return null;
        }
        return "Android draws nothing with it. Colour fonts that only have SVG glyphs aren't supported.";
    }
}
