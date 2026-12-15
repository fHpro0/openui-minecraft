package dev.oui.demo;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Wall;

import java.util.List;
import java.util.Map;

/**
 * The hub the demo builds itself when the Mini Hub map is not there: a small floating plaza at
 * the map's coordinates (lifted when terrain is in the way), so the configured spawn, NPCs and
 * boards fit both. A patterned floor with a raised centre under the spawn, a railing all round,
 * a wall behind the welcome board and one behind the poll board, a pier east for Lio's ferry,
 * a marked pad under every NPC and lights. Nothing over the floor near the NPCs, where their
 * walls open.
 */
final class Plaza {

    /** The map's floor: players stand at y 43, on the raised centre at 43.5. */
    static final int FLOOR = 42;
    /** The footprint (map coordinates), an octagon; the pier runs east from it. */
    private static final int X0 = -14, X1 = 6, Z0 = -6, Z1 = 10, CUT = 3, CX = -4, CZ = 1;
    private static final int PIER_X1 = 13, PIER_Z0 = -1, PIER_Z1 = 3;
    private static final Map<String, Material> PADS = Map.of("ari", Material.LODESTONE, "orin", Material.PURPUR_PILLAR,
        "nova", Material.REDSTONE_BLOCK, "jade", Material.EMERALD_BLOCK, "lio", Material.LIGHT_BLUE_GLAZED_TERRACOTTA);

    private Plaza() {}

    /** Whether a player can stand at the spawn: a floor within a block below, nothing in the way. */
    static boolean usable(Location at) {
        World w = at.getWorld();
        int x = at.getBlockX(), z = at.getBlockZ();
        Block feet = w.getBlockAt(x, (int) Math.floor(at.getY()), z);
        boolean floor = !feet.isPassable() || !feet.getRelative(BlockFace.DOWN).isPassable() || !w.getBlockAt(x, (int) Math.floor(at.getY() - 0.01), z).isPassable();
        boolean room = (feet.isPassable() || feet.getBoundingBox().getMaxY() <= at.getY() + 0.01)
            && feet.getRelative(BlockFace.UP).isPassable() && feet.getRelative(0, 2, 0).isPassable();
        return floor && room;
    }

    /** How far up the plaza goes to sit in clear sky: 0 in a void world, else above the highest block under it. */
    static int lift(World w) {
        int top = w.getMinHeight() - 1;
        for (int x = X0 - 2; x <= PIER_X1 + 2; x++) {
            for (int z = Z0 - 2; z <= Z1 + 2; z++) top = Math.max(top, w.getHighestBlockYAt(x, z));
        }
        int lift = Math.max(0, top - (FLOOR - 4) + 1);
        return Math.min(lift, w.getMaxHeight() - 12 - FLOOR);
    }

    private static boolean inside(int x, int z) {
        if (x < X0 || x > X1 || z < Z0 || z > Z1) return false;
        return Math.min(x - X0, X1 - x) + Math.min(z - Z0, Z1 - z) >= CUT;
    }

    private static boolean pier(int x, int z) { return x > X1 && x <= PIER_X1 && z >= PIER_Z0 && z <= PIER_Z1; }

    private static boolean edge(int x, int z) {
        return inside(x, z) && (!inside(x + 1, z) || !inside(x - 1, z) || !inside(x, z + 1) || !inside(x, z - 1));
    }

