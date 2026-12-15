package dev.oui.paper;

import dev.oui.paper.DisplaySurface.Block;
import dev.oui.paper.DisplaySurface.Flames;
import dev.oui.paper.DisplaySurface.Head;
import dev.oui.paper.DisplaySurface.Icon;
import dev.oui.paper.DisplaySurface.Label;
import dev.oui.paper.DisplaySurface.Op;
import dev.oui.paper.DisplaySurface.Quad;
import dev.oui.paper.DisplaySurface.Ticker;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.joml.Matrix4f;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A wall built from display entities that only its player sees: text display backgrounds for
 * shapes (any ARGB color, translucent too), text displays for text (the client's own font, crisp
 * at any distance), item displays for item icons and heads, block displays for animated blocks.
 *
 * <p>Each paint is diffed against the entities already shown: unchanged shapes stay, shapes
 * that only moved glide there (client-side interpolation), changed ones are reused, and new ones
 * pop in. Invisible item frames over the wall catch right clicks.
 */
final class DisplayBackend implements Backend {

    /** Depth between layers, in blocks. */
    private static final float Z = 0.003f;
    private static final int MOVE = 3, POP = 4, OPEN = 6;
    /** Marks every entity of a display wall (never saved; cleaned up when the plugin stops). */
    static final String TAG = "oui-wall";

    private final OpenUIPlugin plugin;
    private Player player;
    private Location origin;
    private List<MapWall.Frame> catchers;
    private int W, H;
    private List<Ent> ents = new ArrayList<>();
    private final List<Ent> pending = new ArrayList<>();
    private Ent tooltip;
    private String tooltipKey;
    private boolean opening = true, closing;
    /** Folded away (see {@link #hidden}): re-placing shapes keeps them folded. */
    private boolean folded;
    private int busyTicks;
    /**
     * The back of the wall (walls that do not turn to face their player can be walked around): a
     * solid panel facing the other way, so from behind there is a clean board with the OpenUI name
     * on it, not 3D items and fire floating in the air.
     */
    private boolean withBack;
    private TextDisplay back, backText;
    /**
     * A wall without frames (it moves, or hangs at any angle) catches right-clicks with an invisible
     * interaction box around it: clients send nothing for a right-click into the air.
     */
    private org.bukkit.entity.Interaction hitbox;
    private boolean clicks;
    /**
     * A heads-up panel: where its top-left corner is in front of the eyes (x right, y up, z back
     * toward the eyes, blocks), or null for a wall in the world. Its entities ride the player (on
     * one root entity) and turn with the camera (billboard), so it stays put on the screen.
     */
    private org.joml.Vector3f hud;
    private TextDisplay root;
    /**
     * Riders sit on top of the player, a little above the eyes (seat blocks: 0.18 standing). The
     * panel turns with the camera around that seat, not the eyes: so it is moved by the seat
     * offset as the camera sees it at the player's pitch (in steps, gliding: see {@link #tick}).
     */
    private float seat = 0.18f, seatPitch;

    /** Blocks per 128 wall pixels: below 1 the wall is drawn smaller (NPC speech bubbles). */
    private float k = 1;

    private static final class Ent {
        final Display entity;
        Op op;
        Matrix4f matrix;
        /** For tickers: the text entity and the scroll position. */
        TextDisplay text;
        int offset;
        /** Top of the group it popped in with (wall pixels): the whole group starts together. */
        int groupTop;

        Ent(Display entity, Op op) {
            this.entity = entity;
            this.op = op;
        }
    }

    DisplayBackend(OpenUIPlugin plugin) { this.plugin = plugin; }

    private Theme theme;
    @Override public void theme(Theme theme) { this.theme = theme; }
    private Theme theme() { return theme != null ? theme : plugin.theme(); }

    @Override
    public boolean open(Wall.Place place) {
        // Also when the wall is put up again (a new size): start from nothing.
        for (Ent e : ents) remove(e);
        ents = new ArrayList<>();
        pending.clear();
        if (tooltip != null) { remove(tooltip); tooltip = null; }
        tooltipKey = null;
        if (back != null) { back.remove(); backText.remove(); back = backText = null; }
        if (hitbox != null) { hitbox.remove(); hitbox = null; }
        closing = false;
        opening = true;
        player = place.player();
        origin = snap(place.topLeft());
        W = place.cols() * Wall.PX;
        H = place.rows() * Wall.PX;
        k = place.scale();
        withBack = place.back();
        catchers = place.frames();
        hud = place.hud();
        if (root != null) { root.remove(); root = null; }
        if (hud != null) {
            seatPitch = Math.round(player.getLocation().getPitch() / 6f) * 6f;
            seat = (float) (player.getHeight() - player.getEyeHeight());
            withBack = false;
            root = create(TextDisplay.class, d -> d.text(Component.empty()));
            player.addPassenger(root);
        }
        clicks = place.clicks() && catchers.isEmpty() && hud == null;
        placeHitbox();
        try {
            MapWall.spawn(player, catchers, place.facing(), false);
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("cannot place click catchers: " + e);
            catchers = List.of();
        }
        busyTicks = OPEN + 8;
        return true;
    }

