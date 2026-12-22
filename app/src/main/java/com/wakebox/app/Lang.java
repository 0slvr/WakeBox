package com.wakebox.app;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;

import java.util.Locale;

/** In-app language choice (English by default). Add a language by adding a values-xx/strings.xml and a line here. */
public class Lang {
    public static final String[] CODES = new String[]{"en", "ar", "tr", "fa"};
    public static final String[] NAMES = new String[]{"English", "العربية", "Türkçe", "فارسی"};

    public static String code(Context c) {
        return c.getSharedPreferences("wakebox", Context.MODE_PRIVATE).getString("lang", "en").replace("ar-IQ", "ar"); // removed Iraqi option
    }

    public static void set(Context c, String code) {
        c.getSharedPreferences("wakebox", Context.MODE_PRIVATE).edit().putString("lang", code).commit();
    }

    public static int index(Context c) {
        String cur = code(c);
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(cur)) return i;
        return 0;
    }

    /** Wrap a context so its resources use the chosen language. */
    public static Context wrap(Context base) {
        String[] part = code(base).split("-");
        Locale loc = part.length > 1 ? new Locale(part[0], part[1]) : new Locale(part[0]);
        Locale.setDefault(loc);
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        if (Build.VERSION.SDK_INT >= 17) {
            cfg.setLocale(loc);
            return base.createConfigurationContext(cfg);
        }
        cfg.locale = loc;
        base.getResources().updateConfiguration(cfg, base.getResources().getDisplayMetrics());
        return base;
    }

    /** Get a translated string from anywhere (services, background threads). */
    public static String str(Context c, int id, Object... args) {
        Context w = wrap(c.getApplicationContext());
        return args.length == 0 ? w.getString(id) : w.getString(id, args);
    }
}
