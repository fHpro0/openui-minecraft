package dev.oui.paper;

import java.util.ArrayList;
import java.util.List;

/**
 * Records the painter's shapes as a list of display operations: quads (text display
 * backgrounds), text, items, heads and blocks. {@link DisplayBackend} turns them into entities.
 *
 * <p>Every operation gets a depth layer from an occupancy grid: a shape sits one layer above the
 * highest shape it overlaps, so the panel stays almost flat while overlapping shapes never
 * z-fight. Rounded rectangles become a few quads that do not overlap, so translucent fills stay
 * even.
 */
final class DisplaySurface implements Surface {

    sealed interface Op permits Quad, Label, Icon, Head, Block, Ticker, Flames {
        int x();
        int y();
        float layer();
        /** What the op shows (not where): ops with the same signature can move into each other. */
        String sig();
    }

    record Quad(int x, int y, int w, int h, int argb, float layer) implements Op {
        public String sig() { return "q" + Integer.toHexString(argb); }
    }

    /** width: the text width in font pixels as the client measures it (for centering math). */
    record Label(List<Run> runs, int x, int y, int scale, int width, float layer) implements Op {
        public String sig() { return "t" + scale + runs; }
    }

    record Icon(String id, int x, int y, int size, float layer) implements Op {
        public String sig() { return "i" + id; }
    }

    record Head(String player, int x, int y, int size, float layer) implements Op {
        public String sig() { return "h" + player; }
    }

    record Block(String id, int x, int y, int size, float layer) implements Op {
        public String sig() { return "b" + id; }
    }

    record Ticker(String text, int x, int y, int w, int h, int background, int color, float layer) implements Op {
        public String sig() { return "k" + text; }
    }

    record Flames(String block, int x, int y, int w, int size, float layer) implements Op {
        public String sig() { return "f" + block; }
    }

    private static final int CELL = 8;
    final List<Op> ops = new ArrayList<>();
    private final McFont font;
    private final int gw, gh;
    private final float[] grid;
    private float backgroundTop;

    DisplaySurface(int width, int height, McFont font) {
        this.font = font;
        this.gw = (width + CELL - 1) / CELL;
        this.gh = (height + CELL - 1) / CELL;
        this.grid = new float[gw * gh];
    }

    /** One layer above everything already under the rectangle; marks the rectangle as taken. */
    private float layer(int x, int y, int w, int h) {
        int cx0 = Math.max(0, x / CELL), cy0 = Math.max(0, y / CELL);
        int cx1 = Math.min(gw - 1, (x + Math.max(1, w) - 1) / CELL), cy1 = Math.min(gh - 1, (y + Math.max(1, h) - 1) / CELL);
        float top = 0;
        for (int cy = cy0; cy <= cy1; cy++) for (int cx = cx0; cx <= cx1; cx++) top = Math.max(top, grid[cy * gw + cx]);
        float l = top + 1;
        for (int cy = cy0; cy <= cy1; cy++) for (int cx = cx0; cx <= cx1; cx++) grid[cy * gw + cx] = l;
        return l;
    }

    private void quad(int x, int y, int w, int h, int argb, float l) {
        if (w > 0 && h > 0 && (argb >>> 24) > 0) ops.add(new Quad(x, y, w, h, argb, l));
    }

    @Override
    public void rect(int x, int y, int w, int h, int radius, int argb) {
        if (w <= 0 || h <= 0) return;
        float l = layer(x, y, w, h);
        int r = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
        if (r <= 1) { quad(x, y, w, h, argb, l); return; }
        if (r < 6) {
            // One notch: reads as a rounded corner at this size.
            int n = Math.max(1, Math.round(r * 0.45f));
            quad(x + n, y, w - 2 * n, n, argb, l);
            quad(x, y + n, w, h - 2 * n, argb, l);
            quad(x + n, y + h - n, w - 2 * n, n, argb, l);
            return;
        }
        // Two steps of a staircase.
        int a = Math.round(r * 0.6f), ah = Math.max(1, Math.round(r * 0.2f));
        int b = Math.max(1, Math.round(r * 0.18f)), bh = Math.max(1, Math.round(r * 0.6f)) - ah;
        quad(x + a, y, w - 2 * a, ah, argb, l);
        quad(x + b, y + ah, w - 2 * b, bh, argb, l);
        quad(x, y + ah + bh, w, h - 2 * (ah + bh), argb, l);
        quad(x + b, y + h - ah - bh, w - 2 * b, bh, argb, l);
        quad(x + a, y + h - ah, w - 2 * a, ah, argb, l);
    }

    @Override
    public void frame(int x, int y, int w, int h, int radius, int t, int argb) {
        float l = layer(x, y, w, h);
        int n = radius <= 1 ? 0 : Math.max(1, Math.round(Math.min(radius, Math.min(w, h) / 2) * 0.45f));
        quad(x + n, y, w - 2 * n, t, argb, l);
        quad(x + n, y + h - t, w - 2 * n, t, argb, l);
        quad(x, y + Math.max(n, t), t, h - 2 * Math.max(n, t), argb, l);
        quad(x + w - t, y + Math.max(n, t), t, h - 2 * Math.max(n, t), argb, l);
    }

    @Override
    public int text(List<Run> runs, int x, int y, int scale, int spacing) {
        scale = Math.max(1, scale); // a custom component (or a theme's titleScale: 0) must not make a zero matrix
        int w = 0, fw = 0, chars = 0;
        List<Run> kept = new ArrayList<>();
        for (Run r : runs) {
            if (r.text().isEmpty()) continue;
            kept.add(r);
            int rw = font.width(r.text(), 1, r.bold()) + 1;
            fw += rw;
            chars += r.text().codePointCount(0, r.text().length());
        }
        if (kept.isEmpty()) return x;
        w = fw * scale + Math.max(0, chars - 1) * spacing * scale;
        ops.add(new Label(legible(kept, x, y, w, 9 * scale, scale), x, y, scale, fw, layer(x, y, w, 9 * scale)));
        return x + w;
    }

