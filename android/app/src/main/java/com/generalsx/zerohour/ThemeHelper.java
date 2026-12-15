package com.generalsx.zerohour;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.view.Window;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * GeneralsX @feature Android port 18/10/2026 The launcher's appearance (Interface -> Appearance):
 * the standard dark look by default, or the "navy" (navy and gold) or "day" (light) palette of the
 * GeneralsX fork by realkot (used with permission), or "system", which follows the phone: day
 * when it is light, standard when it is dark. Launcher only; the game is never affected.
 *
 * A palette is a set of colours named like the standard ones with a gzh_navy_ / gzh_day_ prefix
 * (colors_palettes.xml): UiKit.color() maps a standard colour to the chosen palette, and apply()
 * sets the matching Material theme, so screens keep naming the standard colours.
 */
public final class ThemeHelper {
    static final int STANDARD = 0;
    static final int NAVY = 1;
    static final int DAY = 2;
    static final int SYSTEM = 3;
    private static final String PREF_MODE = "launcher_theme_mode";
    static final int BLUE = 0;
    static final int PURPLE = 1;
    static final int CYAN = 2;
    static final int GREEN = 3;
    static final int ORANGE = 4;
    static final int RED = 5;
    static final int GOLD = 6;

private static final String PREF_COLOR = "launcher_theme_color";
    private static final android.util.SparseIntArray sNavy = new android.util.SparseIntArray();
    private static final android.util.SparseIntArray sDay = new android.util.SparseIntArray();
    private ThemeHelper() {}

    static int getMode(Context context) {
        int stored = context.getSharedPreferences(LocaleHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(PREF_MODE, STANDARD);
        return stored >= STANDARD && stored <= SYSTEM ? stored : STANDARD;
    }

    static void setMode(Context context, int mode) {
        if (mode < STANDARD || mode > SYSTEM) {
            throw new IllegalArgumentException("Unsupported launcher theme");
        }
        context.getSharedPreferences(LocaleHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(PREF_MODE, mode).apply();
    }
    
    static int getColor(Context context) {
        int color = context.getSharedPreferences(
            LocaleHelper.PREFS_NAME, Context.MODE_PRIVATE
        ).getInt(PREF_COLOR, PURPLE);

        return color >= BLUE && color <= GOLD ? color : PURPLE;
    }
   
    static void setColor(Context context, int color) {
        if (color < BLUE || color > GOLD) {
            throw new IllegalArgumentException("Unsupported theme color");
        }

        context.getSharedPreferences(
            LocaleHelper.PREFS_NAME, Context.MODE_PRIVATE
        ).edit().putInt(PREF_COLOR, color).apply();
    }

    /** The palette in use: STANDARD, NAVY or DAY (SYSTEM resolved against the phone). */
    static int palette(Context context) {
        int mode = getMode(context);
        if (mode != SYSTEM) {
            return mode;
        }
        int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_NO ? DAY : STANDARD;
    }

    /** The colour resource to use for a standard gzh_* colour under the chosen palette. */
    static int mapColor(Context context, int colorRes) {
        int selectedColor = getColor(context);
        String colorName = context.getResources().getResourceEntryName(colorRes);

        String colorPrefix;
        switch (selectedColor) {
            case BLUE: colorPrefix = "gzh_blue_"; break;
            case PURPLE: colorPrefix = "gzh_purple_"; break;
            case CYAN: colorPrefix = "gzh_cyan_"; break;
            case GREEN: colorPrefix = "gzh_green_"; break;
            case ORANGE: colorPrefix = "gzh_orange_"; break;
            case RED: colorPrefix = "gzh_red_"; break;
            case GOLD: colorPrefix = "gzh_gold_"; break;
            default: colorPrefix = "gzh_purple_"; break;
        }

        String accentRole = null;

        switch (colorName) {
            case "gzh_primary":
            case "gzh_accent":
                accentRole = "primary";       
                break;
            case "gzh_on_primary":
                accentRole = "on_primary";
                break;
            case "gzh_primary_container":
                accentRole = "primary_container";
                break;
            case "gzh_on_primary_container":
                accentRole = "on_primary_container";
                break;
            case "gzh_ripple_primary":
                accentRole = "ripple_primary";
                break;
        }

        if (accentRole != null) {
            int accentId = context.getResources().getIdentifier(
                colorPrefix + accentRole,
                "color",
                context.getPackageName()
            ); 

            if (accentId != 0) {
                return accentId;
            }
        }

        int palette = palette(context);

        if (palette == STANDARD) {
            return colorRes;
        }

        String prefix = palette == NAVY ? "gzh_navy_" : "gzh_day_";
 
        if (colorName.startsWith("gzh_")) {
            int mapped = context.getResources().getIdentifier(
                prefix + colorName.substring(4),
                "color",
                context.getPackageName()
            );

            if (mapped != 0) {
                return mapped;
            }
        }

        return colorRes;
    }

public static void apply(Activity activity) {
int palette = palette(activity);

    activity.setTheme(palette == NAVY ? R.style.Theme_GeneralsZHSettingsNavy
        : palette == DAY ? R.style.Theme_GeneralsZHSettingsLight
        : R.style.Theme_GeneralsZHSettings);

    int accentStyle;

    switch (getColor(activity)) {
        case BLUE:
            accentStyle = R.style.ThemeOverlay_GeneralsZH_AccentBlue;
            break;
        case PURPLE:
            accentStyle = R.style.ThemeOverlay_GeneralsZH_AccentPurple;
            break;
        case CYAN:
            accentStyle = R.style.ThemeOverlay_GeneralsZH_AccentCyan;
            break;
        case GREEN:
            accentStyle = R.style.ThemeOverlay_GeneralsZH_AccentGreen;
            break;
        case ORANGE:
            accentStyle = R.style.ThemeOverlay_GeneralsZH_AccentOrange;
            break;
        case RED:
            accentStyle = R.style.ThemeOverlay_GeneralsZH_AccentRed;
            break;
        case GOLD:
            accentStyle = R.style.ThemeOverlay_GeneralsZH_AccentGold;
            break;
        default:
            accentStyle = R.style.ThemeOverlay_GeneralsZH_AccentPurple;
            break;
    }

    activity.getTheme().applyStyle(accentStyle, true);
}

    public static void applyBars(Activity activity) {
        Window window = activity.getWindow();
        WindowInsetsControllerCompat controller =
            WindowCompat.getInsetsController(window, window.getDecorView());
        boolean light = palette(activity) == DAY;
        controller.setAppearanceLightStatusBars(light);
        controller.setAppearanceLightNavigationBars(light);
    }
}