    @Override
    public Surface surface() { return new DisplaySurface(W, H, plugin.mapFont()); }

    /** A wall drawn zoomed in has fewer pixels (each is bigger): the surface it is painted on next. */
    @Override
    public Surface surface(int w, int h) {
        W = w;
        H = h;
        return surface();
    }

    @Override
    public boolean zoomable() { return true; }

    @Override
    public boolean movable() { return true; }

    /** All entities stand at the panel's corner (shapes are offsets from it), so moving the corner moves the wall. */
    @Override
    public void move(Location topLeft) {
        if (hud != null) return;
        origin = topLeft = snap(topLeft);
        List<Display> all = new ArrayList<>();
        for (Ent e : ents) { all.add(e.entity); if (e.text != null) all.add(e.text); }
        for (Ent e : pending) { all.add(e.entity); if (e.text != null) all.add(e.text); }
        if (tooltip != null) { all.add(tooltip.entity); if (tooltip.text != null) all.add(tooltip.text); }
        if (back != null) { all.add(back); all.add(backText); }
        for (Display d : all) {
            if (!d.isValid()) continue;
            d.setTeleportDuration(3);
            d.teleport(topLeft);
        }
        placeHitbox();
    }

    /** Puts the click box around the panel: the smallest upright box that holds its four corners. */
    private void placeHitbox() {
        if (!clicks || origin == null) return;
        org.joml.Quaternionf q = new org.joml.Quaternionf().rotationYXZ((float) Math.toRadians(-origin.getYaw()), (float) Math.toRadians(origin.getPitch()), 0);
        org.joml.Vector3f r = q.transform(new org.joml.Vector3f(W / 128f * k, 0, 0)), u = q.transform(new org.joml.Vector3f(0, H / 128f * k, 0));
        double minX = 0, maxX = 0, minY = 0, maxY = 0, minZ = 0, maxZ = 0;
        for (int i = 0; i < 4; i++) {
            double x = (i & 1) * r.x - (i >> 1) * u.x, y = (i & 1) * r.y - (i >> 1) * u.y, z = (i & 1) * r.z - (i >> 1) * u.z;
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
        }
        float width = (float) Math.max(0.2, Math.max(maxX - minX, maxZ - minZ)), height = (float) Math.max(0.2, maxY - minY);
        Location at = origin.clone().add((minX + maxX) / 2, minY, (minZ + maxZ) / 2);
        at.setYaw(0);
        at.setPitch(0);
        if (hitbox == null || !hitbox.isValid()) {
            hitbox = at.getWorld().spawn(at, org.bukkit.entity.Interaction.class, d -> {
                d.setVisibleByDefault(false);
                d.setPersistent(false);
                d.addScoreboardTag(TAG);
                d.setResponsive(false);
                d.setInteractionWidth(width);
                d.setInteractionHeight(height);
                player.showEntity(plugin, d); // before it is tracked, like every display (see create)
            });
            player.showEntity(plugin, hitbox);
        } else {
            hitbox.setInteractionWidth(width);
            hitbox.setInteractionHeight(height);
            hitbox.teleport(at);
        }
    }

    @Override
    public void rescale(float scale) {
        if (Math.abs(scale - k) < 1e-3) return;
        k = scale;
        placeHitbox();
        // Shapes still waiting to pop in take the new scale when they do.
        if (folded) hidden(true);
        else for (Ent e : ents) if (e.entity.isValid() && !pending.contains(e)) place(e, e.op, 3, 0);
        if (tooltip != null && tooltip.entity.isValid()) place(tooltip, tooltip.op, 3, 0);
        placeBack();
    }

    /**
     * The wall's direction in steps the spawn packet can carry (1/256 of a turn). A new entity
     * arrives with its rotation rounded to that, a moved one with the exact value: on a wall at
     * any other angle, shapes added later would stand up to 1.4° off the older ones and cut
     * through them (layers are 0.003 blocks apart) until the server's next full sync, 20 s later.
     */
    private static Location snap(Location at) {
        Location l = at.clone();
        l.setYaw(Math.round(l.getYaw() * 256f / 360f) * 360f / 256f);
        l.setPitch(Math.round(l.getPitch() * 256f / 360f) * 360f / 256f);
        return l;
    }

    // ── Diff ──────────────────────────────────────────────────────────────

