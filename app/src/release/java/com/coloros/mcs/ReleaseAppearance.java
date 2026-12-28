package com.coloros.mcs;

import android.content.Context;
import android.content.res.Configuration;

/** Console-only appearance preference; it never changes push-service configuration. */
final class ReleaseAppearance {
    private static final String SETTINGS = "release_appearance";
    private static final String KEY_MODE = "mode";

    enum Mode {
        SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色");

        final String label;
        Mode(String label) { this.label = label; }
    }

    enum Style {
        CLASSIC("经典 OPush"), COUI("COUI");
        final String label;
        Style(String label) { this.label = label; }
    }

    // Separate key: changing component style must never overwrite theme mode or wallpaper.
    static Style style(Context context) {
        String value = context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
                .getString("ui_style", Style.CLASSIC.name());
        return Style.COUI.name().equals(value) ? Style.COUI : Style.CLASSIC;
    }

    static void setStyle(Context context, Style style) {
        if (!context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit()
                .putString("ui_style", java.util.Objects.requireNonNull(style).name()).commit())
            throw new IllegalStateException("Unable to persist UI style");
    }

    private ReleaseAppearance() {}

    static Mode get(Context context) {
        return Mode.valueOf(context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
                .getString(KEY_MODE, Mode.SYSTEM.name()));
    }

    static void set(Context context, Mode mode) {
        if (!context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit()
                .putString(KEY_MODE, java.util.Objects.requireNonNull(mode).name()).commit())
            throw new IllegalStateException("Unable to persist appearance preference");
    }

    static Context apply(Context base) {
        Mode mode = get(base);
        if (mode == Mode.SYSTEM) return base;
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (mode == Mode.DARK ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return base.createConfigurationContext(config);
    }
}
