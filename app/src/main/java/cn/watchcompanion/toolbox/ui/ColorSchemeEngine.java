package cn.watchcompanion.toolbox.ui;

import android.content.Context;
import android.graphics.Color;
import android.os.Build;

/**
 * Pure-Java Material tonal scheme engine supporting AMOLED pure black, custom seed colors,
 * 9 Material palette styles, and 2021 / 2025 Material color specifications.
 */
public final class ColorSchemeEngine {
    public static final class Palette {
        public final int bgCanvas;
        public final int bgSurface;
        public final int bgElevated;
        public final int bgSubtle;
        public final int bgHero;
        public final int borderHairline;
        public final int borderStrong;
        public final int borderHero;
        public final int textPrimary;
        public final int textSecondary;
        public final int textTertiary;
        public final int accent;
        public final int accentSoft;
        public final int onAccent;
        public final int ripple;
        public final int rippleOnAccent;

        Palette(int bgCanvas, int bgSurface, int bgElevated, int bgSubtle, int bgHero,
                int borderHairline, int borderStrong, int borderHero,
                int textPrimary, int textSecondary, int textTertiary,
                int accent, int accentSoft, int onAccent, int ripple, int rippleOnAccent) {
            this.bgCanvas = bgCanvas;
            this.bgSurface = bgSurface;
            this.bgElevated = bgElevated;
            this.bgSubtle = bgSubtle;
            this.bgHero = bgHero;
            this.borderHairline = borderHairline;
            this.borderStrong = borderStrong;
            this.borderHero = borderHero;
            this.textPrimary = textPrimary;
            this.textSecondary = textSecondary;
            this.textTertiary = textTertiary;
            this.accent = accent;
            this.accentSoft = accentSoft;
            this.onAccent = onAccent;
            this.ripple = ripple;
            this.rippleOnAccent = rippleOnAccent;
        }
    }

    private ColorSchemeEngine() {}