    @Override
    public void show(Surface surface, Painter.Result result) {
        if (closing) return;
        List<Op> ops = expand(((DisplaySurface) surface).ops);
        // While text types in, everything follows it at once: a card gliding to its new height
        // (or the caret gliding along) would lag behind text that changes instantly.
        int move = result.typing() ? 0 : MOVE;
        Map<String, Deque<Ent>> bySig = new HashMap<>();
        for (Ent e : ents) bySig.computeIfAbsent(e.op.sig(), k -> new ArrayDeque<>()).add(e);
        List<Ent> next = new ArrayList<>(ops.size());
        List<Op> unmatched = new ArrayList<>(), born = new ArrayList<>();
        // Shapes that did not change keep their entity first, so a moved shape of the same color
        // cannot take it over and fly across the wall; the rest glide from the nearest match.
        Ent[] match = new Ent[ops.size()];
        for (int i = 0; i < ops.size(); i++) {
            Deque<Ent> d = bySig.get(ops.get(i).sig());
            if (d == null) continue;
            for (Ent e : d) if (e.op.equals(ops.get(i))) { match[i] = e; d.remove(e); break; }
        }
        for (int i = 0; i < ops.size(); i++) {
            Op op = ops.get(i);
            Ent e = match[i] != null ? match[i] : closest(bySig.get(op.sig()), op);
            if (e == null) { unmatched.add(op); continue; }
            if (!e.op.equals(op)) place(e, op, move, 0);
            e.op = op;
            next.add(e);
        }
        // Reuse leftovers of the same kind for changed shapes (they morph into the new one).
        List<Ent> left = new ArrayList<>();
        for (Deque<Ent> d : bySig.values()) left.addAll(d);
        for (Op op : unmatched) {
            Ent e = null;
            int best = Integer.MAX_VALUE;
            for (Ent l : left) {
                if (l.op.getClass() != op.getClass()) continue;
                int d = Math.abs(l.op.x() - op.x()) + Math.abs(l.op.y() - op.y());
                // Text may reflow far (a typed line growing); a box only morphs into one close
                // by: one flying across the wall looks like a glitch, a fresh one pops in clean.
                if (d < best && d < (op instanceof Label ? 160 : 24)) { best = d; e = l; }
            }
            if (e != null) {
                left.remove(e);
                content(e, op);
                // Text is centered on its entity and changes at once: sliding its position over
                // to the new width would show the new text off by half the change for a moment.
                place(e, op, op instanceof Label ? 0 : move, 0);
                e.op = op;
                next.add(e);
            } else born.add(op);
        }
        // New shapes pop in by group: shapes that overlap (a button's shadow, outline, fill and
        // label) grow from one shared center and start together, so a half-grown button never
        // shows its parts out of line.
        for (List<Op> group : groups(born)) {
            int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
            for (Op op : group) {
                int[] b = bounds(op);
                x0 = Math.min(x0, b[0]); y0 = Math.min(y0, b[1]); x1 = Math.max(x1, b[2]); y1 = Math.max(y1, b[3]);
            }
            for (Op op : group) {
                Ent n = spawn(op, (x0 + x1) / 2f, (y0 + y1) / 2f);
                if (n == null) continue;
                n.groupTop = y0;
                next.add(n);
            }
        }
        for (Ent l : left) remove(l);
        ents = next;
        opening = false;
        if (withBack && back == null) {
            Theme t = theme();
            int argb = 0xFF000000 | t.cOutline;
            back = create(TextDisplay.class, d -> quad(d, argb));
            Label name = backName();
            backText = create(TextDisplay.class, d -> label(d, name));
        }
        placeBack();
    }

    /**
     * A strip of flames becomes a row of real (3D) fire blocks standing in front of the wall. Each
     * one only burns in empty space: under a card it is shorter, or left out.
     */
    private static List<Op> expand(List<Op> in) {
        List<Op> out = new ArrayList<>(in.size() + 16);
        for (Op op : in) {
            if (!(op instanceof Flames f)) { out.add(op); continue; }
            if (f.size() <= 0 || f.w() <= 0) continue;
            int step = Math.max(8, f.size() * 2 / 3), n = Math.max(1, (f.w() - f.size()) / step + 1);
            int x0 = f.x() + (f.w() - ((n - 1) * step + f.size())) / 2;
            for (int i = 0; i < n; i++) {
                int fx = x0 + i * step, top = f.y() - f.size();
                for (Op o : in) {
                    if (o.layer() <= f.layer() || o instanceof Flames) continue;
                    int[] b = bounds(o);
                    if (b[0] < fx + f.size() - 4 && b[2] > fx + 4 && b[1] < f.y() && b[3] + 10 > top) top = Math.max(top, b[3] + 10); // flames lick a little higher than their box
                }
                int size = f.y() - top;
                if (size >= f.size() / 3) out.add(new Flames(f.block(), fx + (f.size() - size) / 2, f.y(), size, size, f.layer()));
            }
        }
        return out;
    }

