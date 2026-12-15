package app.root.fontoverlay;

import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.os.ParcelFileDescriptor;

import java.io.IOException;

/** The saved font files, and how both the app and the hooks turn them into families. */
final class Fonts {
    static final String LATIN = "latin";
    static final String LATIN_BOLD = "latin-bold";
    static final String CJK = "cjk";
    static final String CJK_BOLD = "cjk-bold";
    static final String EMOJI = "emoji";

    interface Source {
        ParcelFileDescriptor open(String name) throws IOException;

        boolean has(String name);
    }

    private Fonts() {
    }

    static Font font(ParcelFileDescriptor fd, int weight) throws IOException {
        try (fd) {
            return new Font.Builder(fd).setWeight(weight).build();
        }
    }

    /** A Flex font has a weight axis and covers every weight itself, so it needs no bold file. */
    static FontFamily flex(Font standard) {
        return new FontFamily.Builder(standard).buildVariableFamily();
    }

    static FontFamily load(Source source, String standard, String bold) throws IOException {
        if (!source.has(standard)) return null;
        Font regular = font(source.open(standard), 400);
        FontFamily flex = flex(regular);
        if (flex != null) return flex;
        FontFamily.Builder builder = new FontFamily.Builder(regular);
        if (bold != null && source.has(bold)) builder.addFont(font(source.open(bold), 700));
        return builder.build();
    }
}
