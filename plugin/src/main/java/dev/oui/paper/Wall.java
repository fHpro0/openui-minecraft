package dev.oui.paper;

import dev.oui.lang.Element;
import dev.oui.lang.Js;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One player's screen in the world: where it hangs, what it shows, and how the player uses it.
 * A personal wall appears in front of the player and comes down when they walk away, press F again or click its close button; a
 * board view hangs where an admin placed a board and stays while the player is near. How it is
 * drawn is up to its {@link Backend}.
 *
 * <p>Every tick the look ray is intersected with the wall to get the cursor in wall pixels (128
 * per block); the layout is redone only when something it shows changed (hover, focus,
 * typewriter, new program).
 */
final class Wall {

    static final int PX = 128;

    /** Where a board hangs: the column/row grid centered on (x, z), top row at topRow, facing -dir. */
    record Anchor(World world, int x, int topRow, int z, int dx, int dz) {}

    /**
     * Where a wall is: frames (block positions, for map backends and click catchers), the plane,
     * the top-left corner of the panel, the direction into the wall (dir) and to its right.
     */
    record Place(Player player, World world, List<MapWall.Frame> frames, int facing, Vector dir, Vector right,
                 Location topLeft, int cols, int rows, float yaw, float scale, boolean back, boolean clicks,
                 org.joml.Vector3f hud) {}

    private final OpenUIPlugin plugin;
    final Player player;
    /** Size in maps (128 pixels each); a screen can change it with Screen options (see {@link #options}). */
    int cols, rows;
    private int W, H;
    /** Null for a personal wall. */
    final Anchor anchor;
    /** For an NPC's wall: the side the NPC stands on (-1 left, 1 right), where a speech bubble points. */
    int speaker;
    /**
     * For an NPC's wall on a backend that can move: the NPC it floats beside. The wall circles it
     * as the player walks around, always turned to face them.
     */
    private Entity pivot;

    /** Makes the wall float beside the NPC (on its right as the player sees it, or left: side -1). */
    void follow(Entity npc, int side) {
        pivot = npc;
        speaker = -side;
    }

    /** Blocks per map (128 pixels) of a wall that follows an NPC: smaller than a block keeps a big bubble in view. */
    private float scale = 1;
    /** The scale the wall has right now: a speech bubble shrinks when it has to come close. */
    private float k = 1;

    void scale(float scale) { this.scale = this.k = Math.max(0.3f, Math.min(1.5f, scale)); }

    /** Height of the wall's top over the NPC's feet for {@link #follow}; NaN: just over its head, by the size. */
    private double lift = Double.NaN;

    /** Makes the wall float centered over the NPC, its top lift blocks above its feet (a name tag). */
    void hover(Entity npc, double lift) {
        follow(npc, 0);
        this.lift = lift;
    }

    boolean following() { return pivot != null && backend.movable(); }

    /**
     * Where a heads-up panel sits on the player's screen (right, left, top, bottom, top-right,
     * bottom-right, top-left, bottom-left, center), or null for a wall in the world. It rides
     * along and turns with the camera; nobody aims at it or clicks it. A screen can move it with
     * options.anchor, and options.duration (seconds) makes it go away by itself (a toast).
     */
    private String hud;

    void hud(String at) { hud = at; }

    /** Where a heads-up panel's drawing ends (blocks, in front of the eyes) and which side it is on, or null. */
    Float hudBottom(String side) {
        if (!isHud() || !shown || corner == null || covered) return null;
        String at = anchorAt();
        if (!side.isEmpty() && !at.contains(side)) return null;
        float drawn = result == null ? H : result.contentBottom();
        return hudY - drawn / PX * k;
    }

    private float hudY;
    /** A sidebar in "auto" mode: shown until this tick (after it opened or its content changed). */
    private long peekUntil = PEEK;
    private boolean auto;
    /** An "auto" sidebar changed while a talk or menu covered it (coins from a trade): it pops up once that is over. */
    private boolean missed;
    private String lastContent;
    private static final int PEEK = 160;

    /** Shows an "auto" sidebar for a few seconds (sneak + F). */
    void peek() { peekUntil = ticks + PEEK; }
    /** A heads-up panel folded away (see {@link #tick}). */
    private boolean covered;
    private int clearTicks;

    boolean isHud() { return hud != null && backend.movable(); }

    /** Where the panel sits: its screen's anchor, else the default; a sidebar on the side the player chose. */
    private String anchorAt() {
        String at = options.get("anchor") instanceof String a ? a : hud;
        if ("@hud".equals(board) && "left".equals(plugin.prefs.get(player, "side"))) at = at.replace("right", "left");
        return at;
    }

    /** How far in front of the eyes heads-up panels float (blocks): close, so blocks rarely cover them. */
    private static final float HUD_DEPTH = 0.4f;

    /** Top-left corner of a heads-up panel in front of the eyes (x right, y up, z back). */
    private org.joml.Vector3f hudCorner() {
        String at = anchorAt();
        float w = cols * k, h = rows * k;
        // What a 70° view shows at that depth (16:9 is wider): keep a small margin.
        float halfH = HUD_DEPTH * 0.7f - 0.03f, halfW = halfH * 1.6f;
        float x = at.contains("left") ? -halfW : at.contains("right") ? halfW - w : -w / 2;
        // Bottom right is where the hand is: a toast there sits just above it.
        float hand = -halfH * 0.3f;
        float y = at.startsWith("top") ? halfH : at.equals("bottom") ? -halfH * 0.62f + h : at.startsWith("bottom") ? hand + h : h / 2;
        // Under another panel on that side (a sidebar), not over it; no room left above the
        // hand: at the top in the middle, where nothing is in the way.
        if (at.startsWith("bottom") && (plugin.menuOpen(player) || plugin.inTalk(player))) {
            // A menu or a talk fills the middle: a toast goes over its top edge, not over its buttons.
            return new org.joml.Vector3f(-w / 2, halfH, -HUD_DEPTH);
        }
        Float under = plugin.hudBottom(player, this, at.contains("right") ? "right" : at.contains("left") ? "left" : "");
        if (under != null && y > under - 0.01f && !at.startsWith("top")) {
            y = under - 0.01f;
            if (y - h < hand - 0.005f) { x = -w / 2; y = halfH; }
        }
        return new org.joml.Vector3f(x, y, -HUD_DEPTH);
    }

    /** The NPC this wall belongs to (its "npc" query), or null. */
    Entity subject() { return pivot; }

    /** A name tag: shown, never aimed at or clicked (clicks go through to the NPC under it). */
    boolean passive() { return board != null && board.startsWith(OpenUIPlugin.TAGS) || isHud(); }

    /** A speech bubble or NPC screen that floats between the player and the NPC (not a name tag, not beside it). */
    private boolean talking() { return speaker == 0 && Double.isNaN(lift); }