    /** x0, y0, x1, y1 of what an op covers. */
    private static int[] bounds(Op o) {
        return switch (o) {
            case Quad q -> new int[]{q.x(), q.y(), q.x() + q.w(), q.y() + q.h()};
            case Label l -> new int[]{l.x(), l.y(), l.x() + l.width() * l.scale(), l.y() + 9 * l.scale()};
            case Icon i -> new int[]{i.x(), i.y(), i.x() + i.size(), i.y() + i.size()};
            case Head h -> new int[]{h.x(), h.y(), h.x() + h.size(), h.y() + h.size()};
            case Block b -> new int[]{b.x(), b.y(), b.x() + b.size(), b.y() + b.size()};
            case Ticker k -> new int[]{k.x(), k.y(), k.x() + k.w(), k.y() + k.h()};
            case Flames f -> new int[]{f.x(), f.y() - f.size(), f.x() + f.w(), f.y()};
        };
    }

    private static Ent closest(Deque<Ent> d, Op op) {
        if (d == null || d.isEmpty()) return null;
        Ent best = null;
        int bestD = Integer.MAX_VALUE;
        for (Ent e : d) {
            if (e.op.equals(op)) { best = e; bestD = 0; break; }
            // Position and, for rectangles, size: a piece of a card outline should not turn into a tail step.
            int dist = Math.abs(e.op.x() - op.x()) + Math.abs(e.op.y() - op.y());
            if (e.op instanceof Quad a && op instanceof Quad b) dist += 2 * (Math.abs(a.w() - b.w()) + Math.abs(a.h() - b.h()));
            if (dist < bestD) { bestD = dist; best = e; }
        }
        // Far away (another page, a list that reflowed): no glide across the wall, where parts
        // of one button taken from different old ones would drift apart; it pops in fresh.
        if (bestD > 64 && !(op instanceof Label)) return null;
        d.remove(best);
        return best;
    }

    // ── Entities ──────────────────────────────────────────────────────────

    private <T extends Display> T create(Class<T> type, Consumer<T> init) {
        T e = origin.getWorld().spawn(origin, type, d -> {
            d.setVisibleByDefault(false);
            d.setPersistent(false);
            d.addScoreboardTag(TAG);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setBillboard(hud != null ? Display.Billboard.CENTER : Display.Billboard.FIXED);
            d.setShadowRadius(0);
            init.accept(d);
            // Shown to the player before it is in the world: the server sends it as it arrives.
            // (Shown after, it only goes out once the server next checks who sees what, which
            // can take until someone moves: a player standing still saw new shapes late.)
            player.showEntity(plugin, d);
        });
        player.showEntity(plugin, e);
        if (hud != null && root != null && e != root) root.addPassenger(e);
        return e;
    }

