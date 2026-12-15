package app.root.fontoverlay;

import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.os.ParcelFileDescriptor;

import java.io.IOException;

/** The saved font files, and how both the app and the hooks turn them into families. */
final class Fonts {
    static final String LATIN = "latin";
    static final String LATIN_MEDIUM = "latin-medium";
    static final String LATIN_BOLD = "latin-bold";
    static final String CJK = "cjk";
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

    /** One font gets its weights from its own wght axis when it has one; Medium and Bold files are used as they are. */
    static FontFamily family(Font regular, Font medium, Font bold) {
        if (medium == null && bold == null) {
            FontFamily variable = new FontFamily.Builder(regular).buildVariableFamily();
            if (variable != null) return variable;
        }
        FontFamily.Builder builder = new FontFamily.Builder(regular);
        if (medium != null) builder.addFont(medium);
        if (bold != null) builder.addFont(bold);
        return builder.build();
    }

    static FontFamily latin(Source source) throws IOException {
        if (!source.has(LATIN)) return null;
        return family(font(source.open(LATIN), 400),
                source.has(LATIN_MEDIUM) ? font(source.open(LATIN_MEDIUM), 500) : null,
                source.has(LATIN_BOLD) ? font(source.open(LATIN_BOLD), 700) : null);
    }

    static FontFamily single(Source source, String name) throws IOException {
        if (!source.has(name)) return null;
        return family(font(source.open(name), 400), null, null);
    }
}