    /** The plaza, lifted by lift, with a pad under each NPC (id → its spot). */
    static void build(World w, int lift, Map<String, Location> npcs) {
        int f = FLOOR + lift;
        for (int x = X0; x <= PIER_X1; x++) {
            for (int z = Z0; z <= Z1; z++) {
                if (pier(x, z)) { deck(w, x, z, f); continue; }
                if (!inside(x, z)) continue;
                int depth = Math.min(Math.min(x - X0, X1 - x), Math.min(z - Z0, Z1 - z));
                for (int k = 1; k <= 3; k++) if (depth >= 2 * k - 2) set(w, x, f - k, z, k == 1 ? Material.POLISHED_BLACKSTONE : Material.BLACKSTONE);
                boolean gate = x == X1 && z >= 0 && z <= 2; // where the pier starts
                if (edge(x, z) && !gate) {
                    set(w, x, f, z, Material.POLISHED_BLACKSTONE_BRICKS);
                    rail(w, x, f + 1, z, Material.POLISHED_BLACKSTONE_WALL, (x + z) % 4 == 0);
                    continue;
                }
                double r = Math.hypot(x - CX, z - CZ);
                Material m = r < 3.6 && r >= 2.6 ? Material.ORANGE_TERRACOTTA
                    : (Math.floorDiv(x - CX + 1, 3) + Math.floorDiv(z - CZ + 1, 3)) % 2 == 0 ? Material.SMOOTH_SANDSTONE : Material.CUT_SANDSTONE;
                set(w, x, f, z, m);
                if (r < 2.6) { // the raised centre under the spawn (the map's spawn stands half a block up)
                    Block b = w.getBlockAt(x, f + 1, z);
                    b.setType(Material.SMOOTH_SANDSTONE_SLAB, false);
                }
                if (Math.floorMod(x - CX, 5) == 0 && Math.floorMod(z - CZ, 5) == 1) light(w, x, f + 4, z); // not in a board's cell
            }
        }
        backdrop(w, CX, Z0 + 1, f, true); // the welcome board hangs on its south face
        backdrop(w, 1, 5, f, false); // the poll board on its west face, beside Nova's corner
        for (var e : npcs.entrySet()) {
            Location l = e.getValue();
            int x = l.getBlockX(), z = l.getBlockZ();
            if (!inside(x, z) && !pier(x, z)) continue;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (inside(x + dx, z + dz) && !edge(x + dx, z + dz) || pier(x + dx, z + dz) && z + dz > PIER_Z0 && z + dz < PIER_Z1) {
                        set(w, x + dx, f, z + dz, dx == 0 && dz == 0 ? PADS.getOrDefault(e.getKey(), Material.GOLD_BLOCK) : Material.POLISHED_BLACKSTONE);
                    }
                }
            }
        }
    }

    /** The pier: planks over a beam, a fence along its sides and end, lanterns on every third post. */
    private static void deck(World w, int x, int z, int f) {
        set(w, x, f, z, Material.SPRUCE_PLANKS);
        if (z > PIER_Z0 && z < PIER_Z1) set(w, x, f - 1, z, Material.STRIPPED_SPRUCE_LOG);
        if (z == PIER_Z0 || z == PIER_Z1 || x == PIER_X1) rail(w, x, f + 1, z, Material.SPRUCE_FENCE, (x - X1) % 3 == 1 || x == PIER_X1 && (z == PIER_Z0 || z == PIER_Z1));
    }

    /** A wall, seven wide (along x, or z) and five high, with lanterns on its ends; a board hangs on either face. */
    private static void backdrop(World w, int cx, int cz, int f, boolean alongX) {
        for (int i = -3; i <= 3; i++) {
            int x = alongX ? cx + i : cx, z = alongX ? cz : cz + i;
            for (int y = f + 1; y <= f + 5; y++) set(w, x, y, z, Math.abs(i) == 3 || y == f + 5 ? Material.POLISHED_BLACKSTONE_BRICKS : Material.BLACK_CONCRETE);
            Block cap = w.getBlockAt(x, f + 6, z);
            cap.setType(Material.POLISHED_BLACKSTONE_BRICK_SLAB, false);
            if (cap.getBlockData() instanceof Slab s) { s.setType(Slab.Type.BOTTOM); cap.setBlockData(s, false); }
        }
        for (int i : new int[] {-3, 3}) w.getBlockAt(alongX ? cx + i : cx, f + 7, alongX ? cz : cz + i).setType(Material.LANTERN, false);
    }

    /**
     * A railing block (wall or fence) joined to its railing neighbours (set by hand: blocks placed
     * without physics do not connect), with a lantern on top of a post.
     */
    private static void rail(World w, int x, int y, int z, Material type, boolean lantern) {
        BlockData d = type.createBlockData();
        boolean[] join = new boolean[4];
        List<BlockFace> faces = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);
        for (int i = 0; i < 4; i++) {
            BlockFace face = faces.get(i);
            join[i] = railAt(x + face.getModX(), z + face.getModZ());
            if (d instanceof Wall wall) wall.setHeight(face, join[i] ? Wall.Height.LOW : Wall.Height.NONE);
            else if (d instanceof MultipleFacing mf) mf.setFace(face, join[i]);
        }
        boolean straight = join[0] && join[2] && !join[1] && !join[3] || join[1] && join[3] && !join[0] && !join[2];
        if (d instanceof Wall wall) wall.setUp(lantern || !straight);
        w.getBlockAt(x, y, z).setBlockData(d, false);
        if (lantern) w.getBlockAt(x, y + 1, z).setType(Material.LANTERN, false);
    }

    private static boolean railAt(int x, int z) {
        if (pier(x, z)) return z == PIER_Z0 || z == PIER_Z1 || x == PIER_X1;
        return edge(x, z) && !(x == X1 && z >= 0 && z <= 2);
    }

    /** An invisible light block (level 15): bright at night, no monsters. */
    private static void light(World w, int x, int y, int z) {
        Block b = w.getBlockAt(x, y, z);
        b.setType(Material.LIGHT, false);
        if (b.getBlockData() instanceof Levelled l) { l.setLevel(15); b.setBlockData(l, false); }
    }

    private static void set(World w, int x, int y, int z, Material m) { w.getBlockAt(x, y, z).setType(m, false); }
}