    public static int resolveEffectiveSeed(Context context, ThemeConfig config) {
        if (config.source == ThemeConfig.ColorSource.MONET && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                return context.getColor(android.R.color.system_accent1_500);
            } catch (RuntimeException ignored) {
                // Fall back to configured seed color on devices without system dynamic palette.
            }
        }
        return config.seedColor;
    }

    public static Palette resolve(Context context, ThemeConfig config, boolean dark) {
        if (config.source == ThemeConfig.ColorSource.DEFAULT) {
            return defaultSignature(dark, config.amoledDark);
        }
        int seed = resolveEffectiveSeed(context, config);
        return generate(seed, dark, config.amoledDark, config.paletteStyle, config.colorSpec);
    }

    private static Palette defaultSignature(boolean dark, boolean amoledDark) {
        if (!dark) {
            return new Palette(
                    0xFFF5F4F0, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFEFECE6, 0xFFFBF8F1,
                    0xFFE7E3DC, 0xFFD6CFC3, 0xFFE5D8BF,
                    0xFF14181F, 0xFF596370, 0xFF848E9B,
                    0xFF7A5616, 0xFFF3EAD8, 0xFFFFFFFF,
                    0x167A5616, 0x28FFFFFF
            );
        }
        if (amoledDark) {
            return new Palette(
                    0xFF000000, 0xFF0A0C10, 0xFF12151C, 0xFF161A23, 0xFF0E1015,
                    0xFF222733, 0xFF343D4F, 0xFF4A3E2A,
                    0xFFF3F6FA, 0xFFA2ADBC, 0xFF737E8E,
                    0xFFDEB462, 0xFF2B2418, 0xFF1A1409,
                    0x26DEB462, 0x221A1409
            );
        }
        return new Palette(
                0xFF0B0E14, 0xFF141923, 0xFF1A212E, 0xFF1E2634, 0xFF171D26,
                0xFF252E3D, 0xFF364255, 0xFF473D2B,
                0xFFEEF2F7, 0xFF9BA6B5, 0xFF6D7888,
                0xFFDEB462, 0xFF2E271B, 0xFF1A1409,
                0x26DEB462, 0x221A1409
        );
    }

    public static Palette generate(int seedColor, boolean dark, boolean amoledDark,
                                   ThemeConfig.PaletteStyle style, ThemeConfig.ColorSpec spec) {
        float[] hsl = new float[3];
        rgbToHsl(seedColor, hsl);
        float baseHue = hsl[0];
        float baseSat = hsl[1];
        float baseLight = hsl[2];

        boolean spec2025 = spec == ThemeConfig.ColorSpec.SPEC_2025 && style.supportsSpec2025;

        float accentHue = baseHue;
        float neutralHue = baseHue;
        float accentSat;
        float neutralSat;
        float heroHue = baseHue;
        float heroSat;

        switch (style) {
            case NEUTRAL:
                accentSat = clamp(baseSat * (spec2025 ? 0.34f : 0.28f), 0.14f, spec2025 ? 0.42f : 0.34f);
                neutralSat = spec2025 ? 0.04f : 0.03f;
                heroSat = spec2025 ? 0.10f : 0.07f;
                break;
            case VIBRANT:
                accentSat = clamp(Math.max(baseSat, 0.72f), 0.72f, spec2025 ? 0.96f : 0.90f);
                neutralHue = wrapHue(baseHue + 18f);
                neutralSat = spec2025 ? 0.11f : 0.08f;
                heroHue = wrapHue(baseHue + (spec2025 ? 12f : 6f));
                heroSat = spec2025 ? 0.24f : 0.18f;
                break;
            case EXPRESSIVE:
                accentHue = wrapHue(baseHue + (spec2025 ? 140f : 240f));
                accentSat = clamp(Math.max(baseSat, 0.62f), 0.60f, spec2025 ? 0.90f : 0.82f);
                neutralHue = wrapHue(baseHue + (spec2025 ? 25f : 15f));
                neutralSat = spec2025 ? 0.14f : 0.10f;
                heroHue = wrapHue(baseHue + 45f);
                heroSat = spec2025 ? 0.26f : 0.20f;
                break;
            case RAINBOW:
                accentSat = clamp(Math.max(baseSat, 0.70f), 0.68f, 0.88f);
                neutralSat = 0.02f;
                heroHue = wrapHue(baseHue + 60f);
                heroSat = 0.22f;
                break;
            case FRUIT_SALAD:
                accentHue = wrapHue(baseHue - 50f);
                accentSat = clamp(Math.max(baseSat, 0.68f), 0.66f, 0.88f);
                neutralHue = wrapHue(baseHue + 12f);
                neutralSat = 0.12f;
                heroHue = wrapHue(baseHue + 35f);
                heroSat = 0.25f;
                break;
            case MONOCHROME:
                accentSat = 0.0f;
                neutralSat = 0.0f;
                heroSat = 0.0f;
                break;
            case FIDELITY:
                accentSat = clamp(baseSat, 0.05f, 0.96f);
                neutralSat = clamp(baseSat * 0.14f, 0.02f, 0.14f);
                heroSat = clamp(baseSat * 0.26f, 0.04f, 0.26f);
                break;
            case CONTENT:
                accentSat = clamp(baseSat * 0.90f, 0.08f, 0.88f);
                neutralSat = clamp(baseSat * 0.16f, 0.03f, 0.16f);
                heroSat = clamp(baseSat * 0.24f, 0.06f, 0.24f);
                break;
            case TONAL_SPOT:
            default:
                accentSat = clamp(Math.max(baseSat * 0.88f, 0.48f), 0.48f, spec2025 ? 0.86f : 0.76f);
                neutralSat = spec2025 ? 0.09f : 0.06f;
                heroSat = spec2025 ? 0.20f : 0.14f;
                break;
        }

        if (!dark) {
            float accentL = style == ThemeConfig.PaletteStyle.FIDELITY
                    ? clamp(baseLight, 0.24f, 0.42f)
                    : (spec2025 ? 0.36f : 0.39f);
            if (style == ThemeConfig.PaletteStyle.MONOCHROME) accentL = 0.15f;
            int accent = hslToRgb(accentHue, accentSat, accentL);
            int accentSoft = hslToRgb(accentHue, Math.min(accentSat * 0.82f, 0.65f), spec2025 ? 0.90f : 0.92f);
            int onAccent = luminance(accent) > 0.48 ? 0xFF14181F : 0xFFFFFFFF;

            int bgCanvas = hslToRgb(neutralHue, neutralSat, spec2025 ? 0.965f : 0.955f);
            int bgSurface = 0xFFFFFFFF;
            int bgElevated = 0xFFFFFFFF;
            int bgSubtle = hslToRgb(neutralHue, neutralSat * 1.25f, spec2025 ? 0.925f : 0.935f);
            int bgHero = hslToRgb(heroHue, heroSat, spec2025 ? 0.962f : 0.972f);

            int borderHairline = hslToRgb(neutralHue, neutralSat * 1.15f, spec2025 ? 0.875f : 0.89f);
            int borderStrong = hslToRgb(neutralHue, neutralSat * 1.2f, 0.78f);
            int borderHero = hslToRgb(heroHue, Math.min(heroSat * 1.35f, 0.42f), spec2025 ? 0.82f : 0.85f);

            int textPrimary = hslToRgb(neutralHue, Math.min(neutralSat, 0.08f), 0.11f);
            int textSecondary = hslToRgb(neutralHue, Math.min(neutralSat * 1.1f, 0.10f), 0.38f);
            int textTertiary = hslToRgb(neutralHue, Math.min(neutralSat * 1.1f, 0.10f), 0.54f);

            return new Palette(
                    bgCanvas, bgSurface, bgElevated, bgSubtle, bgHero,
                    borderHairline, borderStrong, borderHero,
                    textPrimary, textSecondary, textTertiary,
                    accent, accentSoft, onAccent,
                    withAlpha(accent, 0x18), withAlpha(onAccent, 0x28)
            );
        }

        float accentL = style == ThemeConfig.PaletteStyle.MONOCHROME
                ? 0.90f
                : (spec2025 ? 0.75f : 0.71f);
        float darkAccentSat = style == ThemeConfig.PaletteStyle.MONOCHROME ? 0.0f : clamp(accentSat * 0.92f, 0.14f, 0.92f);
        int accent = hslToRgb(accentHue, darkAccentSat, accentL);
        int accentSoft = hslToRgb(accentHue, Math.min(darkAccentSat * 0.55f, 0.45f), amoledDark ? 0.13f : (spec2025 ? 0.19f : 0.16f));
        int onAccent = luminance(accent) > 0.36 ? hslToRgb(accentHue, Math.min(darkAccentSat * 0.45f, 0.32f), 0.11f) : 0xFFFFFFFF;

        int bgCanvas = amoledDark ? 0xFF000000 : hslToRgb(neutralHue, neutralSat * 1.1f, spec2025 ? 0.065f : 0.072f);
        int bgSurface = amoledDark ? 0xFF0A0C10 : hslToRgb(neutralHue, neutralSat * 1.2f, spec2025 ? 0.115f : 0.108f);
        int bgElevated = amoledDark ? 0xFF12151C : hslToRgb(neutralHue, neutralSat * 1.25f, spec2025 ? 0.155f : 0.142f);
        int bgSubtle = amoledDark ? 0xFF161A22 : hslToRgb(neutralHue, neutralSat * 1.3f, spec2025 ? 0.175f : 0.162f);
        int bgHero = amoledDark
                ? hslToRgb(heroHue, Math.min(heroSat * 0.5f, 0.16f), 0.065f)
                : hslToRgb(heroHue, Math.min(heroSat * 0.75f, 0.24f), spec2025 ? 0.135f : 0.122f);

        int borderHairline = amoledDark ? 0xFF202530 : hslToRgb(neutralHue, neutralSat * 1.2f, 0.20f);
        int borderStrong = amoledDark ? 0xFF333B4C : hslToRgb(neutralHue, neutralSat * 1.2f, 0.28f);
        int borderHero = hslToRgb(heroHue, Math.min(heroSat * 1.15f, 0.38f), amoledDark ? 0.24f : (spec2025 ? 0.30f : 0.26f));

        int textPrimary = hslToRgb(neutralHue, Math.min(neutralSat, 0.08f), 0.94f);
        int textSecondary = hslToRgb(neutralHue, Math.min(neutralSat * 1.1f, 0.10f), 0.67f);
        int textTertiary = hslToRgb(neutralHue, Math.min(neutralSat * 1.1f, 0.10f), 0.49f);

        return new Palette(
                bgCanvas, bgSurface, bgElevated, bgSubtle, bgHero,
                borderHairline, borderStrong, borderHero,
                textPrimary, textSecondary, textTertiary,
                accent, accentSoft, onAccent,
                withAlpha(accent, 0x26), withAlpha(onAccent, 0x22)
        );
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static float wrapHue(float hue) {
        float wrapped = hue % 360f;
        return wrapped < 0f ? wrapped + 360f : wrapped;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double luminance(int color) {
        double r = Color.red(color) / 255.0;
        double g = Color.green(color) / 255.0;
        double b = Color.blue(color) / 255.0;
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static void rgbToHsl(int color, float[] out) {
        float r = Color.red(color) / 255f;
        float g = Color.green(color) / 255f;
        float b = Color.blue(color) / 255f;
        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float delta = max - min;
        float l = (max + min) / 2f;
        float h;
        float s;
        if (delta == 0f) {
            h = 0f;
            s = 0f;
        } else {
            s = delta / (1f - Math.abs(2f * l - 1f));
            if (max == r) h = 60f * (((g - b) / delta) % 6f);
            else if (max == g) h = 60f * (((b - r) / delta) + 2f);
            else h = 60f * (((r - g) / delta) + 4f);
        }
        out[0] = wrapHue(h);
        out[1] = clamp(s, 0f, 1f);
        out[2] = clamp(l, 0f, 1f);
    }

    private static int hslToRgb(float h, float s, float l) {
        float c = (1f - Math.abs(2f * l - 1f)) * s;
        float x = c * (1f - Math.abs(((h / 60f) % 2f) - 1f));
        float m = l - c / 2f;
        float r, g, b;
        if (h < 60f) { r = c; g = x; b = 0f; }
        else if (h < 120f) { r = x; g = c; b = 0f; }
        else if (h < 180f) { r = 0f; g = c; b = x; }
        else if (h < 240f) { r = 0f; g = x; b = c; }
        else if (h < 300f) { r = x; g = 0f; b = c; }
        else { r = c; g = 0f; b = x; }
        int ri = Math.round(clamp(r + m, 0f, 1f) * 255f);
        int gi = Math.round(clamp(g + m, 0f, 1f) * 255f);
        int bi = Math.round(clamp(b + m, 0f, 1f) * 255f);
        return Color.rgb(ri, gi, bi);
    }
}
