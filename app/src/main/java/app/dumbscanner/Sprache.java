package app.dumbscanner;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;

import java.util.Locale;

/** Sprache der App: folgt dem Telefon, lässt sich aber in der Übersicht auf Deutsch oder Englisch festlegen. */
final class Sprache {
    private Sprache() {}

    /** In attachBaseContext jeder Activity aufrufen. */
    static Context anwenden(Context basis) {
        String s = basis.getSharedPreferences("app", Context.MODE_PRIVATE).getString("sprache", "");
        if (s.isEmpty()) return basis;
        Configuration c = new Configuration(basis.getResources().getConfiguration());
        c.setLocale(new Locale(s));
        return basis.createConfigurationContext(c);
    }

    /** "de" oder "en": was gerade angezeigt wird. */
    static String jetzt(Context c) {
        return "de".equals(c.getResources().getConfiguration().getLocales().get(0).getLanguage()) ? "de" : "en";
    }

    static void wechseln(Activity a) {
        String neu = "de".equals(jetzt(a)) ? "en" : "de";
        a.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("sprache", neu).apply();
        a.recreate();
    }
}