    /**
     * Turns the wall around its NPC to face the player and updates the plane the look ray hits;
     * returns the panel's new top-left corner.
     *
     * <ul>
     *   <li>A name tag (hover) floats centered over the NPC's head.</li>
     *   <li>A wall beside the NPC (speaker -1/1) stands level with it, its near edge just beside it.</li>
     *   <li>A speech bubble (speaker 0) comes toward the player: it floats on the line from their
     *       eyes to the NPC at reading distance ({@code npc-wall.distance}), never behind the NPC,
     *       just above the line of sight to its head. Closer than that it shrinks with the distance,
     *       so it looks the same size and stays in view, and it is lowered if it would leave the top
     *       of the view.</li>
     * </ul>
     */
    private Location orbit() {
        Location n = pivot.getLocation();
        Vector eyeAt = player.getEyeLocation().toVector();
        Vector toPlayer = eyeAt.clone().subtract(n.toVector()).setY(0);
        double near = toPlayer.length();
        if (near > 1e-2) dir = toPlayer.normalize().multiply(-1);
        right = new Vector(-dir.getZ(), 0, dir.getX());
        Vector mid;
        if (talking()) {
            double reading = option("distance", plugin.getConfig().getDouble("npc-wall.distance", 2.0), 1.5, 8);
            // Right beside the NPC, as deep as they stand (it scales with the distance, so it
            // always looks the same size). If a block (or someone) is in the way there, on their
            // other side; else a little closer, and so on: it always stands in clear view.
            // (In quarter blocks, so it is not redrawn for every small step the player takes.)
            double d0 = Math.max(0.6, Math.round(Math.min(near - 0.35, 5) * 4) / 4.0);
            Vector toNpc = dir.clone(), side = right.clone();
            // First only spots in view (a bubble pushed off screen by a barrel is worse than a
            // closer one); then any clear spot.
            Vector look = player.getEyeLocation().getDirection();
            for (int pass = 0; pass < 2; pass++)
            for (double d = d0; d >= 0.6; d = d > 0.6 ? Math.max(0.6, d * 0.85) : 0) {
                for (int s : new int[]{sideSign, -sideSign}) {
                    Location tl = bubble(n, eyeAt, near, reading, d, toNpc, side, s);
                    double top = result == null ? H - PX : result.contentTop(), bottom = result == null ? H : result.contentBottom();
                    double ch = (bottom - top) / PX * k * zoom;
                    Vector c = corner.clone().add(right.clone().multiply(cols * k / 2)).subtract(up.clone().multiply((top + bottom) / 2 / PX * k * zoom));
                    // (The side it is on now may stray further: no flipping sides while looking around.)
                    if (pass == 0 && Math.toDegrees(c.clone().subtract(eyeAt).angle(look)) > (s == sideSign ? 50 : 32)) continue;
                    if (clear(c, eyeAt, cols * k, ch)) {
                        if (s != sideSign) { sideSign = s; dirty = true; }
                        return tl;
                    }
                }
            }
            return bubble(n, eyeAt, near, reading, d0, toNpc, side, sideSign);
        } else {
            double w = cols * k;
            mid = n.toVector().setY(0).add(right.clone().multiply(speaker == 0 ? 0 : -speaker * (0.6 + w / 2)));
            topY = n.getY() + (!Double.isNaN(lift) ? lift : rows <= 2 ? rows * k + 0.6 : rows * k);
        }
        double w = cols * k, h = rows * k;
        plane = mid.dot(dir);
        leftEdge = mid.dot(right) - w / 2;
        center = mid.clone().setY(topY - h / 2).toLocation(world);
        Vector tl = dir.clone().multiply(plane).add(right.clone().multiply(leftEdge));
        tl.setY(topY);
        corner = tl;
        return tl.toLocation(world, (float) Math.toDegrees(Math.atan2(dir.getX(), -dir.getZ())), 0);
    }

    /**
     * A personal wall on a backend that can put it anywhere: it opens where the player looks, at
     * any angle, turned (and leaned) to face their eyes. Bigger walls open farther away; it never
     * hangs in a block (it comes closer, or a little higher). It stays there; looking away closes it.
     */
    boolean free() { return anchor == null && pivot == null && hud == null && backend.movable(); }

    /** Where a free wall's middle is, chosen when it opens (kept when it is put up again at a new size). */
    private Vector freeAt;

    /**
     * How far a free wall at full scale stands from the eyes: far enough that it covers about 60°
     * of the view across, so the player still sees around it. Blocked, it comes closer and shrinks
     * alike, so it looks the same.
     */
    private double freeDistance() {
        double w0 = cols * scale, h0 = rows * scale;
        return option("distance", Math.max(plugin.getConfig().getDouble("map-screen.distance", 3), Math.max(w0, h0 * 1.7) * 0.86), 0.8, 32);
    }

