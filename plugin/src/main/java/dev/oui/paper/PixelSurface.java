package dev.oui.paper;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.IntConsumer;

/**
 * Rasterizes the painter's shapes into an ARGB image the size of a map wall. Animated parts
 * (blocks like fire, the ticker, flames) are kept as {@link Anim}s that the wall draws on a copy
 * of the image every few ticks, so the layout is not redone for them.
 */
final class PixelSurface implements Surface {

    /** Redrawn every period ticks on top of the image. */
    record Anim(int period, IntConsumer draw) {}

    final BufferedImage image;
    private BufferedImage img;
    private int[] px;
    private final int W, H;
    private final McFont font;
    private final Function<String, BufferedImage> icons, textures, faces;
    final List<Anim> anims = new ArrayList<>();
    private int[] bare;

    PixelSurface(int width, int height, McFont font, Function<String, BufferedImage> icons,
                 Function<String, BufferedImage> textures, Function<String, BufferedImage> faces) {
        this.W = width;
        this.H = height;
        this.image = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        this.img = image;
        this.px = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        this.font = font;
        this.icons = icons;
        this.textures = textures;
        this.faces = faces;
    }

    /** Draws the animations at a tick onto target (a copy of the image). */
    void animate(BufferedImage target, int tick) {
        BufferedImage keepImg = img;
        int[] keepPx = px;
        img = target;
        px = ((DataBufferInt) target.getRaster().getDataBuffer()).getData();
        try {
            for (Anim a : anims) a.draw.accept(tick);
        } finally {
            img = keepImg;
            px = keepPx;
        }
    }

    boolean animatesAt(long tick) {
        for (Anim a : anims) if (tick % a.period == 0) return true;
        return false;
    }

    // ── Shapes ────────────────────────────────────────────────────────────

    @Override
    public void rect(int x, int y, int w, int h, int radius, int argb) {
        int r = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
        for (int yy = Math.max(0, y); yy < Math.min(H, y + h); yy++) {
            for (int xx = Math.max(0, x); xx < Math.min(W, x + w); xx++) {
                if (r > 0 && !inRound(xx, yy, x, y, x + w, y + h, r)) continue;
                put(yy * W + xx, argb);
            }
        }
    }

    @Override
    public void frame(int x, int y, int w, int h, int radius, int t, int argb) {
        int r = Math.max(0, Math.min(radius, Math.min(w, h) / 2)), ri = Math.max(0, r - t);
        for (int yy = Math.max(0, y); yy < Math.min(H, y + h); yy++) {
            for (int xx = Math.max(0, x); xx < Math.min(W, x + w); xx++) {
                if (r > 0 && !inRound(xx, yy, x, y, x + w, y + h, r)) continue;
                if (inRound(xx, yy, x + t, y + t, x + w - t, y + h - t, ri)) continue;
                put(yy * W + xx, argb);
            }
        }
    }

    private void put(int i, int argb) {
        int a = argb >>> 24;
        if (a == 255) { px[i] = argb; return; }
        if (a == 0) return;
        int d = px[i];
        if ((d >>> 24) == 0) { px[i] = argb; return; }
        int r = ((argb >> 16 & 255) * a + (d >> 16 & 255) * (255 - a)) / 255;
        int g = ((argb >> 8 & 255) * a + (d >> 8 & 255) * (255 - a)) / 255;
        int b = ((argb & 255) * a + (d & 255) * (255 - a)) / 255;
        px[i] = 0xFF000000 | r << 16 | g << 8 | b;
    }

    private void fill(int x, int y, int w, int h, int argb) { rect(x, y, w, h, 0, argb); }

    private void set(int x, int y, int argb) {
        if (x >= 0 && y >= 0 && x < W && y < H) put(y * W + x, argb);
    }

    static boolean inRound(int x, int y, int x0, int y0, int x1, int y1, int r) {
        if (x < x0 || y < y0 || x >= x1 || y >= y1) return false;
        if (r <= 0) return true;
        int cx = x < x0 + r ? x0 + r : x >= x1 - r ? x1 - r - 1 : x;
        int cy = y < y0 + r ? y0 + r : y >= y1 - r ? y1 - r - 1 : y;
        int dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r + r / 3;
    }

