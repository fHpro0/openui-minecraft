package dev.oui.paper;

import org.bukkit.entity.Player;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * A wall of maps in invisible glowing item frames, which exist only for one player. The painted
 * image (plus animations, cursor and tooltip) is quantized to map colors, with ordered dithering
 * for colors the palette lacks, and only the changed rectangle of each map is sent.
 */
final class MapBackend implements Backend {

    private static final int MAP = 128;
    /** Ticks of the burn-in / burn-away animation. */
    private static final int BURN = 14;

    private final OpenUIPlugin plugin;
    private Player player;
    private List<MapWall.Frame> frames;
    private int cols, rows, W, H;
    private BufferedImage composite;
    private int[] compositePx;
    private byte[][] sent;
    private PixelSurface shown;
    private int cx = -1, cy = -1;
    private String tooltip;
    private boolean dirty;
    private long tick;
    private int burn;
    private boolean burnIn;
    private Runnable afterBurn;

    MapBackend(OpenUIPlugin plugin) { this.plugin = plugin; }

    private Theme theme;
    @Override public void theme(Theme theme) { this.theme = theme; }
    private Theme theme() { return theme != null ? theme : plugin.theme(); }

    @Override
    public boolean open(Wall.Place place) {
        player = place.player();
        frames = place.frames();
        cols = place.cols();
        rows = place.rows();
        W = cols * MAP;
        H = rows * MAP;
        composite = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        compositePx = ((DataBufferInt) composite.getRaster().getDataBuffer()).getData();
        sent = new byte[frames.size()][];
        try {
            MapWall.spawn(player, frames, place.facing(), true);
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("cannot show the map wall: " + e);
            return false;
        }
        if (theme().burn) {
            burn = BURN;
            burnIn = true;
        }
        return true;
    }

    @Override
    public Surface surface() {
        return new PixelSurface(W, H, plugin.mapFont(), plugin::mapIcon, plugin::mapTexture, plugin::face);
    }

    @Override
    public void show(Surface surface, Painter.Result result) {
        shown = (PixelSurface) surface;
        dirty = true;
    }

    @Override
    public void cursor(int x, int y, Painter.Hit hover) {
        cx = x;
        cy = y;
        tooltip = hover == null ? null : hover.tooltip();
        push();
    }

    @Override
    public void tick(long tick, boolean watched) {
        this.tick = tick;
        if (shown != null && shown.animatesAt(tick) && (watched || tick % 8 == 0)) dirty = true;
        if (burn > 0) dirty = true;
        if (dirty) push();
        if (burn > 0 && --burn == 0 && afterBurn != null) {
            Runnable r = afterBurn;
            afterBurn = null;
            r.run();
        }
    }

    @Override
    public boolean busy() { return burn > 0; }

    @Override
    public void close(boolean animated, Runnable done) {
        Runnable remove = () -> {
            try {
                if (frames != null && player.isOnline()) MapWall.remove(player, frames);
            } catch (ReflectiveOperationException | RuntimeException e) {
                plugin.getLogger().warning("cannot remove the map wall: " + e);
            }
            frames = null;
            done.run();
        };
        if (animated && theme().burn && frames != null) {
            burn = BURN;
            burnIn = false;
            afterBurn = remove;
        } else {
            remove.run();
        }
    }

    @Override
    public boolean owns(int entityId) {
        return frames != null && !frames.isEmpty() && entityId >= frames.getFirst().entityId() && entityId <= frames.getLast().entityId();
    }