    /**
     * The runs with colors that read on what is really under them: the shapes drawn so far at
     * that spot, and where those are translucent, the worst world behind the wall (bright behind
     * light text, dark behind dark text). Any component and any theme gets this, built-in or not.
     */
    private List<Run> legible(List<Run> runs, int x, int y, int w, int h, int scale) {
        double min = scale > 1 ? 4.5 : 5.5;
        List<Run> out = new ArrayList<>(runs.size());
        boolean changed = false;
        for (Run r : runs) {
            boolean light = Theme.luminance(r.argb()) > 0.35;
            // The worst of three spots along the line (a label can cross a card edge).
            int c = r.argb();
            double worst = Double.MAX_VALUE;
            int fixed = c;
            for (int sx : new int[]{x + 2, x + w / 2, x + Math.max(2, w - 2)}) {
                int bg = under(sx, y + h / 2, light);
                double k = Theme.contrast(0xFF000000 | c, bg);
                if (k < worst) { worst = k; fixed = Theme.readable(c, bg, min); }
            }
            // Keep the text's own alpha (fading text in or out).
            fixed = (c & 0xFF000000) | (fixed & 0xFFFFFF);
            if (fixed != c) changed = true;
            out.add(fixed == c ? r : new Run(r.text(), fixed, r.bold(), r.italic()));
        }
        return changed ? List.copyOf(out) : List.copyOf(runs);
    }

    /** What the eye sees at one point under new text: the quads there, top first, over the world. */
    private int under(int px, int py, boolean lightText) {
        List<Integer> stack = new ArrayList<>();
        for (int i = ops.size() - 1; i >= 0; i--) {
            if (!(ops.get(i) instanceof Quad q)) continue;
            if (px < q.x() || py < q.y() || px >= q.x() + q.w() || py >= q.y() + q.h()) continue;
            stack.add(q.argb());
            if ((q.argb() >>> 24) == 255) break;
        }
        int[] layers = new int[stack.size()];
        for (int i = 0; i < layers.length; i++) layers[i] = stack.get(i);
        return Theme.behind(lightText, layers);
    }

    @Override
    public int width(String s, int scale, boolean bold) { return font.width(s, scale, bold); }

    @Override
    public void item(String id, int x, int y, int size) {
        ops.add(new Icon(id, x, y, size, layer(x, y, size, size)));
    }

    @Override
    public void head(String player, int x, int y, int size) {
        ops.add(new Head(player, x, y, size, layer(x, y, size, size)));
    }

    @Override
    public void glyph(String kind, int x, int y, int size, int argb) {
        String ch = switch (kind) {
            case "close" -> "✕";
            case "left" -> "◀";
            case "right" -> "▶";
            case "check" -> "✔";
            case "link" -> "↗";
            case "warn" -> "!";
            default -> "?";
        };
        // Unicode symbols come from the client's fallback font, about 8 font pixels wide.
        int scale = Math.max(1, Math.round(size / 8f));
        int w = font.width(ch, 1, true) + 1;
        ops.add(new Label(List.of(new Run(ch, argb, true, false)), x + (size - w * scale) / 2, y + (size - 8 * scale) / 2, scale, w, layer(x, y, size, size)));
    }

    @Override
    public void block(String id, int x, int y, int size) {
        ops.add(new Block(id, x, y, size, layer(x, y, size, size)));
    }

    @Override
    public void gradient(int x, int y, int w, int h, int radius, int top, int bottom, double from, double to, int dots) {
        if (top == bottom || to <= from) {
            rect(x, y, w, h, radius, bottom);
        } else {
            // Opaque bands over a base: overlapping is fine when the colors are solid.
            int fa = y + (int) (from * h), fb = y + (int) (to * h);
            rect(x, y, w, h, radius, bottom);
            rect(x, y, w, fa - y + radius * 2, radius, top);
            int bands = 16;
            float l = layer(x, fa, w, fb - fa);
            for (int i = 0; i < bands; i++) {
                int by0 = fa + (fb - fa) * i / bands, by1 = fa + (fb - fa) * (i + 1) / bands;
                double f = 1 - (i + 0.5) / bands;
                quad(x, by0, w, by1 - by0, mix(bottom, top, f), l);
            }
        }
        for (float v : grid) backgroundTop = Math.max(backgroundTop, v);
    }

    private static int mix(int a, int b, double f) {
        int r = (int) Math.round((a >> 16 & 255) * (1 - f) + (b >> 16 & 255) * f);
        int g = (int) Math.round((a >> 8 & 255) * (1 - f) + (b >> 8 & 255) * f);
        int bl = (int) Math.round((a & 255) * (1 - f) + (b & 255) * f);
        int al = (int) Math.round((a >>> 24) * (1 - f) + (b >>> 24) * f);
        return al << 24 | r << 16 | g << 8 | bl;
    }

    @Override
    public void ticker(String text, int x, int y, int w, int h, int background, int color) {
        float l = layer(x, y, w, h);
        layer(x, y, w, h); // the text sits one layer up
        ops.add(new Ticker(text, x, y, w, h, background, color, l));
    }

    @Override
    public void flames(String block, int x, int y, int w, int size) {
        // Just above the background, so every card covers them.
        ops.add(new Flames(block, x, y, w, size, backgroundTop + 0.5f));
    }
}
