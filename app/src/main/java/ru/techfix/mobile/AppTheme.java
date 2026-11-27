package ru.techfix.mobile;

import android.content.Context;
import androidx.appcompat.app.AppCompatDelegate;

/** Режим оформления приложения, общий для всех экранов. */
public enum AppTheme {
    SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, R.string.theme_system),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO, R.string.theme_light),
    DARK(AppCompatDelegate.MODE_NIGHT_YES, R.string.theme_dark);

    private static final String PREFERENCES = "appearance";
    private static final String KEY = "night_mode";
    private final int mode;
    public final int label;

    /** Связывает режим AppCompat с видимым названием. */
    AppTheme(int mode, int label) {
        this.mode = mode;
        this.label = label;
    }

    /** Возвращает сохранённый выбор или системный режим при первом запуске. */
    public static AppTheme current(Context context) {
        int saved = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .getInt(KEY, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        for (AppTheme theme : values()) {
            if (theme.mode == saved) return theme;
        }
        return SYSTEM;
    }

    /** Сохраняет выбор и сразу применяет его к открытым экранам. */
    public void select(Context context) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .edit().putInt(KEY, mode).apply();
        apply();
    }

    /** Включает оформление Material DayNight через AppCompat. */
    public void apply() {
        AppCompatDelegate.setDefaultNightMode(mode);
    }
}