    private void push() {
        dirty = false;
        if (shown == null || frames == null) return;
        int[] src = ((DataBufferInt) shown.image.getRaster().getDataBuffer()).getData();
        System.arraycopy(src, 0, compositePx, 0, src.length);
        shown.animate(composite, (int) tick);
        if (burn > 0) burnFrame();
        else PixelSurface.overlay(composite, theme(), plugin.mapFont(), cx, cy, tooltip);
        for (int j = 0; j < rows; j++) {
            for (int i = 0; i < cols; i++) {
                int k = j * cols + i;
                byte[] cur = new byte[MAP * MAP];
                for (int y = 0; y < MAP; y++) {
                    int row = (j * MAP + y) * W + i * MAP;
                    for (int x = 0; x < MAP; x++) {
                        int argb = compositePx[row + x];
                        cur[y * MAP + x] = (argb >>> 24) < 128 ? 0 : Palette.dither(argb, x, y);
                    }
                }
                byte[] old = sent[k];
                int x0 = MAP, y0 = MAP, x1 = -1, y1 = -1;
                for (int y = 0; y < MAP; y++) {
                    for (int x = 0; x < MAP; x++) {
                        int idx = y * MAP + x;
                        if (old != null && old[idx] == cur[idx]) continue;
                        if (x < x0) x0 = x;
                        if (x > x1) x1 = x;
                        if (y < y0) y0 = y;
                        if (y > y1) y1 = y;
                    }
                }
                if (x1 < 0) continue;
                int w = x1 - x0 + 1, h2 = y1 - y0 + 1;
                byte[] patch = new byte[w * h2];
                for (int y = 0; y < h2; y++) System.arraycopy(cur, (y0 + y) * MAP + x0, patch, y * w, w);
                try {
                    MapWall.patch(player, frames.get(k).mapId(), x0, y0, w, h2, patch);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    plugin.getLogger().warning("map update failed: " + e);
                    return;
                }
                sent[k] = cur;
            }
        }
    }

    private static float[] noise;
    private static int noiseW, noiseH;

    /** Value noise in 0..1, mixed with height so the fire climbs from the bottom. */
    private float[] noise() {
        if (noise != null && noiseW == W && noiseH == H) return noise;
        java.util.Random rnd = new java.util.Random(7);
        int g = 12, gw = W / g + 2, gh = H / g + 2;
        float[] grid = new float[gw * gh];
        for (int i = 0; i < grid.length; i++) grid[i] = rnd.nextFloat();
        float[] n = new float[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                float fx = x / (float) g, fy = y / (float) g;
                int ix = (int) fx, iy = (int) fy;
                float tx = fx - ix, ty = fy - iy;
                tx = tx * tx * (3 - 2 * tx);
                ty = ty * ty * (3 - 2 * ty);
                float a = grid[iy * gw + ix], b = grid[iy * gw + ix + 1], c = grid[(iy + 1) * gw + ix], d = grid[(iy + 1) * gw + ix + 1];
                float v = a + (b - a) * tx + (c - a) * ty + (a - b - c + d) * tx * ty;
                float jitter = ((x * 73856093 ^ y * 19349663) & 0xFF) / 255f;
                n[y * W + x] = 0.5f * v + 0.4f * (1 - y / (float) H) + 0.1f * jitter;
            }
        }
        noise = n;
        noiseW = W;
        noiseH = H;
        return n;
    }

    /** One frame of the wall burning in (bottom up) or away (top down). */
    private void burnFrame() {
        float[] n = noise();
        Theme t = theme();
        float p = burnIn ? (BURN - burn + 1) / (float) BURN : burn / (float) BURN;
        p = p * 1.25f;
        float edge = 0.12f;
        int hot = t.cHover | 0xFF000000, gold = t.cGold | 0xFF000000, flame = t.cFlame | 0xFF000000,
            ember = t.cBackground | 0xFF000000, ink = t.cOutline | 0xFF000000;
        for (int i = 0; i < compositePx.length; i++) {
            if ((compositePx[i] >>> 24) < 128) continue;
            float v = burnIn ? n[i] : 1 - n[i];
            float d = p - v;
            if (d >= edge) continue;
            if (d < 0) { compositePx[i] = 0; continue; }
            float f = d / edge;
            compositePx[i] = burnIn
                ? (f < 0.25f ? hot : f < 0.5f ? gold : f < 0.75f ? flame : ember)
                : (f < 0.25f ? ink : f < 0.5f ? ember : f < 0.75f ? flame : gold);
        }
    }

    @Override
    public void snapshot(Path file) throws IOException {
        BufferedImage out = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        for (int k = 0; k < sent.length; k++) {
            if (sent[k] == null) continue;
            int i = k % cols, j = k / cols;
            for (int y = 0; y < MAP; y++) for (int x = 0; x < MAP; x++) {
                byte b = sent[k][y * MAP + x];
                out.setRGB(i * MAP + x, j * MAP + y, (b & 0xFF) < 4 ? 0x00000000 : 0xFF000000 | Palette.color(b));
            }
        }
        Files.createDirectories(file.getParent());
        ImageIO.write(out, "png", file.toFile());
    }

    @Override
    public String toString() { return "maps"; }
}
