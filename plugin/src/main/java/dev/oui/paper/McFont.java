package dev.oui.paper;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

/**
 * The Minecraft font, drawn pixel by pixel: glyphs come from the client's bitmap font providers
 * (ascii, accented, nonlatin_european), with the game's own metrics, shadow and bold. Characters
 * the bitmaps lack, or every character when no client jar is available, fall back to a system font
 * rasterized without anti-aliasing so it still quantizes cleanly onto map colors.
 */
final class McFont {

    /** One glyph: opaque pixel mask (row-major), its size, how far it sits above the baseline, and its advance. */
    private record Glyph(boolean[] mask, int w, int h, int top, int advance) {}

    static final int LINE = 9;

    private final Map<Integer, Glyph> glyphs = new HashMap<>();
    private final Map<Integer, Glyph> fallback = new HashMap<>();
    private final Font awt = new Font(Font.SANS_SERIF, Font.PLAIN, 9);

    McFont(ClientAssets assets) {
        if (assets != null && assets.ready()) {
            load(assets, "font/default.json", 0);
        }
        glyphs.putIfAbsent((int) ' ', new Glyph(new boolean[0], 0, 0, 0, 4));
    }

    private void load(ClientAssets assets, String file, int depth) {
        JsonObject root = assets.json(file);
        if (root == null || depth > 3) return;
        for (JsonElement el : ClientAssets.array(root, "providers")) {
            JsonObject p = el.getAsJsonObject();
            String type = p.has("type") ? p.get("type").getAsString() : "";
            switch (type) {
                case "reference" -> load(assets, "font/" + path(p.get("id").getAsString()) + ".json", depth + 1);
                case "space" -> {
                    if (p.get("advances") instanceof JsonObject adv) {
                        for (var e : adv.entrySet()) {
                            int cp = e.getKey().codePointAt(0);
                            glyphs.putIfAbsent(cp, new Glyph(new boolean[0], 0, 0, 0, Math.round(e.getValue().getAsFloat())));
                        }
                    }
                }
                case "bitmap" -> bitmap(assets, p);
                default -> {}
            }
        }
    }

    private static String path(String id) {
        return id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
    }

    private void bitmap(ClientAssets assets, JsonObject p) {
        String file = path(p.get("file").getAsString());
        BufferedImage img = assets.texture(file.replaceAll("\\.png$", ""));
        if (img == null) return;
        var rows = ClientAssets.array(p, "chars");
        if (rows.isEmpty()) return;
        int ascent = p.get("ascent").getAsInt();
        int height = p.has("height") ? p.get("height").getAsInt() : 8;
        int cols = rows.get(0).getAsString().codePointCount(0, rows.get(0).getAsString().length());
        int gw = img.getWidth() / cols, gh = img.getHeight() / rows.size();
        // Glyphs taller than their nominal height are scaled down, e.g. 12-pixel accented letters drawn at height 12.
        double scale = (double) height / gh;
        for (int r = 0; r < rows.size(); r++) {
            int[] cps = rows.get(r).getAsString().codePoints().toArray();
            for (int c = 0; c < cps.length; c++) {
                int cp = cps[c];
                if (cp == 0 || glyphs.containsKey(cp)) continue;
                int right = -1;
                for (int x = gw - 1; x >= 0 && right < 0; x--) {
                    for (int y = 0; y < gh; y++) if ((img.getRGB(c * gw + x, r * gh + y) >>> 24) > 0) { right = x; break; }
                }
                int w = (int) Math.round((right + 1) * scale), h = (int) Math.round(gh * scale);
                boolean[] mask = new boolean[Math.max(0, w) * h];
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int sx = c * gw + (int) (x / scale), sy = r * gh + (int) (y / scale);
                        mask[y * w + x] = (img.getRGB(sx, sy) >>> 24) > 0;
                    }
                }
                glyphs.put(cp, new Glyph(mask, w, h, ascent, w + 1));
            }
        }
    }

    private Glyph glyph(int cp) {
        Glyph g = glyphs.get(cp);
        if (g != null) return g;
        return fallback.computeIfAbsent(cp, this::rasterize);
    }

    /** A system-font glyph, rendered without anti-aliasing at the Minecraft font's size. */
    private Glyph rasterize(int cp) {
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        g.setFont(awt);
        g.setColor(Color.WHITE);
        String s = new String(Character.toChars(cp));
        g.drawString(s, 0, 11);
        int adv = g.getFontMetrics().stringWidth(s);
        g.dispose();
        int right = -1;
        for (int x = 15; x >= 0 && right < 0; x--) for (int y = 0; y < 16; y++) if ((img.getRGB(x, y) >>> 24) > 0) { right = x; break; }
        int w = right + 1;
        boolean[] mask = new boolean[w * 12];
        for (int y = 0; y < 12; y++) for (int x = 0; x < w; x++) mask[y * w + x] = (img.getRGB(x, y + 1) >>> 24) > 0;
        return new Glyph(mask, w, 12, 10, Math.max(w + 1, adv));
    }

    /** Width in pixels of a string at the given scale. */
    int width(String s, int scale, boolean bold) {
        int w = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            w += glyph(cp).advance + (bold ? 1 : 0);
        }
        return Math.max(0, w - 1) * scale;
    }

    /**
     * Draws a string with its top-left at (x, y) (the line's top; letters fill 7 of the 9 line pixels).
     * Shadow is the game's: the same text in a quarter of the brightness, one pixel down-right.
     */
    int draw(BufferedImage img, String s, int x, int y, int rgb, int scale, boolean bold, boolean italic, int shadow) {
        if (shadow != -1) drawRun(img, s, x + scale, y + scale, shadow, scale, bold, italic);
        return drawRun(img, s, x, y, rgb, scale, bold, italic);
    }

    static int shadowOf(int rgb) {
        return ((rgb >> 16 & 0xFF) / 4) << 16 | ((rgb >> 8 & 0xFF) / 4) << 8 | (rgb & 0xFF) / 4;
    }

    private int drawRun(BufferedImage img, String s, int x, int y, int rgb, int scale, boolean bold, boolean italic) {
        int cx = x;
        int argb = 0xFF000000 | rgb;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            Glyph g = glyph(cp);
            int top = y + (7 - g.top) * scale;
            for (int gy = 0; gy < g.h; gy++) {
                int skew = italic ? (g.top - gy) / 3 : 0;
                for (int gx = 0; gx < g.w; gx++) {
                    if (!g.mask[gy * g.w + gx]) continue;
                    for (int b = 0; b <= (bold ? 1 : 0); b++) {
                        fill(img, cx + (gx + b + skew) * scale, top + gy * scale, scale, argb);
                    }
                }
            }
            cx += (g.advance + (bold ? 1 : 0)) * scale;
        }
        return cx;
    }

    private static void fill(BufferedImage img, int x, int y, int scale, int argb) {
        for (int dy = 0; dy < scale; dy++) {
            int py = y + dy;
            if (py < 0 || py >= img.getHeight()) continue;
            for (int dx = 0; dx < scale; dx++) {
                int px = x + dx;
                if (px >= 0 && px < img.getWidth()) img.setRGB(px, py, argb);
            }
        }
    }
}