    /**
     * Ops that touch or overlap, grouped (a button's shapes), in their order. Tickers and flames
     * stay alone (they span the whole wall and would pull everything into one group).
     */
    private static List<List<Op>> groups(List<Op> ops) {
        int n = ops.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        int[][] b = new int[n][];
        for (int i = 0; i < n; i++) b[i] = bounds(ops.get(i));
        for (int i = 0; i < n; i++) {
            if (ops.get(i) instanceof Ticker || ops.get(i) instanceof Flames) continue;
            for (int j = i + 1; j < n; j++) {
                if (ops.get(j) instanceof Ticker || ops.get(j) instanceof Flames) continue;
                if (b[i][0] <= b[j][2] + 2 && b[j][0] <= b[i][2] + 2 && b[i][1] <= b[j][3] + 2 && b[j][1] <= b[i][3] + 2) {
                    int ri = root(parent, i), rj = root(parent, j);
                    if (ri != rj) parent[rj] = ri;
                }
            }
        }
        Map<Integer, List<Op>> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < n; i++) out.computeIfAbsent(root(parent, i), r -> new ArrayList<>()).add(ops.get(i));
        return new ArrayList<>(out.values());
    }

    private static int root(int[] parent, int i) {
        while (parent[i] != i) i = parent[i] = parent[parent[i]];
        return i;
    }

    private Ent spawn(Op op, float px, float py) {
        Ent ent;
        Matrix4f target = matrix(op);
        Matrix4f start = pop(target, px, py);
        switch (op) {
            case Quad q -> ent = new Ent(create(TextDisplay.class, d -> { quad(d, q.argb()); d.setTransformationMatrix(start); }), op);
            case Label l -> ent = new Ent(create(TextDisplay.class, d -> { label(d, l); d.setTransformationMatrix(start); }), op);
            case Icon i -> {
                ItemStack stack = stack(i.id());
                if (stack == null) return null;
                ent = new Ent(create(ItemDisplay.class, d -> { item(d, stack); d.setTransformationMatrix(start); }), op);
            }
            case Head h -> ent = new Ent(create(ItemDisplay.class, d -> {
                item(d, head(h.player()));
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED); // face on, like a portrait
                d.setTransformationMatrix(start);
            }), op);
            case Block b -> {
                Material m = Material.matchMaterial(b.id());
                if (m == null || !m.isBlock()) return null;
                ent = new Ent(create(BlockDisplay.class, d -> { d.setBlock(m.createBlockData()); d.setTransformationMatrix(start); }), op);
            }
            case Ticker k -> {
                ent = new Ent(create(TextDisplay.class, d -> { quad(d, k.background()); d.setTransformationMatrix(start); }), op);
                Label text = tickerLabel(k, 0);
                ent.text = create(TextDisplay.class, d -> { label(d, text); d.setTransformationMatrix(matrix(text)); });
            }
            case Flames f -> {
                Material m = Material.matchMaterial(f.block());
                if (m == null || !m.isBlock()) return null;
                ent = new Ent(create(BlockDisplay.class, d -> { d.setBlock(m.createBlockData()); d.setTransformationMatrix(start); }), op);
            }
        }
        ent.matrix = start;
        pending.add(ent);
        return ent;
    }

    /** Puts new content (same kind of op) on a reused entity. */
    private void content(Ent e, Op op) {
        switch (op) {
            case Quad q -> quad((TextDisplay) e.entity, q.argb());
            case Label l -> label((TextDisplay) e.entity, l);
            case Icon i -> { ItemStack s = stack(i.id()); if (s != null) ((ItemDisplay) e.entity).setItemStack(s); }
            case Head h -> ((ItemDisplay) e.entity).setItemStack(head(h.player()));
            case Block b -> { Material m = Material.matchMaterial(b.id()); if (m != null && m.isBlock()) ((BlockDisplay) e.entity).setBlock(m.createBlockData()); }
            case Flames f -> {}
            // A new title while it streams in: the same ticker, new words (not a fresh one popping in each chunk).
            case Ticker k -> {
                quad((TextDisplay) e.entity, k.background());
                if (e.text != null) label(e.text, tickerLabel(k, e.offset));
            }
        }
    }

    private void place(Ent e, Op op, int duration, int delay) {
        // Folded away: a changed shape stays shrunk (hidden(false) puts every shape back in place).
        Matrix4f m = folded ? pop(matrix(op), op.x(), op.y()) : matrix(op);
        if (m.equals(e.matrix)) return;
        e.entity.setInterpolationDelay(delay);
        e.entity.setInterpolationDuration(duration);
        e.entity.setTransformationMatrix(m);
        e.matrix = m;
        if (e.text != null && op instanceof Ticker k && !folded) {
            Label text = tickerLabel(k, e.offset);
            e.text.setTransformationMatrix(matrix(text));
        }
    }

    private void remove(Ent e) {
        e.entity.remove();
        if (e.text != null) e.text.remove();
    }

    private static void quad(TextDisplay d, int argb) {
        d.text(Component.text(" "));
        d.setBackgroundColor(Color.fromARGB(argb >>> 24, argb >> 16 & 255, argb >> 8 & 255, argb & 255));
        d.setShadowed(false);
        // Not see-through: see-through shapes draw over everything, text and items included.
        d.setSeeThrough(false);
    }

    private static void label(TextDisplay d, Label l) {
        Component c = Component.empty();
        for (Surface.Run r : l.runs()) {
            c = c.append(Component.text(plain(r.text()), TextColor.color(r.argb() & 0xFFFFFF))
                .decoration(TextDecoration.BOLD, r.bold()).decoration(TextDecoration.ITALIC, r.italic()));
        }
        d.text(c);
        d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
        // Light lettering gets the font's own drop shadow: thin light strokes on a busy, red or
        // see-through background read much better with it (dark text and big titles don't need it).
        boolean light = l.scale() <= 2 && l.runs().stream().allMatch(r -> Theme.luminance(r.argb()) > 0.35);
        d.setShadowed(light);
        d.setLineWidth(100_000);
        d.setAlignment(TextDisplay.TextAlignment.LEFT);
    }

    /**
     * Text exactly as written: the client reads "§c" in any text as a color code (model text
     * could recolor or scramble a wall with §k), and a line break would grow the label upward
     * out of its box. Maps draw both literally.
     */
    static String plain(String s) {
        if (s.indexOf('§') < 0 && s.indexOf('\n') < 0 && s.indexOf('\r') < 0 && s.indexOf('\t') < 0) return s;
        return s.replace('§', '&').replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
    }

    private static void item(ItemDisplay d, ItemStack stack) {
        d.setItemStack(stack);
        d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GUI);
    }

    private static final Map<String, String> ALIASES = Map.of(
        "heart", "red_dye", "hunger", "cooked_chicken", "armor", "iron_chestplate", "head", "player_head");

    private static ItemStack stack(String id) {
        String k = id.toLowerCase(Locale.ROOT).replace("minecraft:", "").trim();
        Material m = Material.matchMaterial(ALIASES.getOrDefault(k, k));
        if (m == null || !m.isItem() || m.isAir()) m = Material.BARRIER;
        return new ItemStack(m);
    }

    private static ItemStack head(String player) {
        ItemStack stack = new ItemStack(Material.PLAYER_HEAD);
        Player p = Bukkit.getPlayerExact(player);
        if (p != null) stack.editMeta(SkullMeta.class, m -> m.setPlayerProfile(p.getPlayerProfile()));
        // Anyone else (an NPC wearing a real player's skin): the client looks the name up itself.
        else if (player.matches("[A-Za-z0-9_]{3,16}")) stack.setData(io.papermc.paper.datacomponent.DataComponentTypes.PROFILE,
            io.papermc.paper.datacomponent.item.ResolvableProfile.resolvableProfile().name(player).build());
        return stack;
    }

    /** The name on the back of the wall, centered (in front-side pixels, mirrored by placeBack). */
    private Label backName() {
        Theme t = theme();
        String v = "OpenUI";
        int scale = Math.max(2, Math.min(6, W / 128));
        int fw = plugin.mapFont().width(v, 1, true) + 1;
        return new Label(List.of(new Surface.Run(v, t.cTitle, true, false)), (W - fw * scale) / 2, (H - 8 * scale) / 2, scale, fw, 0);
    }

    /** Turns a shape drawn on the front around to face backwards, just behind the wall. */
    private Matrix4f behind(Op op, float depth) {
        float w = W / 128f * k;
        return new Matrix4f().translate(w, 0, -depth).rotateY((float) Math.PI).mul(matrix(op));
    }

    private void placeBack() {
        if (back == null || !back.isValid()) return;
        back.setInterpolationDuration(3);
        // A little higher than the wall: the title sticker stands out over its top edge.
        back.setTransformationMatrix(behind(new Quad(0, -32, W, H + 32, 0, 0), 0.02f));
        backText.setInterpolationDuration(3);
        backText.setTransformationMatrix(behind(backName(), 0.025f));
    }

    // ── Geometry ──────────────────────────────────────────────────────────

    /** The transformation that puts an op where it belongs on the panel (local x right, y up, z out). */
    /** Where a shape goes on this wall: its place at full size, scaled to the wall's size. */
    private Matrix4f matrix(Op op) {
        Matrix4f m = base(op);
        // On the screen: in front of the eyes (riders sit a little above them).
        if (hud != null) {
            double p = Math.toRadians(seatPitch);
            return new Matrix4f().translate(hud.x, hud.y - seat * (float) Math.cos(p), hud.z - seat * (float) Math.sin(p)).scale(k, k, k).mul(m);
        }
        return k == 1 ? m : new Matrix4f().scale(k, k, 1).mul(m);
    }

    private static Matrix4f base(Op op) {
        float z = op.layer() * Z;
        return switch (op) {
            case Quad q -> new Matrix4f().translate(q.x() / 128f, -(q.y() + q.h()) / 128f, z)
                .scale(q.w() / 128f / 0.125f, q.h() / 128f / 0.25f, 1).translate(0.05f, 0, 0);
            case Label l -> {
                // One font pixel is 0.025 blocks at scale 1; text is centered on the entity.
                float u = l.scale() / 128f, s = u / 0.025f;
                yield new Matrix4f().translate(l.x() / 128f - (1 - l.width() / 2f) * u, -l.y() / 128f - 9 * u, z).scale(s, s, s);
            }
            case Icon i -> centered(i.x(), i.y(), i.size(), z, cube(stack(i.id()).getType()));
            case Head h -> centered(h.x(), h.y(), h.size(), z, true);
            case Block b -> {
                // Flattened and in front of the wall: a full cube would poke out of the back panel.
                float s = b.size() / 128f;
                yield new Matrix4f().translate(b.x() / 128f, -(b.y() + b.size()) / 128f, z).scale(s, s, s * 0.2f);
            }
            case Ticker k -> new Matrix4f().translate((k.x() + 2) / 128f, -(k.y() + k.h()) / 128f, z)
                .scale((k.w() - 4) / 128f / 0.125f, k.h() / 128f / 0.25f, 1).translate(0.05f, 0, 0);
            case Flames f -> {
                // y is the bottom edge; the fire stands in front of the wall (expand keeps it off the cards).
                float s = f.size() / 128f;
                yield new Matrix4f().translate(f.x() / 128f, -(f.y() - 3) / 128f, z).scale(s, s, s * 0.2f);
            }
        };
    }

    /** How deep a cube (block item, head) is, relative to its size: squashed so it barely stands out of the card. */
    private static final float CUBE = 0.15f;

    /**
     * An item centered in its box. Cubes are squashed in depth and pushed out just enough not to
     * sink into the card. Flat items are tilted back a little (and stretched to look the same
     * from the front): Minecraft shades item faces by the way they point, and an upright face
     * toward the east or west came out at half brightness, a dark smudge on a bright tile. Turned
     * a bit upward, they are lit like an item lying in the sun.
     */
    private static Matrix4f centered(int x, int y, int size, float z, boolean cube) {
        float s = size / 128f;
        Matrix4f m = new Matrix4f().translate((x + size / 2f) / 128f, -(y + size / 2f) / 128f, z + s * (cube ? CUBE * 0.55f : 0.05f + 0.5f * TILT_TAN));
        if (cube) return m.scale(s, s, s * CUBE);
        return m.scale(s).rotateX(-TILT).scale(1, 1 / (float) Math.cos(TILT), 1);
    }

    /** Whether an item shows as a block in 3D (dirt, a chest), not as a flat picture (a sapling, a torch). */
    private static boolean cube(Material m) { return m.isBlock() && m.isSolid(); }

    /** How far flat items lean back (radians), see {@link #centered}. */
    private static final float TILT = (float) Math.toRadians(35), TILT_TAN = (float) Math.tan(TILT);

    /** Every shape shrunk to the center of the group it overlaps (see {@link #groups}). */
    private java.util.Map<Ent, Matrix4f> folded() {
        java.util.Map<Op, Ent> of = new java.util.IdentityHashMap<>();
        List<Op> ops = new ArrayList<>();
        for (Ent e : ents) { of.put(e.op, e); ops.add(e.op); }
        java.util.Map<Ent, Matrix4f> out = new java.util.IdentityHashMap<>();
        for (List<Op> group : groups(ops)) {
            int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
            for (Op op : group) {
                int[] b = bounds(op);
                x0 = Math.min(x0, b[0]); y0 = Math.min(y0, b[1]); x1 = Math.max(x1, b[2]); y1 = Math.max(y1, b[3]);
            }
            for (Op op : group) out.put(of.get(op), pop(matrix(op), (x0 + x1) / 2f, (y0 + y1) / 2f));
        }
        for (Ent e : ents) out.computeIfAbsent(e, x -> matrix(x.op));
        return out;
    }

    /** The same shape shrunk to its group's center (px, py in wall pixels): where new shapes start before they pop in. */
    private Matrix4f pop(Matrix4f target, float px, float py) {
        float cx = px / 128f, cy = -py / 128f;
        cx *= k;
        cy *= k;
        float cz = 0;
        if (hud != null) { cx += hud.x; cy += hud.y - seat; cz = hud.z; }
        return new Matrix4f().translate(cx, cy, cz).scale(0.01f, 0.01f, 1).translate(-cx, -cy, -cz).mul(target);
    }

    /** The visible window of a ticker's text at a scroll offset. */
    private Label tickerLabel(Ticker k, int offset) {
        String unit = k.text().isEmpty() ? " " : k.text();
        StringBuilder sb = new StringBuilder();
        int max = k.w() - 16, i = offset % Math.max(1, unit.length());
        while (plugin.mapFont().width(sb.toString() + unit.charAt(i), 1, true) < max) {
            sb.append(unit.charAt(i));
            i = (i + 1) % unit.length();
            if (sb.length() > 400) break;
        }
        String s = sb.toString();
        int fw = plugin.mapFont().width(s, 1, true) + 1;
        return new Label(List.of(new Surface.Run(s, k.color(), true, false)), k.x() + 8, k.y() + (k.h() - 8) / 2, 1, fw, k.layer() + 1);
    }

    // ── Cursor, tick, close ───────────────────────────────────────────────

    @Override
    public void cursor(int x, int y, Painter.Hit hover) {
        String text = hover == null ? null : hover.tooltip();
        String key = text == null ? null : hover.key() + text;
        if (java.util.Objects.equals(key, tooltipKey)) return;
        tooltipKey = key;
        if (tooltip != null) { remove(tooltip); tooltip = null; }
        if (text == null || closing) return;
        Theme t = theme();
        String s = text.length() > 64 ? text.substring(0, 63) + "..." : text;
        int w = plugin.mapFont().width(s, 1, false) + 1;
        int tx = Math.max(4, hover.x()), ty = hover.y() + hover.h() + 5;
        if (ty + 14 > H - 8) ty = hover.y() - 16;
        Label l = new Label(List.of(new Surface.Run(s, t.cTooltipText, false, false)), tx, ty, 1, w, 60);
        TextDisplay d = create(TextDisplay.class, e -> {
            label(e, l);
            e.setBackgroundColor(Color.fromARGB(t.cTooltip >>> 24, t.cTooltip >> 16 & 255, t.cTooltip >> 8 & 255, t.cTooltip & 255));
            e.setTransformationMatrix(matrix(l));
        });
        tooltip = new Ent(d, l);
    }

    @Override
    public void tick(long tick, boolean watched) {
        if (busyTicks > 0) busyTicks--;
        if (hud != null && root != null && root.isValid() && root.getVehicle() != player && !closing
            && root.getWorld() == player.getWorld()) {
            // A teleport throws riders off: get back on (with everything riding along).
            root.teleport(player.getLocation(), io.papermc.paper.entity.TeleportFlag.EntityState.RETAIN_PASSENGERS);
            player.addPassenger(root);
        }
        if (hud != null && !closing) {
            float pitch = Math.round(player.getLocation().getPitch() / 6f) * 6f;
            float s = (float) (player.getHeight() - player.getEyeHeight());
            if (pitch != seatPitch || Math.abs(s - seat) > 0.01f) {
                seatPitch = pitch;
                seat = s;
                if (folded) hidden(true);
                else for (Ent e : ents) if (e.entity.isValid() && !pending.contains(e)) place(e, e.op, 2, 0);
            }
        }
        if (!pending.isEmpty()) {
            boolean first = opening || busyTicks > 0;
            // Folded away (a sidebar during a talk): new shapes (a changed number) stay folded too.
            java.util.Map<Ent, Matrix4f> shut = folded ? folded() : null;
            for (Ent e : pending) {
                if (!e.entity.isValid()) continue;
                Matrix4f m = shut != null && shut.get(e) != null ? shut.get(e) : matrix(e.op);
                e.entity.setInterpolationDelay(first ? Math.max(0, e.groupTop / 48) : 0);
                e.entity.setInterpolationDuration(first ? OPEN : POP);
                e.entity.setTransformationMatrix(m);
                e.matrix = m;
            }
            pending.clear();
        }
        if (tick % 3 == 0 && (watched || tick % 12 == 0) && !folded) {
            for (Ent e : ents) {
                if (e.text == null || !(e.op instanceof Ticker k)) continue;
                e.offset++;
                Label l = tickerLabel(k, e.offset);
                label(e.text, l);
                e.text.setTransformationMatrix(matrix(l));
            }
        }
    }

    @Override
    public void hidden(boolean hidden) {
        this.folded = hidden;
        java.util.Map<Ent, Matrix4f> folded = hidden ? folded() : null;
        for (Ent e : ents) {
            if (!e.entity.isValid()) continue;
            Matrix4f m = hidden ? folded.get(e) : matrix(e.op);
            e.entity.setInterpolationDelay(0);
            e.entity.setInterpolationDuration(4);
            e.entity.setTransformationMatrix(m);
            e.matrix = m;
            if (e.text != null && e.op instanceof Ticker k) {
                Matrix4f t = matrix(tickerLabel(k, e.offset));
                e.text.setTransformationMatrix(hidden ? pop(t, k.x() + k.w() / 2f, k.y() + k.h() / 2f) : t);
            }
        }
    }

    @Override
    public boolean busy() { return busyTicks > 0 || closing; }

    @Override
    public void close(boolean animated, Runnable done) {
        closing = true;
        if (tooltip != null) { remove(tooltip); tooltip = null; }
        if (back != null) { back.remove(); backText.remove(); back = backText = null; }
        if (hitbox != null) { hitbox.remove(); hitbox = null; }
        Runnable gone = () -> {
            for (Ent e : ents) remove(e);
            ents.clear();
            if (root != null) { root.remove(); root = null; }
            try {
                if (!catchers.isEmpty() && player.isOnline()) MapWall.remove(player, catchers);
            } catch (ReflectiveOperationException | RuntimeException e) {
                plugin.getLogger().warning("cannot remove click catchers: " + e);
            }
            done.run();
        };
        if (!animated || ents.isEmpty()) { gone.run(); return; }
        // Shapes fold away into their group's center (a button as one), bottom first.
        java.util.Map<Ent, Matrix4f> folded = folded();
        for (Iterator<Ent> it = ents.iterator(); it.hasNext(); ) {
            Ent e = it.next();
            if (!e.entity.isValid()) continue;
            e.entity.setInterpolationDelay(Math.max(0, (H - e.op.y()) / 64));
            e.entity.setInterpolationDuration(5);
            e.entity.setTransformationMatrix(folded.get(e));
            if (e.text != null) e.text.remove();
        }
        plugin.later(player, gone, 14);
    }

    @Override
    public boolean owns(int entityId) {
        if (hitbox != null && hitbox.getEntityId() == entityId) return true;
        return catchers != null && !catchers.isEmpty() && entityId >= catchers.getFirst().entityId() && entityId <= catchers.getLast().entityId();
    }

    @Override
    public void snapshot(Path file) {
        throw new UnsupportedOperationException("display walls are only visible in the game; take a screenshot there");
    }

    @Override
    public String toString() { return "displays (" + ents.size() + " entities)"; }
}
