package cn.watchcompanion.toolbox.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import java.util.Locale;

/** Persisted theme customization configuration ported from Trove's theme model. */
public final class ThemeConfig {
    public static final String KEY_APPEARANCE = "appearance";
    public static final String KEY_SOURCE = "theme.source";
    public static final String KEY_SEED = "theme.seed";
    public static final String KEY_PALETTE = "theme.palette";
    public static final String KEY_SPEC = "theme.spec";
    public static final String KEY_AMOLED = "theme.amoled";

    public static final int DEFAULT_SEED_COLOR = 0xFF7A5616;

    public static final int[] SEED_PRESETS = {
            0xFF7A5616, // Warm Bronze
            0xFF5B7CFF, // Trove Cobalt
            0xFF1E6B4F, // Emerald Forest
            0xFF265D8C, // Ocean Slate
            0xFF8C3B5B, // Burgundy Rose
            0xFF6B4EA8, // Royal Violet
            0xFF007A78, // Deep Teal
            0xFFC25E28, // Terracotta Amber
            0xFFB33A3A, // Crimson
            0xFF475569  // Graphite Blue
    };

    public enum ColorMode {
        SYSTEM("system"),
        LIGHT("light"),
        DARK("dark");

        public final String key;
        ColorMode(String key) { this.key = key; }

        public static ColorMode fromKey(String key) {
            if (LIGHT.key.equals(key)) return LIGHT;
            if (DARK.key.equals(key)) return DARK;
            return SYSTEM;
        }
    }

    public enum ColorSource {
        DEFAULT("default"),
        MONET("monet"),
        CUSTOM("custom");

        public final String key;
        ColorSource(String key) { this.key = key; }

        public static ColorSource fromKey(String key) {
            if (MONET.key.equals(key)) return MONET;
            if (CUSTOM.key.equals(key)) return CUSTOM;
            return DEFAULT;
        }
    }

    public enum PaletteStyle {
        TONAL_SPOT("tonal_spot", "色调点 (Tonal Spot)", true),
        NEUTRAL("spritz", "中性 (Neutral)", true),
        VIBRANT("vibrant", "鲜明 (Vibrant)", true),
        EXPRESSIVE("expressive", "表现力 (Expressive)", true),
        RAINBOW("rainbow", "彩虹 (Rainbow)", false),
        FRUIT_SALAD("fruit_salad", "水果沙拉 (Fruit Salad)", false),
        MONOCHROME("monochrome", "单色 (Monochrome)", false),
        FIDELITY("fidelity", "忠实 (Fidelity)", false),
        CONTENT("content", "内容 (Content)", false);

        public final String key;
        public final String labelZh;
        public final boolean supportsSpec2025;

        PaletteStyle(String key, String labelZh, boolean supportsSpec2025) {
            this.key = key;
            this.labelZh = labelZh;
            this.supportsSpec2025 = supportsSpec2025;
        }

        public static PaletteStyle fromKey(String key) {
            if (key != null) {
                for (PaletteStyle style : values()) {
                    if (style.key.equals(key)) return style;
                }
            }
            return TONAL_SPOT;
        }
    }

    public enum ColorSpec {
        SPEC_2021("spec_2021", "2021 规范"),
        SPEC_2025("spec_2025", "2025 规范");

        public final String key;
        public final String labelZh;
        ColorSpec(String key, String labelZh) {
            this.key = key;
            this.labelZh = labelZh;
        }

        public static ColorSpec fromKey(String key) {
            return SPEC_2025.key.equals(key) ? SPEC_2025 : SPEC_2021;
        }
    }

    public final ColorMode mode;
    public final ColorSource source;
    public final int seedColor;
    public final PaletteStyle paletteStyle;
    public final ColorSpec colorSpec;
    public final boolean amoledDark;

    public ThemeConfig(ColorMode mode, ColorSource source, int seedColor,
                       PaletteStyle paletteStyle, ColorSpec colorSpec, boolean amoledDark) {
        this.mode = mode == null ? ColorMode.SYSTEM : mode;
        this.source = source == null ? ColorSource.DEFAULT : source;
        this.seedColor = seedColor | 0xFF000000;
        this.paletteStyle = paletteStyle == null ? PaletteStyle.TONAL_SPOT : paletteStyle;
        this.colorSpec = colorSpec == null ? ColorSpec.SPEC_2021 : colorSpec;
        this.amoledDark = amoledDark;
    }

    public static ThemeConfig load(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE);
        return new ThemeConfig(
                ColorMode.fromKey(prefs.getString(KEY_APPEARANCE, ColorMode.SYSTEM.key)),
                ColorSource.fromKey(prefs.getString(KEY_SOURCE, ColorSource.DEFAULT.key)),
                prefs.getInt(KEY_SEED, DEFAULT_SEED_COLOR),
                PaletteStyle.fromKey(prefs.getString(KEY_PALETTE, PaletteStyle.TONAL_SPOT.key)),
                ColorSpec.fromKey(prefs.getString(KEY_SPEC, ColorSpec.SPEC_2021.key)),
                prefs.getBoolean(KEY_AMOLED, false)
        );
    }

    public void save(Context context) {
        context.getSharedPreferences("watch", Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_APPEARANCE, mode.key)
                .putString(KEY_SOURCE, source.key)
                .putInt(KEY_SEED, seedColor)
                .putString(KEY_PALETTE, paletteStyle.key)
                .putString(KEY_SPEC, colorSpec.key)
                .putBoolean(KEY_AMOLED, amoledDark)
                .apply();
    }

    public ThemeConfig withMode(ColorMode next) {
        return new ThemeConfig(next, source, seedColor, paletteStyle, colorSpec, amoledDark);
    }

    public ThemeConfig withSource(ColorSource next) {
        return new ThemeConfig(mode, next, seedColor, paletteStyle, colorSpec, amoledDark);
    }

    public ThemeConfig withSeedColor(int next) {
        return new ThemeConfig(mode, source, next, paletteStyle, colorSpec, amoledDark);
    }

    public ThemeConfig withPaletteStyle(PaletteStyle next) {
        return new ThemeConfig(mode, source, seedColor, next, colorSpec, amoledDark);
    }

    public ThemeConfig withColorSpec(ColorSpec next) {
        return new ThemeConfig(mode, source, seedColor, paletteStyle, next, amoledDark);
    }

    public ThemeConfig withAmoledDark(boolean next) {
        return new ThemeConfig(mode, source, seedColor, paletteStyle, colorSpec, next);
    }

    public static String formatHex(int color) {
        return String.format(Locale.ROOT, "#%06X", color & 0x00FFFFFF);
    }

    public static Integer parseHex(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        if (trimmed.startsWith("#")) trimmed = trimmed.substring(1);
        if (!trimmed.matches("[0-9a-fA-F]{6}")) return null;
        return Color.parseColor("#" + trimmed);
    }
}