    private Location floating() {
        Location eye = player.getEyeLocation();
        Vector e = eye.toVector();
        if (freeAt == null) {
            double w0 = cols * scale, h0 = rows * scale;
            double want = freeDistance();
            float p0 = Math.max(-70, Math.min(70, eye.getPitch())), y0 = eye.getYaw();
            // Where the player looks if it fits there; else the nearest direction where it does
            // (looking at the floor, it opens a little higher), as far away as it can.
            List<float[]> aims = new ArrayList<>();
            for (int dy = -180; dy < 180; dy += 15)
                for (int dp = -150; dp <= 150; dp += 5)
                    if (Math.abs(p0 + dp) <= 75 && (dp % 10 == 0 || Math.abs(dp) < 20)) aims.add(new float[]{y0 + dy, p0 + dp, Math.abs(dp) + Math.abs(dy) * 1.5f});
            aims.sort((a, b) -> Float.compare(a[2], b[2]));
            // Something in the way (a wall, an NPC): it comes closer and shrinks with the distance,
            // so it looks just as big, in front of it.
            Vector best = null;
            double fit = 1;
            Location aim = eye.clone();
            // First a direction close by where it can stand far enough to keep its size (looking
            // at the floor, it rises a little rather than hover a block from the face); only if
            // there is none anywhere, as close as it has to.
            for (double nearest : new double[]{want * 0.6, Math.min(0.8, want)}) {
                for (float[] a : aims) {
                    aim.setYaw(a[0]);
                    aim.setPitch(a[1]);
                    Vector look = aim.getDirection();
                    for (double d = want; d >= nearest - 1e-6 && best == null; d = d > 0.8 ? Math.max(0.8, d * 0.8) : 0) {
                        Vector c = e.clone().add(look.clone().multiply(d));
                        if (clear(c, e, w0 * d / want, h0 * d / want)) { best = c; fit = d / want; }
                    }
                    if (best != null) break;
                }
                if (best != null) break;
            }
            aim.setYaw(y0);
            aim.setPitch(p0);
            freeAt = best != null ? best : e.clone().add(aim.getDirection().multiply(want));
            k = (float) (scale * fit);
        }
        double w = cols * k, h = rows * k;
        Vector[] ax = axes(freeAt, e);
        right = ax[0];
        up = ax[1];
        dir = ax[2].clone().multiply(-1);
        corner = freeAt.clone().subtract(right.clone().multiply(w / 2)).add(up.clone().multiply(h / 2));
        plane = corner.dot(dir);
        leftEdge = corner.dot(right);
        topY = corner.getY();
        center = freeAt.toLocation(world);
        Vector n = ax[2];
        float yaw = (float) Math.toDegrees(Math.atan2(-n.getX(), n.getZ()));
        float pitch = (float) -Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, n.getY()))));
        return corner.toLocation(world, yaw, pitch);
    }

    /**
     * Right, up and out (toward the eyes) of a panel at c that faces the eyes at e: the same axes
     * a display entity turned to that yaw and pitch draws with (Y, then X rotation).
     */
    private static Vector[] axes(Vector c, Vector e) {
        Vector n = e.clone().subtract(c);
        if (n.lengthSquared() < 1e-6) n = new Vector(0, 0, 1);
        n.normalize();
        double yaw = Math.atan2(-n.getX(), n.getZ()), pitch = -Math.asin(Math.max(-1, Math.min(1, n.getY())));
        org.joml.Quaternionf q = new org.joml.Quaternionf().rotationYXZ((float) -yaw, (float) pitch, 0);
        org.joml.Vector3f r = q.transform(new org.joml.Vector3f(1, 0, 0)), u = q.transform(new org.joml.Vector3f(0, 1, 0)), o = q.transform(new org.joml.Vector3f(0, 0, 1));
        return new Vector[]{new Vector(r.x, r.y, r.z), new Vector(u.x, u.y, u.z), new Vector(o.x, o.y, o.z)};
    }

    /**
     * Whether a panel of w x h blocks centered at c, facing e, has room: out of every block
     * (checked about every third of a block) and of the player's other panels (a board, an NPC's
     * wall), and in sight: nothing solid or anyone between the eyes and its middle, corners and
     * edges, and no other panel in front of it.
     */
    private boolean clear(Vector c, Vector e, double w, double h) {
        Vector[] ax = axes(c, e);
        World wd = player.getWorld();
        List<Wall> others = new ArrayList<>();
        for (Wall o : plugin.wallsOf(player)) if (o != this && o.solid() && o.world == wd) others.add(o);
        for (int i = 0; i < 9; i++) {
            Vector p = c.clone().add(ax[0].clone().multiply((i % 3 - 1) * w / 2)).add(ax[1].clone().multiply((1 - i / 3) * h / 2));
            Vector to = p.clone().subtract(e);
            double len = to.length();
            if (len < 1e-3) continue;
            var hit = wd.rayTraceBlocks(e.toLocation(wd), to.clone().normalize(), len, org.bukkit.FluidCollisionMode.NEVER, true);
            if (hit != null) return false;
            // Nobody standing in front of it either (an NPC, another player).
            var who = wd.rayTraceEntities(e.toLocation(wd), to.clone().normalize(), len + 0.3, 0.15,
                x -> x != player && x != pivot && x instanceof org.bukkit.entity.LivingEntity);
            if (who != null) return false;
            for (Wall o : others) if (o.crosses(e, p)) return false;
        }
        int nx = (int) Math.ceil(w / 0.35), ny = (int) Math.ceil(h / 0.35);
        for (int i = 0; i <= nx; i++)
            for (int j = 0; j <= ny; j++) {
                Vector p = c.clone().add(ax[0].clone().multiply(-w / 2 + w * i / nx)).add(ax[1].clone().multiply(h / 2 - h * j / ny));
                if (!wd.getBlockAt(p.getBlockX(), p.getBlockY(), p.getBlockZ()).isPassable()) return false;
                for (Wall o : others) if (o.near(p, 0.3)) return false;
            }
        return true;
    }

    /** Ticks a free wall has been out of sight; checks in a row it was blocked. */
    private int away, blocked;

    /**
     * options.required: a personal wall the player has to finish (a tutorial, rules to accept).
     * Looking or walking away, F, the close button or another menu don't take it down; only its
     * own Close action does. It follows the player.
     */
    boolean required() { return free() && Js.truthy(options.get("required")); }

    /** options.follow (or required): out of view, out of reach or blocked, it comes back in front of the player instead of closing. */
    private boolean follows() { return required() || Js.truthy(options.get("follow")); }

    /** Puts a free wall up again where the player looks now, in a clear spot (it glides there). */
    private void replace() {
        if (closing || !shown) return;
        freeAt = null;
        float before = k;
        Location tl = floating();
        if (k != before) backend.rescale(unit());
        backend.move(tl);
        away = blocked = 0;
        dirty = true;
    }

    // ── Lock (options.lock) ───────────────────────────────────────────────

    /** Key of the attribute modifiers that hold a player still while a locked wall is up. */
    private NamespacedKey lockKey() { return new NamespacedKey(plugin, "wall-lock"); }

    /** Whether the player is held right now, and whether a hit freed them for good (for this wall). */
    private boolean locked, released;

    /**
     * options.lock: while the wall is up and in clear view, the player can't walk or jump, and
     * their view stays on the wall. Only from the ground (not mid-jump or falling), never while
     * something blocks the view, and a hit frees them (see {@link #release}). Transient attribute
     * modifiers: the client predicts them (no rubber-banding), and they are gone after a restart.
     */
    private void lock() {
        boolean want = !closing && shown && !released && free() && Js.truthy(options.get("lock"))
            && blocked == 0 && (locked || player.isOnGround());
        if (want == locked) return;
        locked = want;
        hold(want);
    }

    /** The player's walk speed before the lock (restored after). */
    private float walk = 0.2f;

    /**
     * Holds the player still or lets them go. Walking: walk speed 0, not a speed modifier (the
     * client narrows the view when movement speed drops, like Slowness, which would zoom the wall
     * in; with walk speed 0 it leaves the view alone). Jumping: a transient jump strength modifier.
     * OpenUIPlugin resets a walk speed of 0 on join, in case the server stopped mid-lock.
     */
    private void hold(boolean on) {
        if (on) {
            if (player.getWalkSpeed() > 0) walk = player.getWalkSpeed();
            player.setWalkSpeed(0);
        } else if (player.getWalkSpeed() == 0) player.setWalkSpeed(walk);
        AttributeInstance jump = player.getAttribute(Attribute.JUMP_STRENGTH);
        if (jump != null) {
            jump.removeModifier(lockKey());
            if (on) jump.addTransientModifier(new AttributeModifier(lockKey(), -1, AttributeModifier.Operation.ADD_SCALAR));
        }
    }

    /** The player got hurt: they can move again (never stuck in front of a monster). */
    void release() {
        released = true;
        if (locked) { locked = false; hold(false); }
    }

    /**
     * Keeps a locked player's view on the wall: when the crosshair leaves it, the view turns back
     * to the nearest point on it, a little inside the edge.
     */
    private void clampLook() {
        if (cx >= 0 || corner == null) return;
        Location eye = player.getEyeLocation();
        Vector e = eye.toVector(), l = eye.getDirection();
        double w = cols * k, h = rows * k, inset = Math.min(0.15, Math.min(w, h) / 4);
        double denom = l.dot(dir);
        double u = w / 2, v = h / 2;
        if (denom > 1e-3) {
            Vector p = e.clone().add(l.multiply(corner.clone().subtract(e).dot(dir) / denom)).subtract(corner);
            u = Math.max(inset, Math.min(w - inset, p.dot(right)));
            v = Math.max(inset, Math.min(h - inset, -p.dot(up)));
        }
        Vector to = corner.clone().add(right.clone().multiply(u)).subtract(up.clone().multiply(v)).subtract(e);
        float yaw = (float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
        float pitch = (float) -Math.toDegrees(Math.atan2(to.getY(), Math.hypot(to.getX(), to.getZ())));
        player.setRotation(yaw, pitch);
    }

    // ── Room in the world ─────────────────────────────────────────────────

    /** Whether other panels must keep out of this one: up in the world (not a HUD panel or a name tag). */
    boolean solid() {
        return shown && !closing && corner != null && right != null && dir != null && !isHud()
            && !(board != null && board.startsWith(OpenUIPlugin.TAGS));
    }

    /** Size in blocks across and down. */
    private double wide() { return cols * (following() || free() ? k : 1); }
    private double tall() { return rows * (following() || free() ? k : 1); }

    /** The panel's facing (toward the viewer) as a unit vector. */
    private Vector normal() { return right.clone().crossProduct(up).normalize(); }

    /** Whether the line from a to b passes through this panel (a board between the eyes and a menu). */
    boolean crosses(Vector a, Vector b) {
        Vector n = normal();
        double da = a.clone().subtract(corner).dot(n), db = b.clone().subtract(corner).dot(n);
        if (da * db > 0 || da == db) return false;
        Vector p = a.clone().add(b.clone().subtract(a).multiply(da / (da - db))).subtract(corner);
        double u = p.dot(right), v = -p.dot(up);
        return u >= 0 && u <= wide() && v >= 0 && v <= tall();
    }

    /** Whether a point is inside this panel's slab of space, margin blocks around it. */
    boolean near(Vector q, double margin) {
        Vector p = q.clone().subtract(corner);
        if (Math.abs(p.dot(normal())) > margin) return false;
        double u = p.dot(right), v = -p.dot(up);
        return u >= -margin && u <= wide() + margin && v >= -margin && v <= tall() + margin;
    }

    /** Which side of its NPC a speech bubble stands on, as the player sees it: 1 right, -1 left. */
    private int sideSign = 1;

    /**
     * A speech bubble d blocks from the eyes, beside its NPC as the player sees it: just right
     * (s = 1) or left (s = -1) of them, its tail pointing at their face, turned and leaned to face
     * the eyes. Sets the wall's scale and plane; returns its top-left corner.
     */
    private Location bubble(Location n, Vector eyeAt, double near, double reading, double d, Vector toNpc, Vector side, int s) {
        dir = toNpc.clone();
        right = side.clone();
        // As big as it is at reading distance, to the eye, wherever it stands. In steps, so the
        // wall is not redrawn for every small step the player takes.
        k = Math.round((float) Math.max(0.1, scale * d / reading) * 50) / 50f;
        double eye = eyeAt.getY(), f = near > 0.3 ? d / near : 1;
        // Beside the NPC as the player sees it: the bubble stands just next to them, its tail
        // pointing at their face; the NPC stays in full view.
        Vector flatEye = eyeAt.clone().setY(0);
        Vector at = flatEye.clone().add(n.toVector().setY(0).subtract(flatEye).multiply(f));
        double body = (pivot.getWidth() / 2 + 0.12) * f;
        // NPC and wall together within about 60° of the view: the bubble on it, about 35° wide.
        k = Math.min(k, Math.round((float) Math.max(0.1, (1.2 * d - body) / cols) * 50) / 50f);
        // And not taller than about 40° of the view, so it never fills the screen.
        double drawn = result == null ? H : Math.max(PX, result.contentBottom() - result.contentTop());
        k = Math.min(k, Math.round((float) Math.max(0.1, 0.72 * d / (drawn * zoom / PX)) * 50) / 50f);
        double w = cols * k;
        Vector mid = at.add(right.clone().multiply(s * (body + 24.0 / PX * k * zoom + w / 2)));
        double face = n.getY() + pivot.getHeight() * 0.85, faceY = eye + (face - eye) * f;
        // Where the drawing is on the wall (a bubble leaves the rest empty), in pixels.
        double top = result == null ? H - PX : result.contentTop(), bottom = result == null ? H : result.contentBottom();
        // The tail sits about 52 pixels over the bubble's bottom: there, at the face.
        topY = faceY + (bottom - 52) / PX * k * zoom;
        // All of it in view: its top within an easy glance up, its bottom over the hotbar.
        topY = Math.min(topY, eye + 0.45 * d + top / PX * k * zoom);
        topY = Math.max(topY, eye - 0.55 * d + bottom / PX * k * zoom);
        // Turned (and leaned) to face the eyes from where it stands: read head-on, not at a slant.
        double hh = rows * k;
        Vector c = mid.clone().setY(topY - hh / 2);
        Vector[] ax = axes(c, eyeAt);
        right = ax[0];
        up = ax[1];
        dir = ax[2].clone().multiply(-1);
        corner = c.clone().subtract(right.clone().multiply(w / 2)).add(up.clone().multiply(hh / 2));
        plane = corner.dot(dir);
        leftEdge = corner.dot(right);
        center = c.toLocation(world);
        Vector nn = ax[2];
        return corner.toLocation(world, (float) Math.toDegrees(Math.atan2(-nn.getX(), nn.getZ())),
            (float) -Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, nn.getY())))));
    }

    private float lastYaw, lastK;
    private Location lastTl = new Location(null, 0, 0, 0);

    /** The blocks the wall covers (one frame each), while it hangs. */
    private List<MapWall.Frame> frames = List.of();

    /** Whether the wall hangs within a block of (x, y, z). */
    boolean near(World w, int x, int y, int z) {
        if (!shown || w != world) return false;
        for (MapWall.Frame f : frames) if (Math.abs(f.x() - x) <= 1 && Math.abs(f.y() - y) <= 1 && Math.abs(f.z() - z) <= 1) return true;
        return false;
    }

    /** Block coordinate of the wall along its direction (to keep walls from overlapping). */
    private int depth;
    /** The board this wall shows, or null. */
    final String board;
    private final Backend backend;
    private Session session;
    private Element tree;
    private boolean streaming;

    // Placement
    private boolean shown;
    private World world;
    private Vector dir, right;
    /** Up along the panel (straight up unless a free wall leans back to face the eyes) and its top-left corner. */
    private Vector up = new Vector(0, 1, 0), corner;
    private double plane, leftEdge, topY;
    private Location center;

    // What is shown
    private Painter.Result result;
    private int page;
    private String hover;
    private Ui.Field focus;
    private int cx = -1, cy = -1;
    private boolean dirty = true, cursorDirty = true;
    /** Where the last paint failed, so the same failure is logged once. */
    private String failed;
    private int reveal = Integer.MAX_VALUE;
    private boolean typing;
    private long ticks;
    private ScheduledTask task;
    private long lastClick, lastClickTick = -10;
    private boolean pinned; // test hook: cursor set by command, not by the look ray
    private boolean closing;

    Wall(OpenUIPlugin plugin, Player player, int cols, int rows, Anchor anchor, String board, Backend backend) {
        this.plugin = plugin;
        this.player = player;
        this.cols = cols;
        this.rows = rows;
        this.anchor = anchor;
        this.board = board;
        this.backend = backend;
        this.W = cols * PX;
        this.H = rows * PX;
    }

    boolean owns(int entityId) { return shown && backend.owns(entityId); }

    boolean focused() { return focus != null; }

    /** True while the player's crosshair is on this wall. */
    boolean aimed() { return shown && cx >= 0 && !closing; }

    /** How far from the eye the look ray meets the wall (blocks), while aimed. */
    private double aimT = Double.MAX_VALUE;

    double aimDistance() { return aimed() ? aimT : Double.MAX_VALUE; }

    boolean shown() { return shown; }

    /** A board view stays while the player is near; personal and NPC walls (board "@…") close when they walk away. */
    boolean fixed() { return board != null && !board.startsWith("@"); }

    Session session() { return session; }

    /** An NPC's wall: its dialogs type themselves out with a voice. */
    private boolean talks() { return OpenUIPlugin.NPC.equals(board); }

    private String lastSaid;

    /** The text of the first Dialog in a tree (what the NPC is saying), or null. */
    private static String said(Object node) {
        if (node instanceof Element e) {
            if (e.typeName.equals("Dialog")) return String.valueOf(e.props.get("text"));
            for (Object v : e.props.values()) {
                String s = said(v);
                if (s != null) return s;
            }
        } else if (node instanceof List<?> l) {
            for (Object o : l) {
                String s = said(o);
                if (s != null) return s;
            }
        }
        return null;
    }

    // ── Showing a program ─────────────────────────────────────────────────

    /** Shows a session's current tree (called by Session.show). */
    void render(Session s, Element tree, boolean streaming) {
        if (closing) return;
        if (s != session) {
            session = s;
            page = 0;
            focus = null;
            typing = false;
            reveal = Integer.MAX_VALUE;
        }
        if (streaming && !typing && (this.tree == null || !this.streaming)) {
            // A fresh answer types itself in.
            typing = true;
            reveal = 0;
        }
        if (talks() && !streaming) {
            // An NPC says something new: it types out, syllable by syllable.
            String said = said(tree);
            if (said != null && !said.equals(lastSaid) && plugin.prefs.on(player, "typing")) {
                typing = true;
                reveal = 0;
            }
            lastSaid = said;
        }
        if (isHud() && tree != null) {
            // An "auto" sidebar pops up when what it shows changes (coins, a quest step).
            String content = tree.toString();
            if (lastContent != null && !content.equals(lastContent)) { peek(); missed = covered; }
            lastContent = content;
        }
        // A new answer starts at the reading size again (see shrink), whatever the last screen had.
        if (streaming && !this.streaming && !zooms() && shown) zoomTo(readingZoom());
        this.tree = tree;
        this.streaming = streaming;
        options(tree);
        if (!shown && !spawn()) return;
        dirty = true;
        update();
    }

    /** Whether a personal wall with its middle column at bx/bz and its top row at topRow hangs in open air. */
    private boolean free(int bx, int bz, int topRow, int dx, int dz) {
        World w = player.getWorld();
        int half = (cols - 1) / 2;
        for (int j = 0; j < rows; j++)
            for (int i = 0; i < cols; i++) {
                int off = i - half;
                if (!w.getBlockAt(bx - dz * off, topRow - j, bz + dx * off).isPassable()) return false;
            }
        return true;
    }

    private boolean spawn() {
        Location eye = player.getEyeLocation();
        if (isHud()) {
            world = player.getWorld();
            frames = List.of();
            center = null;
            org.joml.Vector3f at = hudCorner();
            hudY = at.y;
            corner = new Vector(at.x, at.y, at.z);
            if (!backend.open(new Place(player, world, List.of(), 2, new Vector(0, 0, 1), new Vector(-1, 0, 0), player.getLocation(), cols, rows, 0, k, false, false, at))) return false;
            shown = true;
            task = player.getScheduler().runAtFixedRate(plugin, t -> tick(), null, 1, 1);
            return true;
        }
        int dx, dz, bx, bz, topRow;
        if (anchor != null) {
            if (player.getWorld() != anchor.world) return false;
            dx = anchor.dx;
            dz = anchor.dz;
            bx = anchor.x;
            bz = anchor.z;
            topRow = anchor.topRow;
        } else {
            int q = Math.floorMod(Math.round(eye.getYaw() / 90f), 4); // 0 south, 1 west, 2 north, 3 east
            dx = q == 1 ? -1 : q == 3 ? 1 : 0;
            dz = q == 0 ? 1 : q == 2 ? -1 : 0;
            int distance = Math.max(2, plugin.getConfig().getInt("map-screen.distance", 3));
            // Never inside another wall of this player facing the same way (a board): hang in front of it.
            int here = eye.getBlockX() * dx + eye.getBlockZ() * dz;
            for (Wall o : plugin.wallsOf(player)) {
                if (o == this || !o.shown || o.following() || o.dir == null || o.dir.getBlockX() != dx || o.dir.getBlockZ() != dz) continue;
                int ahead = o.depth - here;
                if (ahead >= 1 && ahead <= distance) distance = Math.max(1, ahead - 1);
            }
            // Never into the ground or a wall: lift it over steps and slabs, or hang it closer.
            int ex = eye.getBlockX(), ez = eye.getBlockZ(), ey = eye.getBlockY() + rows / 2;
            int[] spot = null;
            // As low as it can hang (eye height first), then as far as it can.
            for (int lift = 0; lift <= 3 && spot == null; lift++)
                for (int d = distance; d >= Math.min(2, distance) && spot == null; d--)
                    if (free(ex + dx * d, ez + dz * d, ey + lift, dx, dz)) spot = new int[]{d, lift};
            if (spot == null) spot = new int[]{distance, 0};
            bx = ex + dx * spot[0];
            bz = ez + dz * spot[0];
            topRow = ey + spot[1];
        }
        dir = new Vector(dx, 0, dz);
        right = new Vector(-dz, 0, dx);
        depth = bx * dx + bz * dz;
        // The frames face back at the viewer: 2 north, 3 south, 4 west, 5 east.
        int facing = dz == 1 ? 2 : dz == -1 ? 3 : dx == 1 ? 4 : 5;
        int half = (cols - 1) / 2;
        int firstId = free() ? 0 : MapWall.allocate(cols * rows);
        frames = new ArrayList<>();
        for (int j = 0; j < rows; j++) {
            for (int i = 0; i < cols; i++) {
                int off = i - half;
                int id = firstId + j * cols + i;
                frames.add(new MapWall.Frame(bx + right.getBlockX() * off, topRow - j, bz + right.getBlockZ() * off, id, id));
            }
        }
        world = anchor != null ? anchor.world : player.getWorld();
        // The map surface sits 1/16 block in front of the block face the frame hangs on.
        Vector blockCenter = new Vector(bx + 0.5, 0, bz + 0.5);
        plane = blockCenter.dot(dir) + 0.4375;
        MapWall.Frame first = frames.getFirst();
        leftEdge = new Vector(first.x() + 0.5, 0, first.z() + 0.5).dot(right) - 0.5;
        topY = topRow + 1;
        Vector mid = blockCenter.clone().add(dir.clone().multiply(0.4375)).add(right.clone().multiply(cols / 2.0 - half - 0.5));
        mid.setY(topY - rows / 2.0);
        center = mid.toLocation(world);
        // Top-left corner of the panel, on the plane.
        Vector tl = dir.clone().multiply(plane).add(right.clone().multiply(leftEdge));
        tl.setY(topY);
        float faceYaw = (float) Math.toDegrees(Math.atan2(dx, -dz)); // the panel faces back at the viewer
        Location topLeft = tl.toLocation(world, faceYaw, 0);
        corner = tl;
        up = new Vector(0, 1, 0);
        if (free()) {
            frames = List.of();
            topLeft = floating();
        } else if (following()) {
            topLeft = orbit();
            lastYaw = topLeft.getYaw();
            lastK = k;
            lastTl = topLeft;
            if (talking()) {
                // A bubble beside its NPC: unless the NPC's face and the whole bubble are already
                // well in view, the player turns to look between them.
                double top = result == null ? H - PX : result.contentTop(), bottom = result == null ? H : result.contentBottom();
                Location np = pivot.getLocation();
                List<Vector> pts = new ArrayList<>(List.of(np.toVector().setY(np.getY() + pivot.getHeight() * 0.85)));
                for (double u : new double[]{0, cols * k})
                    for (double v : new double[]{top, bottom})
                        pts.add(corner.clone().add(right.clone().multiply(u)).subtract(up.clone().multiply(v / PX * k * zoom)));
                double minY = 1e9, maxY = -1e9, minP = 1e9, maxP = -1e9;
                for (Vector q : pts) {
                    Vector to = q.subtract(eye.toVector());
                    double yaw = ((Math.toDegrees(Math.atan2(-to.getX(), to.getZ())) - eye.getYaw()) % 360 + 540) % 360 - 180;
                    double pitch = -Math.toDegrees(Math.atan2(to.getY(), Math.hypot(to.getX(), to.getZ())));
                    minY = Math.min(minY, yaw); maxY = Math.max(maxY, yaw);
                    minP = Math.min(minP, pitch); maxP = Math.max(maxP, pitch);
                }
                if (minY < -34 || maxY > 34 || minP - eye.getPitch() < -24 || maxP - eye.getPitch() > 24)
                    player.setRotation((float) (eye.getYaw() + (minY + maxY) / 2), (float) Math.max(-60, Math.min(60, (minP + maxP) / 2)));
            }
        }
        // A wall that moves catches clicks without frames (they only hang on block faces): by the arm swing.
        List<MapWall.Frame> catchers = following() || free() ? List.of() : frames;
        if (!backend.open(new Place(player, world, catchers, facing, dir, right, topLeft, cols, rows, topLeft.getYaw(), unit(), !following(), !passive(), null))) return false;
        shown = true;
        away = 0;
        boolean turned = free() && Math.toDegrees(center.toVector().subtract(eye.toVector()).angle(eye.getDirection())) > 25;
        if (turned || anchor == null && !free()) {
            // Face the wall.
            Vector to = center.toVector().subtract(eye.toVector());
            float pitch = (float) -Math.toDegrees(Math.atan2(to.getY(), Math.hypot(to.getX(), to.getZ())));
            float yaw = (float) Math.toDegrees(free() ? Math.atan2(-to.getX(), to.getZ()) : Math.atan2(-dx, dz));
            player.setRotation(yaw, pitch);
        }
        task = player.getScheduler().runAtFixedRate(plugin, t -> tick(), null, 1, 1);
        return true;
    }

    /** Takes the wall down; animated, it plays the theme's close animation first. */
    void close(boolean animated) {
        if (!shown || closing) return;
        closing = true;
        focus = null;
        freeAt = null;
        if (locked) { locked = false; hold(false); }
        Runnable done = () -> {
            if (task != null) task.cancel();
            task = null;
            shown = false;
        };
        // Offline: no animation, but the entities still go (they would stay in the world).
        backend.close(animated && player.isOnline(), done);
    }

    /** Close was clicked, or the program raised a Close event. */
    void closeRequested() {
        plugin.closeScreen(this);
    }

    /** How far the player may walk away before the wall closes: a talk with an NPC ends sooner. */
    private double reach() {
        if (following() && talking()) return option("closeDistance", Math.max(3, plugin.getConfig().getDouble("npc-wall.close-distance", 6)), 2, 32);
        return free() ? option("closeDistance", 12 + Math.max(cols, rows) * k, 2, 64) : 12;
    }

    /**
     * The root Screen's options: how big the wall is and how it behaves, set by the screen itself.
     * width/height (maps): an NPC wall takes them any time; a personal wall when it opens (one that
     * is up is put up again at the new size); boards keep the size they were placed with. zoom
     * (boards), scale, distance and closeDistance (NPC walls).
     */
    private java.util.Map<?, ?> options = java.util.Map.of();

    /** The look of this wall: the screen's own (options.theme), else the player's, else the server's. */
    Theme theme() {
        return plugin.theme(options.get("theme") instanceof String s && !s.isBlank() ? s : plugin.themeOf(player));
    }

    /** An NPC wall at the config's size (no oui-size tag): a whole screen gets menu size. */
    boolean roomy;

    private double option(String key, double fallback, double min, double max) {
        return options.get(key) instanceof Number n ? Math.max(min, Math.min(max, n.doubleValue())) : fallback;
    }

    /** The gear button on the player's own menus opens their settings (not on the settings themselves). */
    private String gear() {
        if (board != null || isHud() || session == null || required()) return null;
        String screen = plugin.settingsScreen();
        return session.source.equals("screen:" + screen) ? null : screen;
    }

    /** Puts the wall up again if the player's settings changed its size. */
    void resize() {
        // A new spot too: a bigger wall stands farther away, so it still fits the view.
        freeAt = null;
        options(tree);
        dirty = true;
    }

    private void options(Element tree) {
        options = tree != null && "Screen".equals(tree.typeName) && tree.props.get("options") instanceof java.util.Map<?, ?> m ? m : java.util.Map.of();
        backend.theme(theme());
        boolean resize = false;
        if (isHud()) {
            // Blocks per map at that depth: at 0.13 a wall pixel is about 1.3 screen pixels at 720p (text stays readable).
            float sc = (float) option("scale", 0.13, 0.02, 0.4);
            if (sc != scale) { scale = k = sc; resize = true; }
        } else if (free()) {
            // Any size: a small note or a huge screen (width/height in maps, scale in blocks per map).
            // The player's text size is a zoom (see readingZoom), not a bigger wall: a bigger wall
            // only opens farther away and looks the same.
            float sc = (float) option("scale", plugin.getConfig().getDouble("map-screen.scale", 0.7), 0.25, 3);
            if (sc != scale) { scale = k = sc; resize = true; }
        } else if (options.get("scale") instanceof Number n && following()) {
            float sc = (float) Math.max(0.3, Math.min(1.5, n.doubleValue()));
            if (sc != scale) scale(sc);
        }
        if (!following() && anchor != null) return;
        int dc = free() ? plugin.columns() : cols, dr = free() ? plugin.rows() : rows;
        // An NPC with no size of its own that shows a whole screen (not a talk): menu size, not a dialog's 4x2 in six pages.
        if (roomy && following() && tree != null && "Screen".equals(tree.typeName) && !(tree.props.get("style") instanceof String st && !st.equals("page"))) { dc = Math.max(dc, plugin.columns()); dr = Math.max(dr, plugin.rows()); }
        int c = (int) option("width", dc, 1, free() || isHud() ? 16 : 8), r = (int) option("height", dr, 1, free() || isHud() ? 10 : 6);
        if (c == cols && r == rows && !resize) return;
        cols = c;
        rows = r;
        W = c * PX;
        H = r * PX;
        dirty = true;
        if (shown && !following() && backend.zoomable()) {
            // A personal wall hangs on block frames: put it up again at the new size.
            if (task != null) task.cancel();
            task = null;
            backend.close(false, () -> {});
            shown = false;
        }
    }

    // ── Tick ──────────────────────────────────────────────────────────────

    private void tick() {
        if (!shown) return;
        if (isHud()) {
            ticks++;
            // A panel that stays (not a toast) folds away while the menu is open or the player
            // looks at a board close by: it would cover them. It comes back after.
            // It also goes away during a talk (it would cover the speech bubble), and a sidebar
            // the player set to "auto" only shows for a few seconds after it changed.
            boolean auto = OpenUIPlugin.HUD.equals(board) && ticks % 10 == 0 ? "auto".equals(plugin.prefs.get(player, "sidebar")) : this.auto;
            this.auto = auto;
            // A toast has a duration (4 s unless its screen says otherwise; without one it would never go and block the queue).
            double duration = options.get("duration") instanceof Number n ? n.doubleValue() : OpenUIPlugin.TOAST.equals(board) ? 4 : -1;
            // (inTalk, not talkingTo: that one keeps the last NPC after the talk, and the sidebar would never come back.)
            boolean busy = plugin.menuOpen(player) || plugin.aimsAtWall(player, 6) || plugin.inTalk(player);
            if (missed && !busy) { missed = false; peek(); }
            boolean cover = duration < 0 && (busy || auto && ticks > peekUntil);
            // Back only once nothing has been in front for a moment (no blinking while looking around).
            if (cover) clearTicks = 0;
            else if (covered && ++clearTicks < 10) cover = true;
            if (cover != covered) {
                covered = cover;
                backend.hidden(cover);
                if (!cover) dirty = true;
            }
            if (covered) { backend.tick(ticks, false); return; }
            // A toast goes by itself.
            if (!closing && duration >= 0 && ticks > duration * 20) { plugin.closeScreen(this); return; }
            if (typing) {
                int total = result == null ? 0 : result.total();
                if (reveal < total) reveal += Math.max(3, (total - reveal) / 10);
                else if (!streaming) { typing = false; reveal = Integer.MAX_VALUE; }
                dirty = true;
            }
            if (streaming && ticks % 8 == 0) dirty = true;
            update();
            backend.tick(ticks, true);
            return;
        }
        if (!closing && !fixed()) {
            // (Or the NPC it belongs to is: killed, removed, unloaded.)
            boolean gone = !player.isOnline() || player.getWorld() != world || pivot != null && !pivot.isValid();
            // (An NPC taken to another world is far too: measuring across worlds would throw every tick.)
            boolean far = !gone && (following() && pivot.getWorld() != player.getWorld()
                || player.getLocation().distanceSquared(following() ? pivot.getLocation() : center) > reach() * reach());
            // A wall that follows comes back in front of the player instead.
            if (far && free() && follows()) replace();
            else if (gone || far) {
                plugin.closeScreen(this);
                return;
            }
        }
        ticks++;
        if (free() && !closing && center != null) {
            // Looked away from it (its middle out of sight for half a second): it goes, or one
            // that follows comes back where the player looks.
            Location eye = player.getEyeLocation();
            Vector to = center.toVector().subtract(eye.toVector());
            double off = Math.toDegrees(to.angle(eye.getDirection()));
            // Walked around it (its back to the eyes) counts as looking away too.
            boolean behind = corner != null && eye.toVector().subtract(corner).dot(dir) > 0;
            if (!locked && (off > option("hideAngle", follows() ? 45 : 60, 30, 180) || behind)) {
                if (++away > 10) {
                    away = 0;
                    if (!follows()) { plugin.closeScreen(this); return; }
                    replace();
                }
            } else away = 0;
            // Something came between it and the eyes, or it would cut through a block or another
            // panel from where the player stands now (they walked, a door closed, someone stepped
            // in): it moves to a clear spot rather than clip. Checked twice a second; it has to
            // stay blocked for a moment, so a player walking past doesn't make it jump.
            if (ticks % 10 == 0) {
                if (!clear(center.toVector(), eye.toVector(), cols * k, rows * k)) {
                    if (++blocked >= 2) { blocked = 0; replace(); }
                } else blocked = 0;
            }
            lock();
        }
        if (following() && !closing && ticks % 2 == 0) {
            if (!pivot.isValid()) { plugin.closeScreen(this); return; }
            Location tl = orbit();
            float turn = Math.abs(tl.getYaw() - lastYaw);
            boolean resized = k != lastK;
            if (resized) {
                lastK = k;
                backend.rescale(unit());
            }
            if (resized || Math.min(turn, 360 - turn) > (passive() ? 4f : 1.5f) || tl.toVector().distanceSquared(lastTl.toVector()) > 0.01) {
                lastYaw = tl.getYaw();
                lastTl = tl;
                backend.move(tl);
            }
        }
        if (!pinned && !closing && !passive()) look();
        if (locked) clampLook();
        if (typing) {
            int total = result == null ? 0 : result.total();
            if (reveal < total) {
                reveal += talks() && !streaming ? 2 : Math.max(3, (total - reveal) / 10);
                if (talks() && ticks % 3 == 0 && plugin.prefs.on(player, "sounds")) Npcs.blip(player);
            }
            else if (!streaming) { typing = false; reveal = Integer.MAX_VALUE; }
            dirty = true;
        }
        if (streaming && ticks % 8 == 0) dirty = true; // caret blink
        update();
        backend.tick(ticks, cx >= 0 || anchor == null);
    }

    /** Cursor from the look ray; hover follows the cursor. */
    private void look() {
        Location eye = player.getEyeLocation();
        Vector e = eye.toVector(), l = eye.getDirection();
        double denom = l.dot(dir);
        int nx = -1, ny = -1;
        if (denom > 1e-3 && player.getWorld() == world) {
            double t = corner.clone().subtract(e).dot(dir) / denom;
            if (t > 0 && t < 48) {
                Vector p = e.clone().add(l.multiply(t)).subtract(corner);
                double u = p.dot(right), v = -p.dot(up);
                double px = PX / unit();
                int x = (int) Math.floor(u * px), y = (int) Math.floor(v * px);
                if (x >= 0 && y >= 0 && x < cw() && y < ch()) { nx = x; ny = y; aimT = t; }
            }
        }
        moveCursor(nx, ny);
    }

    private void moveCursor(int x, int y) {
        if (x == cx && y == cy) return;
        cx = x;
        cy = y;
        cursorDirty = true;
        Painter.Hit h = hitAt(x, y);
        String key = h == null ? null : h.key();
        if (!Objects.equals(key, hover)) {
            hover = key;
            dirty = true;
        }
    }

    private Painter.Hit hitAt(int x, int y) {
        if (result == null || x < 0) return null;
        List<Painter.Hit> hits = result.hits();
        for (int i = hits.size() - 1; i >= 0; i--) if (hits.get(i).contains(x, y)) return hits.get(i);
        return null;
    }

    private void update() {
        if (!shown || closing) return;
        boolean paint = dirty, cursor = dirty || cursorDirty;
        dirty = cursorDirty = false; // first: a paint that throws must not come back every tick
        try {
            if (paint) repaint();
            if (cursor || dirty) backend.cursor(cx, cy, hitAt(cx, cy));
        } catch (RuntimeException | StackOverflowError e) {
            String at = e.getStackTrace().length > 0 ? " at " + e.getStackTrace()[0] : "";
            if (!at.equals(failed)) plugin.getLogger().warning("could not paint a wall for " + player.getName() + ": " + e + (failed = at));
        }
    }

    /**
     * Zoom of a board on a backend that can scale: its pixels drawn bigger than 128 per block, so
     * a screen with little on it is not tiny text in a big empty wall (boards are read from a few
     * blocks away). Chosen for each new screen: the biggest that still fits it on one page.
     * Personal walls and speech bubbles take the zoom that makes their text the size the server
     * and the player asked for (see {@link #readingZoom}).
     */
    private float zoom = 1;
    private Element zoomed;
    private static final float[] ZOOMS = {1.4f, 1.2f, 1f};

    /**
     * How much of the view one wall pixel should cover (radians) at text-size 1: the 8-pixel font
     * then stands about 1.1° tall, a little bigger than chat at GUI scale 2. Below that the
     * Minecraft font gets hard to read at 720p.
     */
    private static final double PIXEL_ANGLE = Math.toRadians(0.1375);

    /**
     * The zoom that gives a personal wall or a speech bubble readable text: its pixels drawn so
     * big that they cover {@link #PIXEL_ANGLE} (times map-screen.text-size and the player's text
     * size) from where the player stands. The wall keeps its size in the view; bigger text means
     * fewer pixels on it, so more pages. Others: 1 (boards pick their own in {@link #fit}).
     */
    private float readingZoom() {
        double perPx; // radians one unzoomed pixel covers
        if (free()) {
            perPx = scale / PX / freeDistance();
        } else if (following() && talking()) {
            // A bubble looks the same size at any distance (see bubble()): as it does at reading
            // distance, where its width is capped to keep it and the NPC in view.
            double reading = option("distance", plugin.getConfig().getDouble("npc-wall.distance", 2.0), 1.5, 8);
            double body = pivot.getWidth() / 2 + 0.12;
            perPx = Math.min(scale, (1.2 * reading - body) / cols) / PX / reading;
        } else return 1;
        double want = PIXEL_ANGLE * plugin.getConfig().getDouble("map-screen.text-size", 1.0) * plugin.prefs.textScale(player);
        return Math.round((float) Math.max(1, Math.min(2.2, want / perPx)) * 20) / 20f;
    }

    /** Blocks per map right now: an NPC's or a free wall's scale, a board's zoom. */
    private float unit() { return following() || free() ? k * zoom : zoom; }

    /** Whether the wall zooms its content: boards, and an NPC's wall beside them (not a speech bubble). */
    private boolean zooms() { return board != null && backend.zoomable() && (following() ? !talking() : anchor != null); }

    /** Wall pixels across and down (fewer when zoomed in). */
    private int cw() { return Math.round(W / zoom); }
    private int ch() { return Math.round(H / zoom); }

    private Painter painter(Surface surface, Painter.State state, int w, int h) {
        Session s = session;
        Theme th = theme();
        backend.theme(th);
        return new Painter(th, surface, plugin.components(),
            s == null ? (f, n) -> null : s::fieldValue, s == null ? java.util.Map.of() : s.fieldErrors(), w, h, state).gear(gear()).back(s == null ? null : s.back).closable(!required()).speaker(following() && talking() ? (sideSign > 0 ? Painter.SIDE : Painter.SIDE_R) : speaker);
    }

    /** Picks the zoom for a new screen (not while an answer streams in: it would keep changing). */
    private void fit() {
        if (!zooms()) {
            float want = readingZoom();
            if (want == 1 || tree == null) { zoomTo(want); return; }
            // Measured once per new screen (not per typewriter frame, not mid-stream).
            if (streaming) { shrink(want); return; }
            if (zoomed == tree && wanted == want) return;
            zoomed = tree;
            wanted = want;
            zoomTo(readable(want));
            return;
        }
        if (zoomed == tree || streaming || tree == null) return;
        zoomed = tree;
        float max = (float) plugin.getConfig().getDouble("map-screen.max-zoom", 1.4);
        float best = 1;
        if (options.get("zoom") instanceof Number n) { best = (float) Math.max(1, Math.min(2, n.doubleValue())); max = 0; }
        Painter.State full = new Painter.State(0, null, null, false, Integer.MAX_VALUE, false);
        // The biggest zoom that keeps everything on one spread, without cutting a card in two
        // (a list's last line alone at the top of the other column reads as a glitch).
        // A screen too big for one spread anyway pages either way: then the biggest zoom that
        // cuts no card (a few more pages beat text too small to read from where people stand).
        float fits = 0, clean = 0, paged = 0;
        for (float z : ZOOMS) {
            if (z > max + 1e-3) continue;
            int w = Math.round(W / z), h = Math.round(H / z);
            Painter p = painter(backend.surface(w, h), full, w, h);
            int spreads = p.render(tree).spreads();
            if (spreads != 1) {
                if (paged == 0 && p.cuts == 0 && spreads <= 4) paged = z;
                continue;
            }
            if (fits == 0) fits = z;
            if (p.cuts == 0) { clean = z; break; }
        }
        if (clean > 0) best = clean;
        else if (fits > 0) best = fits;
        else if (paged > 0) best = paged;
        else if (max >= 1) best = Math.min(max, 1.2f);
        if (best != zoom) {
            zoom = best;
            page = 0;
            backend.rescale(unit());
        }
    }

    /**
     * While an answer streams in, the wall only ever zooms out: as far as {@link #readable} would
     * for what is there so far. So the screen stays in view while it grows (it would otherwise run
     * on to pages nobody is looking at), in a few small steps instead of one jump at the end.
     */
    private void shrink(float want) {
        if (tree == null || shrunk == tree) return;
        shrunk = tree;
        Painter.State full = new Painter.State(0, null, null, false, Integer.MAX_VALUE, false);
        Painter p = painter(backend.surface(cw(), ch()), full, cw(), ch());
        if (p.render(tree).spreads() <= 1 && !p.overflow) return;
        float z = readable(want);
        if (z < zoom - 1e-3f) { zoom = z; backend.rescale(unit()); }
    }

    private Element shrunk;

    /** The reading zoom the last screen was measured for. */
    private float wanted;

    private void zoomTo(float z) {
        if (z == zoom) return;
        zoom = z;
        page = 0;
        backend.rescale(unit());
    }

    /**
     * The zoom a personal wall or bubble shows this screen at: the reading zoom, a little less
     * (down to 80%) if that fits it on one page, and less again only if something would run off
     * the wall (a card taller than the wall: paging can't help). More pages beat small text.
     */
    private float readable(float want) {
        Painter.State full = new Painter.State(0, null, null, false, Integer.MAX_VALUE, false);
        float fallback = 1, whole = 0;
        boolean found = false;
        int fewest = Integer.MAX_VALUE, fewestWhole = Integer.MAX_VALUE;
        for (float z = want; z >= 1 - 1e-3f; z = Math.round((z - 0.05f) * 100) / 100f) {
            if (found && z < want * 0.8f - 1e-3f) break;
            int w = Math.round(W / z), h = Math.round(H / z);
            Painter p = painter(backend.surface(w, h), full, w, h);
            Painter.Result r = p.render(tree);
            if (p.overflow) continue;
            // Paging anyway: the biggest text with the fewest pages, within 10% of the size
            // wanted (a page of empty air for want of a few pixels reads as a bug).
            if (!found || r.spreads() < fewest && z >= want * 0.9f - 1e-3f) { fallback = z; fewest = r.spreads(); }
            // The same among layouts that cut no card in two (its half in the next column reads as a second card).
            if (p.cuts == 0 && (whole == 0 || r.spreads() < fewestWhole && z >= want * 0.9f - 1e-3f)) { whole = z; fewestWhole = r.spreads(); }
            found = true;
            if (r.spreads() == 1 && p.cuts == 0 && z >= want * 0.8f - 1e-3f) return z;
        }
        return whole > 0 ? whole : fallback;
    }

    private void repaint() {
        fit();
        Painter.State state = new Painter.State(page, hover, focus == null ? null : focus.id(),
            ticks / 8 % 2 == 0, reveal, streaming || typing);
        Surface surface = backend.surface(cw(), ch());
        Painter painter = painter(surface, state, cw(), ch());
        result = painter.render(tree);
        page = result.page();
        backend.show(surface, result);
        // The hit under a still cursor may have changed with the new layout.
        Painter.Hit h = hitAt(cx, cy);
        String key = h == null ? null : h.key();
        if (!java.util.Objects.equals(key, hover)) dirty = true; // drawn with the old hover: once more
        hover = key;
        // A focused field that is no longer on screen loses focus.
        if (focus != null && result.fields().stream().noneMatch(f -> f.id().equals(focus.id()))) focus = null;
    }

    /** Repaint with the same content, e.g. after fonts, a skin or the theme changed. */
    void refresh() {
        dirty = true;
        update();
    }

    // ── Input ─────────────────────────────────────────────────────────────

    /** A click (either mouse button) at the cursor. Several events of one click arrive together. */
    void click() {
        long now = System.currentTimeMillis();
        // Also by tick: one click's events can land a tick apart (one is handled a tick later),
        // and under lag that tick is longer than the 120 ms.
        if (now - lastClick < 120 || ticks - lastClickTick <= 1 || closing || backend.busy()) return;
        lastClick = now;
        lastClickTick = ticks;
        Painter.Hit h = hitAt(cx, cy);
        if (h == null || h.handler() == null) {
            if (focus != null) { focus = null; dirty = true; update(); }
            return;
        }
        if (plugin.prefs.on(player, "sounds")) player.playSound(Sound.sound(Key.key("ui.button.click"), Sound.Source.MASTER, 0.35f, 1.3f));
        Session s = session;
        if (s == null) return;
        if (!(h.handler() instanceof Painter.Focus)) focus = null;
        switch (h.handler()) {
            case Painter.Act a -> s.perform(a.action(), a.form(), a.label(), result.fields());
            case Painter.Toggle tg -> s.writeField(tg.field(), !Js.truthy(tg.field().initial()));
            case Painter.Pick pk -> s.writeField(pk.field(), pk.value());
            case Painter.Slide sl -> {
                double r = Math.max(0, Math.min(1, (cx - sl.x0()) / (double) Math.max(1, sl.x1() - sl.x0())));
                double v = sl.min() + Math.round(r * (sl.max() - sl.min()) / sl.step()) * sl.step();
                s.writeField(sl.field(), Math.max(sl.min(), Math.min(sl.max(), v)));
            }
            case Painter.Focus f -> {
                // One selected field per player: the next chat message goes to this one.
                for (Wall o : plugin.wallsOf(player)) if (o != this && o.focus != null) { o.focus = null; o.dirty = true; o.update(); }
                focus = f.field();
                player.sendActionBar(Component.text("Press T and type " + DisplayBackend.plain(f.field().label()) + " in chat", NamedTextColor.GOLD));
                dirty = true;
                update();
            }
            case Painter.Page pg -> turn(pg.delta());
            case Painter.Close c -> closeRequested();
            case Painter.Url u -> s.openUrl(u.url());
            // On a board or an NPC's wall that wall shows it (a Back button), else the personal wall.
            case Painter.Open o -> { if (board != null) plugin.openOn(this, o.screen()); else plugin.openScreen(player, o.screen(), false, 0, true); }
        }
    }

    /** Mouse wheel: fine-tunes a hovered slider, otherwise turns pages. */
    /** The wheel over this wall: moves a hovered Slider, else turns the page. Whether it did anything. */
    boolean wheel(int delta) {
        Painter.Hit h = hitAt(cx, cy);
        if (h != null && h.handler() instanceof Painter.Slide sl && session != null) {
            Object cur = sl.field().initial();
            double v = cur instanceof Number n ? n.doubleValue() : sl.min();
            session.writeField(sl.field(), Math.max(sl.min(), Math.min(sl.max(), v - Math.signum(delta) * sl.step())));
            return true;
        }
        return turn(delta > 0 ? 1 : -1);
    }

    private boolean turn(int delta) {
        int next = Math.max(0, Math.min(result == null ? 0 : result.spreads() - 1, page + delta));
        if (next == page) return false;
        page = next;
        if (plugin.prefs.on(player, "sounds")) player.playSound(Sound.sound(Key.key("item.book.page_turn"), Sound.Source.MASTER, 0.8f, 1f));
        dirty = true;
        update();
        return true;
    }

    /** A chat message while a text field is focused: it becomes the field's value. */
    void type(String text) {
        Ui.Field f = focus;
        focus = null;
        if (f == null || session == null) return;
        session.input(f, text);
        if (plugin.prefs.on(player, "sounds")) player.playSound(Sound.sound(Key.key("block.note_block.hat"), Sound.Source.MASTER, 0.6f, 1.4f));
        dirty = true;
        update();
    }

    // ── Test hooks ────────────────────────────────────────────────────────

    /** Puts the cursor at a pixel (it stays there until released with x &lt; 0) and optionally clicks. */
    String pointAt(int x, int y, boolean click) {
        pinned = x >= 0;
        moveCursor(x, y);
        update();
        Painter.Hit h = hitAt(x, y);
        String what = h == null ? "nothing" : h.handler() == null ? "tooltip " + h.tooltip() : h.handler().toString();
        if (click) { lastClick = 0; lastClickTick = -10; click(); }
        return (click ? "clicked " : "over ") + what;
    }

    /** Test hook: turns the player's view onto pixel x, y, so the real client's crosshair (and click) lands there. */
    String aimAt(int x, int y) {
        if (corner == null || isHud()) return "no place";
        double s = unit() / PX;
        Vector to = corner.clone().add(right.clone().multiply((x + 0.5) * s)).subtract(up.clone().multiply((y + 0.5) * s)).subtract(player.getEyeLocation().toVector());
        player.setRotation((float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ())), (float) -Math.toDegrees(Math.atan2(to.getY(), Math.hypot(to.getX(), to.getZ()))));
        pinned = false;
        return "aimed at " + x + "," + y;
    }

    void snapshot(Path file) throws IOException { backend.snapshot(file); }

    /** Test hook: the clickable spots, "x,y label" each (center of the hit box). */
    String hits() {
        if (result == null) return "no result";
        StringBuilder b = new StringBuilder();
        for (Painter.Hit h : result.hits()) {
            if (h.handler() == null) continue;
            String what = switch (h.handler()) {
                case Painter.Act a -> "act:" + a.label();
                case Painter.Pick p -> "pick:" + p.value();
                case Painter.Toggle t -> "toggle:" + t.field().name();
                case Painter.Page p -> "page:" + p.delta();
                case Painter.Close c -> "close";
                case Painter.Open o -> "open:" + o.screen();
                default -> h.handler().getClass().getSimpleName();
            };
            b.append(h.x() + h.w() / 2).append(',').append(h.y() + h.h() / 2).append(' ').append(what).append(" | ");
        }
        return b.toString();
    }

    String describe() {
        return (board == null ? "wall " : "board " + board + " ") + cols + "x" + rows + " at "
            + (center == null ? "-" : center.getBlockX() + "," + center.getBlockY() + "," + center.getBlockZ())
            + " dir " + dir + " cursor " + cx + "," + cy + " hover " + hover + " page " + page + "/" + (result == null ? 0 : result.spreads())
            + " hits " + (result == null ? 0 : result.hits().size()) + " focus " + (focus == null ? "-" : focus.id())
            + String.format(java.util.Locale.ROOT, " k %.2f zoom %.2f px %dx%d eyes %.2f%s", k, zoom, cw(), ch(),
                center == null ? -1 : center.distance(player.getEyeLocation()), locked ? " locked" : "") + (typing ? " typing " + reveal + "/" + (result == null ? 0 : result.total()) : "") + " ticks " + ticks + " " + backend;
    }
}
