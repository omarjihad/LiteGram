package org.telegram.messenger;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;

import java.lang.reflect.Field;
import java.util.Map;

/**
 * LiteGram: app-wide font chosen by the user. Bundled fonts are under the SIL Open Font
 * License (license files next to them in assets/fonts/lg).
 */
public class LiteGramFonts {

    /** key, display name, asset prefix (empty = system font) */
    public static final String[][] FONTS = {
            {"", "خط النظام (الأصلي)", ""},
            {"cairo", "Cairo", "fonts/lg/Cairo"},
            {"tajawal", "Tajawal", "fonts/lg/Tajawal"},
            {"almarai", "Almarai", "fonts/lg/Almarai"},
            {"plex", "IBM Plex Arabic", "fonts/lg/IBMPlexArabic"},
            {"kufi", "Noto Kufi Arabic", "fonts/lg/NotoKufiArabic"},
    };

    private static Typeface regular, bold;
    private static boolean applied;

    public static String current() {
        return LiteGramConfig.prefsString("font", "");
    }

    public static Typeface regular(String key) {
        String prefix = prefix(key);
        return prefix.isEmpty() ? Typeface.DEFAULT : AndroidUtilities.getTypeface(prefix + "-Regular.ttf");
    }

    public static Typeface boldOf(String key) {
        String prefix = prefix(key);
        return prefix.isEmpty() ? Typeface.DEFAULT_BOLD : AndroidUtilities.getTypeface(prefix + "-Bold.ttf");
    }

    private static String prefix(String key) {
        for (String[] f : FONTS) {
            if (f[0].equals(key)) return f[2];
        }
        return "";
    }

    /** Bold font for AndroidUtilities.bold(), or null for the default. */
    public static Typeface bold() {
        return applied ? bold : null;
    }

    /** Called once at app start, before any text is drawn. */
    public static void apply() {
        String key = current();
        if (key.isEmpty()) return;
        try {
            regular = regular(key);
            bold = boldOf(key);
            if (regular == null || bold == null) return;
            if (Build.VERSION.SDK_INT >= 28) {
                try {
                    org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("Landroid/graphics/Typeface;");
                } catch (Throwable ignore) {
                }
            }
            setStatic("DEFAULT", regular);
            setStatic("SANS_SERIF", regular);
            setStatic("DEFAULT_BOLD", bold);
            try {
                Field f = Typeface.class.getDeclaredField("sDefaults");
                f.setAccessible(true);
                Object arr = f.get(null);
                if (arr instanceof Typeface[]) {
                    Typeface[] t = (Typeface[]) arr;
                    if (t.length > 0) t[0] = regular;
                    if (t.length > 1) t[1] = bold;
                }
            } catch (Throwable ignore) {
            }
            try {
                Field f = Typeface.class.getDeclaredField("sSystemFontMap");
                f.setAccessible(true);
                @SuppressWarnings("unchecked")
                Map<String, Typeface> map = (Map<String, Typeface>) f.get(null);
                if (map != null) {
                    map.put("sans-serif", regular);
                    map.put("sans-serif-medium", bold);
                }
            } catch (Throwable ignore) {
            }
            try {
                java.lang.reflect.Method m = Typeface.class.getDeclaredMethod("setDefault", Typeface.class);
                m.setAccessible(true);
                m.invoke(null, regular);
            } catch (Throwable ignore) {
            }
            applied = true;
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private static void setStatic(String name, Typeface value) {
        try {
            Field f = Typeface.class.getDeclaredField(name);
            f.setAccessible(true);
            f.set(null, value);
        } catch (Throwable ignore) {
        }
    }

    /** Saves the choice and restarts the app so every screen uses it. */
    public static void choose(Context context, String key) {
        LiteGramConfig.setString("font", key);
        try {
            Intent i = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
            if (i != null) {
                i = Intent.makeRestartActivityTask(i.getComponent());
                context.startActivity(i);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        AndroidUtilities.runOnUIThread(() -> Runtime.getRuntime().exit(0), 300);
    }
}
