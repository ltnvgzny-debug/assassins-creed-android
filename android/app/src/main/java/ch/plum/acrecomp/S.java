package ch.plum.acrecomp;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;

import java.util.Locale;

/**
 * UI texts in the chosen language (res/values*: English, German, French, Italian, Spanish, Turkish).
 * Matches the game's AC_LANGUAGE names ("English", "German", "French", "Italian", "Spanish", "Turkish").
 */
final class S {
    private static Resources res;
    private static Locale locale = Locale.getDefault();

    private S() { }

    static String defaultLang() {
        switch (Resources.getSystem().getConfiguration().getLocales().get(0).getLanguage()) {
            case "de": return "German";
            case "fr": return "French";
            case "it": return "Italian";
            case "es": return "Spanish";
            case "tr": return "Turkish";
            default: return "English";
        }
    }

    private static Locale localeFor(String lang) {
        if ("German".equals(lang)) return Locale.GERMAN;
        if ("French".equals(lang)) return Locale.FRENCH;
        if ("Italian".equals(lang)) return Locale.ITALIAN;
        if ("Spanish".equals(lang)) return new Locale("es");
        if ("Turkish".equals(lang)) return new Locale("tr");
        return Locale.ENGLISH;
    }

    static void apply(Context c, String lang) {
        Locale l = localeFor(lang != null && !lang.isEmpty() ? lang : defaultLang());
        Configuration conf = new Configuration(c.getResources().getConfiguration());
        conf.setLocales(new LocaleList(l));
        res = c.createConfigurationContext(conf).getResources();
        locale = l;
    }

    static String t(int id) { return res.getString(id); }

    /** A string resource with format arguments, numbers formatted for the chosen language. */
    static String f(int id, Object... args) { return String.format(locale, res.getString(id), args); }

    /** The choices of a setting: a "|"-separated string resource. */
    static String[] list(int id) { return res.getString(id).split("\\|"); }
}
