package app.root.fontoverlay;

import android.app.Activity;
import android.content.ContentResolver;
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
    /** {@code standard} is set only on a Bold slot: the slot it belongs to. {@code probe} passes on any one of its characters. */
    private record Slot(String name, String label, int weight, String probe, String sample, String missing,
                        String standard) {
    }

    private record Snapshot(boolean connected, String connection, Set<String> saved, Set<String> flex,
                            Typeface[] previews) {
    }

    private static final String LATIN_SAMPLE = "The quick brown fox 0123";
    private static final String CJK_SAMPLE = "永 中文 日本語 한국어";
    private static final String CJK_MISSING = "Chinese, Japanese or Korean characters";
    private static final String RETIRED_MEDIUM = "latin-medium";

    private static final Slot[] SLOTS = {
            new Slot(Fonts.LATIN, "Latin (standard or Flex)", 400, "A", LATIN_SAMPLE, "Latin letters", null),
            new Slot(Fonts.LATIN_BOLD, "Latin Bold (optional)", 700, "A", LATIN_SAMPLE, "Latin letters", Fonts.LATIN),
            new Slot(Fonts.CJK, "CJK (standard or Flex)", 400, "永あ한", CJK_SAMPLE, CJK_MISSING, null),
            new Slot(Fonts.CJK_BOLD, "CJK Bold (optional)", 700, "永あ한", CJK_SAMPLE, CJK_MISSING, Fonts.CJK),
            new Slot(Fonts.EMOJI, "Emoji", 400, "😀", "😀 👍🏽 ❤️ 🇯🇵 👩‍💻", "emoji", null),
    };

    // A save outlives a rotation, so its state belongs to the process, not to one activity.
    private static boolean sListening;
    private static volatile XposedService sService;
    private static MainActivity sShown;
    private static boolean sBusy;
    private static String sResult = "";

    private final TextView[] states = new TextView[SLOTS.length];
    private final TextView[] samples = new TextView[SLOTS.length];
    private final Button[] removes = new Button[SLOTS.length];
    private final Button[] chooses = new Button[SLOTS.length];
    private TextView status;
    private TextView result;
    private Snapshot shown;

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
        MainActivity activity = sShown;
        if (activity != null) activity.runOnUiThread(activity::refresh);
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
        result = text(root, "", 14);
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
        show();
        XposedService service = sService;
        new Thread(() -> {
            Snapshot snapshot = snapshot(service);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                shown = snapshot;
                show();
            });
        }).start();
    }

    private static Snapshot snapshot(XposedService service) {
        Set<String> saved = new HashSet<>();
        Set<String> flex = new HashSet<>();
        Typeface[] previews = new Typeface[SLOTS.length];
        if (service == null) {
            return new Snapshot(false, "Not connected to Vector. Enable Font Overlay in Vector, then open this again.",
                    saved, flex, previews);
        }
        try {
            saved.addAll(Arrays.asList(service.listRemoteFiles()));
            if (saved.remove(RETIRED_MEDIUM)) service.deleteRemoteFile(RETIRED_MEDIUM);
        } catch (RuntimeException e) {
            return new Snapshot(false, "Vector didn't answer: " + e.getMessage(), saved, flex, previews);
        }
        for (int i = 0; i < SLOTS.length; i++) {
            Slot slot = SLOTS[i];
            if (!saved.contains(slot.name())) continue;
            try {
                Font font = Fonts.font(service.openRemoteFile(slot.name()), slot.weight());
                if (slot.standard() == null && Fonts.flex(font) != null) flex.add(slot.name());
                previews[i] = new Typeface.CustomFallbackBuilder(new FontFamily.Builder(font).build())
                        .setSystemFallback("sans-serif").build();
            } catch (IOException | RuntimeException ignored) {
            }
        }
        return new Snapshot(true, "Connected to Vector.", saved, flex, previews);
    }

    private void show() {
        result.setText(sResult);
        Snapshot snapshot = shown;
        if (snapshot == null) {
            status.setText("Connecting to Vector…");
            for (int i = 0; i < SLOTS.length; i++) {
                chooses[i].setEnabled(false);
                removes[i].setEnabled(false);
            }
            return;
        }
        status.setText(snapshot.connection());
        for (int i = 0; i < SLOTS.length; i++) {
            Slot slot = SLOTS[i];
            boolean has = snapshot.saved().contains(slot.name());
            states[i].setText(state(slot, has, snapshot.saved(), snapshot.flex()));
            samples[i].setTypeface(snapshot.previews()[i] != null ? snapshot.previews()[i] : Typeface.DEFAULT);
            chooses[i].setEnabled(snapshot.connected() && !sBusy);
            removes[i].setEnabled(snapshot.connected() && has && !sBusy);
        }
    }

    private static String state(Slot slot, boolean has, Set<String> saved, Set<String> flex) {
        if (slot.standard() == null) {
            if (!has) return "Not set: the system font is used";
            return flex.contains(slot.name()) ? "Saved. Flex: it covers every weight itself" : "Saved";
        }
        if (flex.contains(slot.standard())) {
            return has ? "Saved, but not used: the standard font is Flex" : "Not needed: the standard font is Flex";
        }
        if (!saved.contains(slot.standard())) {
            return has ? "Saved, but only used with a standard font" : "Not set";
        }
        return has ? "Saved" : "Not set: bold is drawn from the standard font";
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
        ContentResolver resolver = getApplicationContext().getContentResolver();
        File cache = getCacheDir();
        run(slot.label() + ": checking…", () -> save(slot, uri, resolver, cache));
    }

    private void remove(int index) {
        Slot slot = SLOTS[index];
        run(slot.label() + ": removing…", () -> {
            requireService().deleteRemoteFile(slot.name());
            return slot.label() + " removed.";
        });
    }

    private interface Job {
        String run() throws Exception;
    }

    private void run(String working, Job job) {
        if (sBusy) return;
        sBusy = true;
        sResult = working;
        show();
        new Thread(() -> {
            String message;
            try {
                message = job.run();
            } catch (Exception e) {
                message = "Failed: " + e.getMessage();
            }
            String done = message;
            runOnUiThread(() -> {
                sBusy = false;
                sResult = done;
                refreshShown();
            });
        }).start();
    }

    /** After the picker, the process may be new and Vector's binder not here yet; it arrives within moments. */
    private static XposedService requireService() throws IOException, InterruptedException {
        for (int waited = 0; sService == null && waited < 5000; waited += 100) Thread.sleep(100);
        XposedService service = sService;
        if (service == null) throw new IOException("not connected to Vector");
        return service;
    }

    private static String save(Slot slot, Uri uri, ContentResolver resolver, File cache) throws Exception {
        XposedService service = requireService();
        File copy = new File(cache, slot.name());
        try {
            try (InputStream in = resolver.openInputStream(uri)) {
                if (in == null) throw new IOException("the file couldn't be opened");
                Files.copy(in, copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            String problem = problem(slot, copy);
            if (problem != null) return slot.label() + " not saved: " + problem;
            if (!store(service, slot.name(), copy)) {
                deleteQuietly(service, slot.name());
                return slot.label() + " not saved: copying it into Vector failed, so this slot is back to the system font.";
            }
            return slot.label() + " saved. You can delete the file you picked.";
        } finally {
            copy.delete();
        }
    }

    /**
     * Running apps have the old font mapped into memory, and truncating that file under them crashes
     * them. Deleting first gives the new font a new file while the old one lives on until they restart.
     */
    private static boolean store(XposedService service, String name, File copy) {
        deleteQuietly(service, name);
        try (ParcelFileDescriptor fd = service.openRemoteFile(name);
             FileOutputStream out = new FileOutputStream(fd.getFileDescriptor());
             InputStream in = new FileInputStream(copy)) {
            out.getChannel().truncate(0);
            copy(in, out);
            out.getFD().sync();
            return fd.getStatSize() == copy.length();
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static void deleteQuietly(XposedService service, String name) {
        try {
            service.deleteRemoteFile(name);
        } catch (RuntimeException ignored) {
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

        boolean covered = false;
        String probe = slot.probe();
        for (int offset = 0; offset < probe.length(); ) {
            int length = Character.charCount(probe.codePointAt(offset));
            String character = probe.substring(offset, offset + length);
            offset += length;
            if (!covers(font, paint, character)) continue;
            covered = true;
            if (draws(paint, character)) return null;
        }
        if (!covered) return "it has no " + slot.missing() + ".";
        return "Android draws nothing with it. Colour fonts that only have SVG glyphs aren't supported.";
    }

    private static boolean covers(Font font, Paint paint, String text) {
        PositionedGlyphs glyphs = TextRunShaper.shapeTextRun(text, 0, text.length(), 0, text.length(),
                0f, 0f, false, paint);
        for (int i = 0; i < glyphs.glyphCount(); i++) {
            if (font.equals(glyphs.getFont(i)) && glyphs.getGlyphId(i) != 0) return true;
        }
        return false;
    }

    private static boolean draws(Paint paint, String text) {
        Bitmap bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888);
        new Canvas(bitmap).drawText(text, 16, 120, paint);
        int[] pixels = new int[bitmap.getWidth() * bitmap.getHeight()];
        bitmap.getPixels(pixels, 0, bitmap.getWidth(), 0, 0, bitmap.getWidth(), bitmap.getHeight());
        bitmap.recycle();
        for (int pixel : pixels) {
            if ((pixel >>> 24) != 0) return true;
        }
        return false;
    }
}
