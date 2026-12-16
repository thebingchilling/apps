package app.root.fontoverlay;

import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.graphics.fonts.FontStyle;
import android.graphics.fonts.SystemFonts;
import android.graphics.fonts.FontVariationAxis;
import android.os.ParcelFileDescriptor;
import android.util.ArrayMap;
import android.util.Log;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import io.github.libxposed.api.XposedModule;

/** bindApplication sets the font map before Vector loads us, so it's rebuilt once here with no hook. */
public class FontOverlay extends XposedModule {
    private static final String TAG = "FontOverlay";
    private static final String DEFAULT_FAMILY = "sans-serif";

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        if (!param.isFirstPackage()) return;
        try {
            apply(param);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "fonts left unchanged in " + param.getPackageName(), t);
        }
    }

    private void apply(PackageLoadedParam param) throws Exception {
        String pkg = param.getPackageName();
        Set<String> saved = new HashSet<>(Arrays.asList(listRemoteFiles()));
        if (saved.isEmpty()) return;
        if (!StartGuard.enter(param.getApplicationInfo(), fingerprint(saved))) {
            log(Log.WARN, TAG, "fonts skipped in " + pkg + ": its last starts with them ended early. "
                    + "Pick or remove a font to try again.");
            return;
        }
        Fonts.Source source = new Fonts.Source() {
            @Override
            public ParcelFileDescriptor open(String name) throws IOException {
                return openRemoteFile(name);
            }

            @Override
            public boolean has(String name) {
                return saved.contains(name);
            }
        };
        FontFamily latin = load(source, Fonts.LATIN, Fonts.LATIN_BOLD, pkg);
        FontFamily emoji = loadEmoji(source, pkg);
        FontFamily cjk = load(source, Fonts.CJK, Fonts.CJK_BOLD, pkg);
        if (latin == null && emoji == null && cjk == null) return;

        Method getMap = Typeface.class.getDeclaredMethod("getSystemFontMap");
        Method setMap = Typeface.class.getDeclaredMethod("setSystemFontMap", Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Typeface> stock = new HashMap<>((Map<String, Typeface>) getMap.invoke(null));
        if (stock.isEmpty()) {
            log(Log.WARN, TAG, "no system font map yet in " + pkg);
            return;
        }

        Class<?> configClass = Class.forName("android.text.FontConfig");
        Object config = SystemFonts.class.getDeclaredMethod("getSystemPreinstalledFontConfig").invoke(null);
        @SuppressWarnings("unchecked")
        Map<String, FontFamily[]> stockFamilies = (Map<String, FontFamily[]>)
                SystemFonts.class.getDeclaredMethod("buildSystemFallback", configClass).invoke(null, config);
        Map<String, String> aliases = aliases(config, configClass);

        FontFamily defaultPrimary = primary(stockFamilies, DEFAULT_FAMILY);
        Map<String, Typeface> overlaid = new ArrayMap<>(stock.size());
        List<String> latinNames = new ArrayList<>();
        for (Map.Entry<String, Typeface> entry : stock.entrySet()) {
            String name = entry.getKey();
            Typeface original = entry.getValue();
            String base = stockFamilies.containsKey(name) ? name : aliases.get(name);
            FontFamily primary = base == null ? null : primary(stockFamilies, base);
            if (primary == null || original == null) {
                overlaid.put(name, original);
                continue;
            }
            boolean isDefaultFace = latin != null && sameFace(primary, defaultPrimary);
            if (isDefaultFace) latinNames.add(name);
            overlaid.put(name, build(name, original, isDefaultFace ? latin : null, primary, emoji, cjk));
        }

        setMap.invoke(null, overlaid);
        log(Log.INFO, TAG, pkg + ": overlaid " + overlaid.size() + " families, Latin font on " + latinNames);
    }

    private FontFamily load(Fonts.Source source, String standard, String bold, String pkg) {
        try {
            return Fonts.load(source, standard, bold);
        } catch (IOException | RuntimeException e) {
            log(Log.ERROR, TAG, "skipped the " + standard + " font in " + pkg, e);
            return null;
        }
    }

    private FontFamily loadEmoji(Fonts.Source source, String pkg) {
        if (!source.has(Fonts.EMOJI)) return null;
        Font font;
        try {
            font = Fonts.font(source.open(Fonts.EMOJI), 400);
        } catch (IOException | RuntimeException e) {
            log(Log.ERROR, TAG, "skipped the emoji font in " + pkg, e);
            return null;
        }
        // Text asking for emoji style (U+FE0F, keycaps) goes to the family tagged und-Zsye; the tag
        // can only be set through the hidden build(langTags, variant, isCustomFallback, ...).
        try {
            for (Method method : FontFamily.Builder.class.getDeclaredMethods()) {
                Object[] args = emojiBuildArgs(method);
                if (args == null) continue;
                method.setAccessible(true);
                return (FontFamily) method.invoke(new FontFamily.Builder(font), args);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            log(Log.WARN, TAG, "emoji font not tagged as emoji in " + pkg, e);
            return new FontFamily.Builder(font).build();
        }
        log(Log.WARN, TAG, "emoji font not tagged as emoji in " + pkg + ": no tagging build() visible");
        return new FontFamily.Builder(font).build();
    }

    private static Object[] emojiBuildArgs(Method method) {
        Class<?>[] types = method.getParameterTypes();
        if (!method.getName().equals("build") || types.length < 3 || types[0] != String.class) return null;
        Object[] args = new Object[types.length];
        int booleans = 0;
        for (int i = 0; i < types.length; i++) {
            if (types[i] == String.class) args[i] = "und-Zsye";
            else if (types[i] == int.class) args[i] = 0;
            else if (types[i] == boolean.class) args[i] = booleans++ == 0;
            else return null;
        }
        return args;
    }

    private String fingerprint(Set<String> saved) {
        StringBuilder result = new StringBuilder();
        for (String name : new TreeSet<>(saved)) {
            long size = -1;
            try (ParcelFileDescriptor fd = openRemoteFile(name)) {
                size = fd.getStatSize();
            } catch (IOException | RuntimeException ignored) {
            }
            result.append(name).append('=').append(size).append(';');
        }
        return result.toString();
    }

    private static Typeface build(String name, Typeface original, FontFamily latin, FontFamily primary,
                                  FontFamily emoji, FontFamily cjk) {
        Typeface.CustomFallbackBuilder builder = new Typeface.CustomFallbackBuilder(latin != null ? latin : primary);
        // Stock primary first, as CJK fonts carry Greek and Cyrillic; CJK before emoji keeps ★ ♥ as text, like stock.
        if (latin != null) builder.addCustomFallback(primary);
        if (cjk != null) builder.addCustomFallback(cjk);
        if (emoji != null) builder.addCustomFallback(emoji);
        int slant = original.isItalic() ? FontStyle.FONT_SLANT_ITALIC : FontStyle.FONT_SLANT_UPRIGHT;
        return builder.setStyle(new FontStyle(original.getWeight(), slant))
                .setSystemFallback(name)
                .build();
    }

    private static FontFamily primary(Map<String, FontFamily[]> families, String name) {
        FontFamily[] chain = families.get(name);
        return chain == null || chain.length == 0 ? null : chain[0];
    }

    private static Map<String, String> aliases(Object config, Class<?> configClass) throws Exception {
        Map<String, String> result = new ArrayMap<>();
        Class<?> aliasClass = Class.forName("android.text.FontConfig$Alias");
        Method getName = aliasClass.getMethod("getName");
        Method getOriginal = aliasClass.getMethod("getOriginal");
        for (Object alias : (List<?>) configClass.getMethod("getAliases").invoke(config)) {
            result.put((String) getName.invoke(alias), (String) getOriginal.invoke(alias));
        }
        return result;
    }

    private static boolean sameFace(FontFamily a, FontFamily b) {
        if (a == null || b == null || a.getSize() != b.getSize()) return false;
        for (int i = 0; i < a.getSize(); i++) {
            Font x = a.getFont(i);
            Font y = b.getFont(i);
            if (!Objects.equals(x.getFile(), y.getFile()) || x.getTtcIndex() != y.getTtcIndex()
                    || !shapeAxes(x).equals(shapeAxes(y))) {
                return false;
            }
        }
        return true;
    }

    private static Set<String> shapeAxes(Font font) {
        Set<String> axes = new HashSet<>();
        FontVariationAxis[] all = font.getAxes();
        if (all == null) return axes;
        for (FontVariationAxis axis : all) {
            String tag = axis.getTag();
            if (!tag.equals("wght") && !tag.equals("ital")) axes.add(tag + "=" + axis.getStyleValue());
        }
        return axes;
    }
}