    // ── Text ──────────────────────────────────────────────────────────────

    @Override
    public int text(List<Run> runs, int x, int y, int scale, int spacing) {
        scale = Math.max(1, scale);
        int cx = x;
        for (Run r : runs) {
            int rgb = r.argb() & 0xFFFFFF;
            if (spacing == 0) {
                cx = font.draw(img, r.text(), cx, y, rgb, scale, r.bold(), r.italic(), -1);
                continue;
            }
            for (int i = 0; i < r.text().length(); ) {
                int cp = r.text().codePointAt(i);
                i += Character.charCount(cp);
                cx = font.draw(img, new String(Character.toChars(cp)), cx, y, rgb, scale, r.bold(), r.italic(), -1) + spacing * scale;
            }
            cx -= spacing * scale;
        }
        return cx;
    }

    @Override
    public int width(String s, int scale, boolean bold) { return font.width(s, scale, bold); }

    // ── Pictures ──────────────────────────────────────────────────────────

    @Override
    public void item(String id, int x, int y, int size) {
        BufferedImage icon = icons.apply(id.toLowerCase(Locale.ROOT).replace("minecraft:", "").trim());
        if (icon == null) {
            if (size > 10) rect(x + size / 4, y + size / 4, size / 2, size / 2, 3, 0x80808080);
            return;
        }
        if (size <= 10) small(icon, x, y);
        else blit(icon, x, y, size);
    }

    @Override
    public void head(String player, int x, int y, int size) {
        BufferedImage face = faces.apply(player);
        if (face != null) blit(face, x, y, size);
    }

    /** An icon at text size (8 px): averaged down so it stays recognizable. */
    private void small(BufferedImage icon, int x, int y) {
        int sw = icon.getWidth(), f = Math.max(1, sw / 8);
        for (int yy = 0; yy < 8; yy++) {
            for (int xx = 0; xx < 8; xx++) {
                int a = 0, r = 0, g = 0, b = 0, n = 0;
                for (int dy = 0; dy < f; dy++) for (int dx = 0; dx < f; dx++) {
                    int sx = xx * f + dx, sy = yy * f + dy;
                    if (sx >= sw || sy >= icon.getHeight()) continue;
                    int c = icon.getRGB(sx, sy);
                    n++;
                    if ((c >>> 24) < 128) continue;
                    a++;
                    r += c >> 16 & 0xFF;
                    g += c >> 8 & 0xFF;
                    b += c & 0xFF;
                }
                if (a > 0 && a * 2 >= n) set(x + xx, y + yy, 0xFF000000 | (r / a) << 16 | (g / a) << 8 | b / a);
            }
        }
    }

    private void blit(BufferedImage src, int x, int y, int size) {
        int sw = src.getWidth(), sh = Math.min(src.getHeight(), src.getWidth());
        for (int yy = 0; yy < size; yy++) {
            for (int xx = 0; xx < size; xx++) {
                int c = src.getRGB(xx * sw / size, yy * sh / size);
                if ((c >>> 24) >= 128) set(x + xx, y + yy, 0xFF000000 | c);
            }
        }
    }

    @Override
    public void glyph(String kind, int x, int y, int size, int argb) {
        switch (kind) {
            case "close" -> {
                for (int i = 0; i < size - 1; i++) {
                    fill(x + i, y + i, 2, 2, argb);
                    fill(x + i, y + size - 2 - i, 2, 2, argb);
                }
            }
            case "left", "right" -> {
                int half = size / 2;
                for (int i = 0; i <= half / 2 + 1; i++) {
                    int ax = kind.equals("right") ? x + 2 + i : x + size - 3 - i;
                    fill(ax, y + i, 1, size - 2 * i, argb);
                }
            }
            case "check" -> {
                int[][] pts = {{0, 3}, {1, 4}, {2, 5}, {3, 4}, {4, 3}, {5, 2}, {6, 1}, {7, 0}};
                for (int[] p : pts) fill(x + p[0], y + p[1], 1, 3, argb);
            }
            case "link" -> {
                for (int i = 0; i < 5; i++) set(x + i, y + 6 - i, argb);
                fill(x + 2, y + 1, 3, 1, argb);
                fill(x + 4, y + 1, 1, 3, argb);
            }
            case "warn" -> {
                fill(x + 1, y + 1, 2, 5, argb);
                fill(x + 1, y + 7, 2, 2, argb);
            }
            default -> {}
        }
    }

