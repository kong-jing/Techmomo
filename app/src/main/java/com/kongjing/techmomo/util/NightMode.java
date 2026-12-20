package com.kongjing.techmomo.util;

import android.content.Context;
import androidx.appcompat.app.AppCompatDelegate;

/**
 * 日/夜模式偏好:跟随系统(默认)、日间、夜间,存 SharedPreferences。
 * 页头按钮切换日/夜,长按可恢复跟随系统;切换由 AppCompatDelegate 自动重建界面。
 */
public final class NightMode {

    private static final String PREFS = "ui";
    private static final String KEY = "night_mode";

    public static final String SYSTEM = "system";
    public static final String LIGHT = "light";
    public static final String DARK = "dark";

    private NightMode() {
    }

    public static String get(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, SYSTEM);
    }

    public static void set(Context ctx, String value) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, value).apply();
    }

    /** 在 Activity onCreate 最前面调用,保证按偏好渲染。 */
    public static void apply(Context ctx) {
        String v = get(ctx);
        if (DARK.equals(v)) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        } else if (LIGHT.equals(v)) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        } else {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        }
    }
}
