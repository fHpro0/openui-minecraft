package dev.oui.paper;

import java.awt.Color;

/**
 * The map color palette of the running server (about 60 base colors in four shades) and a
 * nearest-color lookup for any RGB value. Map pixels can only be these colors, so the screen
 * theme is picked from them and everything else snaps to the closest one.
 */
final class Palette {

    private static int[] rgb;
    private static byte[] lookup;

    private Palette() {}

    @SuppressWarnings({"deprecation", "removal"})
    private static synchronized void init() {
        if (lookup != null) return;
        int[] colors = new int[256];
        int n = 0;
        for (int i = 4; i < 256; i++) {
            try {
                Color c = org.bukkit.map.MapPalette.getColor((byte) i);
                if (c.getAlpha() < 255) break;
                colors[i] = c.getRGB() & 0xFFFFFF;
                n = i + 1;
            } catch (RuntimeException e) {
                break;
            }
        }
        int[] pal = java.util.Arrays.copyOf(colors, n);
        // 15-bit table: every 5-5-5 RGB value maps to its closest palette entry ("redmean" distance).
        byte[] table = new byte[1 << 15];
        for (int key = 0; key < table.length; key++) {
            int r = (key >> 10 & 31) * 255 / 31, g = (key >> 5 & 31) * 255 / 31, b = (key & 31) * 255 / 31;
            table[key] = (byte) nearest(pal, r, g, b);
        }
        rgb = pal;
        lookup = table;
    }

    private static int nearest(int[] pal, int r, int g, int b) {
        int best = 4;
        long bestD = Long.MAX_VALUE;
        for (int i = 4; i < pal.length; i++) {
            int c = pal[i];
            int pr = c >> 16 & 0xFF, pg = c >> 8 & 0xFF, pb = c & 0xFF;
            int rm = (r + pr) / 2;
            int dr = r - pr, dg = g - pg, db = b - pb;
            long d = (long) (512 + rm) * dr * dr / 256 + 4L * dg * dg + (long) (767 - rm) * db * db / 256;
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }

    /** Map color index for an RGB value. */
    static byte match(int rgbValue) {
        if (lookup == null) init();
        return lookup[(rgbValue >> 9 & 0x7C00) | (rgbValue >> 6 & 0x3E0) | (rgbValue >> 3 & 0x1F)];
    }

    /** The RGB value a map color index shows as. */
    static int color(byte index) {
        if (lookup == null) init();
        int i = index & 0xFF;
        return i < rgb.length ? rgb[i] : 0;
    }

    private static final int[] BAYER = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};
    private static byte[] second, mix;

    /**
     * Map color index for a pixel, with ordered dithering: a color the palette lacks becomes a
     * fine pattern of its two closest map colors (colors close to one map color stay solid, so
     * text stays crisp).
     */
    static byte dither(int rgbValue, int x, int y) {
        if (lookup == null) init();
        if (second == null) initDither();
        int key = (rgbValue >> 9 & 0x7C00) | (rgbValue >> 6 & 0x3E0) | (rgbValue >> 3 & 0x1F);
        int m = mix[key];
        return m > 0 && BAYER[(y & 3) * 4 + (x & 3)] < m ? second[key] : lookup[key];
    }

    private static synchronized void initDither() {
        if (second != null) return;
        byte[] sec = new byte[1 << 15], mx = new byte[1 << 15];
        for (int key = 0; key < sec.length; key++) {
            int r = (key >> 10 & 31) * 255 / 31, g = (key >> 5 & 31) * 255 / 31, b = (key & 31) * 255 / 31;
            int a = lookup[key] & 0xFF, pa = rgb[a];
            int ar = pa >> 16 & 255, ag = pa >> 8 & 255, ab = pa & 255;
            int er = r - ar, eg = g - ag, eb = b - ab;
            if (er * er + eg * eg + eb * eb < 14 * 14) continue;
            // The second color: the closest one to the color pushed past the first.
            int bi = nearest(rgb, clamp(r + er), clamp(g + eg), clamp(b + eb));
            if (bi == a) continue;
            int pb = rgb[bi];
            int dr = (pb >> 16 & 255) - ar, dg = (pb >> 8 & 255) - ag, db = (pb & 255) - ab;
            double len = dr * dr + dg * dg + db * db;
            double t = len == 0 ? 0 : (er * dr + eg * dg + eb * db) / len;
            int level = (int) Math.round(Math.max(0, Math.min(0.5, t)) * 16);
            if (level == 0) continue;
            sec[key] = (byte) bi;
            mx[key] = (byte) level;
        }
        mix = mx;
        second = sec;
    }

    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }

    /** An RGB value snapped to the palette, for picking theme colors that survive exactly. */
    static int snap(int rgbValue) {
        return color(match(rgbValue));
    }
}