    /** An animation strip of a block texture (e.g. block/fire_0), or its still texture. */
    private BufferedImage strip(String block) {
        String id = block.toLowerCase(Locale.ROOT).replace("minecraft:", "");
        BufferedImage s = textures.apply("block/" + id + "_0");
        return s != null ? s : textures.apply("block/" + id);
    }

    @Override
    public void block(String id, int x, int y, int size) {
        BufferedImage strip = strip(id);
        if (strip == null) return;
        int fw = strip.getWidth(), frames = Math.max(1, strip.getHeight() / fw);
        int x0 = Math.max(0, x), y0 = Math.max(0, y), w = Math.min(W, x + size) - x0, h = Math.min(H, y + size) - y0;
        if (w <= 0 || h <= 0) return;
        int[] clean = img.getRGB(x0, y0, w, h, null, 0, w);
        IntConsumer draw = tick -> {
            img.setRGB(x0, y0, w, h, clean, 0, w);
            blit(strip.getSubimage(0, (tick / 2 % frames) * fw, fw, fw), x, y, size);
        };
        draw.accept(0);
        if (frames > 1) anims.add(new Anim(2, draw));
    }

    // ── Background, ticker, flames ────────────────────────────────────────

    private static final int[] BAYER = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};

    @Override
    public void gradient(int x, int y, int w, int h, int radius, int top, int bottom, double from, double to, int dots) {
        int fadeA = y + (int) (from * h), fadeB = y + (int) (to * h);
        int dot = 0xFF000000 | ((bottom >> 16 & 255) * 3 / 4) << 16 | ((bottom >> 8 & 255) * 3 / 4) << 8 | (bottom & 255) * 3 / 4;
        for (int yy = Math.max(0, y); yy < Math.min(H, y + h); yy++) {
            double f = yy <= fadeA ? 1 : yy >= fadeB ? 0 : 1 - (yy - fadeA) / (double) Math.max(1, fadeB - fadeA);
            for (int xx = Math.max(0, x); xx < Math.min(W, x + w); xx++) {
                if (!inRound(xx, yy, x, y, x + w, y + h, radius)) continue;
                int c = bottom;
                if (dots > 0 && f == 0 && xx % dots == 0 && yy % dots == 0) c = dot;
                if (BAYER[(yy & 3) * 4 + (xx & 3)] < f * 16) c = top;
                put(yy * W + xx, c);
            }
        }
        bare = px.clone();
    }

    @Override
    public void ticker(String text, int x, int y, int w, int h, int background, int color) {
        int uw = width(text, 1, true) + text.codePointCount(0, text.length()) + 4;
        // The part on the image (getRGB throws outside it, e.g. a custom component's ticker at the edge).
        int cx0 = Math.max(0, x), cy0 = Math.max(0, y), cw = Math.min(W, x + w) - cx0, ch = Math.min(H, y + h) - cy0;
        if (cw <= 0 || ch <= 0) return;
        int[] clean = img.getRGB(cx0, cy0, cw, ch, null, 0, cw);
        IntConsumer draw = tick -> {
            img.setRGB(cx0, cy0, cw, ch, clean, 0, cw);
            rect(x, y, w, h, h / 2, background);
            int off = tick % Math.max(1, uw);
            for (int cx = x + 8 - off; cx < x + w - 8; cx += uw) label(text, cx, y + (h - 8) / 2, color, x + 8, x + w - 8);
        };
        draw.accept(0);
        anims.add(new Anim(2, draw));
    }

    /** Letter-spaced bold text, clipped to [clipL, clipR). */
    private void label(String s, int x, int y, int argb, int clipL, int clipR) {
        int cx = x;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            i += Character.charCount(cp);
            int w = font.width(ch, 1, true);
            if (cx >= clipL && cx + w <= clipR) font.draw(img, ch, cx, y, argb & 0xFFFFFF, 1, true, false, -1);
            cx += w + 2;
        }
    }

    @Override
    public void flames(String block, int x, int y, int w, int size) {
        if (bare == null || size <= 0 || w <= 0) return; // flamesSize: 0 in a theme would loop forever below
        BufferedImage strip = strip(block);
        if (strip == null) return;
        int fw = strip.getWidth(), frames = Math.max(1, strip.getHeight() / fw);
        int y0 = y - size;
        boolean[] mask = new boolean[w * size];
        boolean any = false;
        for (int yy = 0; yy < size; yy++) for (int xx = 0; xx < w; xx++) {
            int i = (y0 + yy) * W + x + xx;
            if (i >= 0 && i < px.length && px[i] == bare[i] && (px[i] >>> 24) != 0) { mask[yy * w + xx] = true; any = true; }
        }
        if (!any) return;
        int[][] rgb = new int[frames][];
        for (int f = 0; f < frames; f++) rgb[f] = strip.getRGB(0, f * fw, fw, fw, null, 0, fw);
        IntConsumer draw = tick -> {
            for (int tx = 0, n = 0; tx < w; tx += size, n++) {
                int[] fr = rgb[(tick / 3 + n * 7) % frames];
                for (int yy = 0; yy < size; yy++) for (int xx = tx; xx < Math.min(w, tx + size); xx++) {
                    if (!mask[yy * w + xx]) continue;
                    int c = fr[(yy * fw / size) * fw + (xx - tx) * fw / size];
                    if ((c >>> 24) >= 128) px[(y0 + yy) * W + x + xx] = 0xFF000000 | c;
                }
            }
        };
        draw.accept(0);
        anims.add(new Anim(3, draw));
    }

    // ── Cursor and tooltip (drawn on top by the map wall) ─────────────────

    private static final String[] CURSOR = {
        "X..........",
        "XX.........",
        "XoX........",
        "XooX.......",
        "XoooX......",
        "XooooX.....",
        "XoooooX....",
        "XooooooX...",
        "XoooooooX..",
        "XooooXXXXX.",
        "XooXooX....",
        "XoX.XooX...",
        "XX..XooX...",
        "X....XooX..",
        ".....XXX...",
    };

    static void overlay(BufferedImage img, Theme t, McFont font, int cx, int cy, String tooltip) {
        if (cx < 0) return;
        int[] px = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        int W = img.getWidth(), H = img.getHeight();
        if (tooltip != null && !tooltip.isBlank()) {
            String s = tooltip.length() > 64 ? tooltip.substring(0, 63) + "..." : tooltip;
            int w = font.width(s, 1, false) + 14, h = 17;
            int x = Math.max(2, Math.min(cx + 12, W - w - 8)), y = cy + 18 + h > H - 8 ? cy - h - 6 : cy + 18;
            fillRaw(px, W, H, x + 3, y + 3, w, h, t.cShadow);
            fillRaw(px, W, H, x, y, w, h, t.cOutline);
            fillRaw(px, W, H, x + 2, y + 2, w - 4, h - 4, t.cTooltip);
            font.draw(img, s, x + 7, y + 5, t.cTooltipText & 0xFFFFFF, 1, false, false, -1);
        }
        for (int y = 0; y < CURSOR.length; y++) {
            for (int x = 0; x < CURSOR[y].length(); x++) {
                char c = CURSOR[y].charAt(x);
                if (c == '.') continue;
                int X = cx + x, Y = cy + y;
                if (X >= 0 && Y >= 0 && X < W && Y < H) px[Y * W + X] = 0xFF000000 | (c == 'X' ? t.cOutline : t.cTooltip);
            }
        }
    }

    private static void fillRaw(int[] px, int W, int H, int x, int y, int w, int h, int argb) {
        for (int yy = Math.max(0, y); yy < Math.min(H, y + h); yy++)
            for (int xx = Math.max(0, x); xx < Math.min(W, x + w); xx++) px[yy * W + xx] = 0xFF000000 | argb;
    }
}
