package dev.oui.demo;

import dev.oui.paper.OpenUIPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.block.data.Levelled;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The demo for ./gradlew runDemo, built only on OpenUI's public API: a hub (the main world) with
 * a welcome board and NPCs that lead to three demos: the Driftlands (a game: Lio's ferry), the
 * Control Room (running a server: Nova) and the Oracle (AI builds UI live: Orin). Everything
 * players see on walls is a screen file from this jar (src/main/resources/screens).
 *
 * The hub is made for the Mini Hub map. Without it (a fresh world, or terrain at its spot) the
 * demo builds a plaza at the same coordinates, lifted clear of the terrain if needed, and moves
 * every hub position by that lift. The decision is kept in the world, so it holds on restarts.
 */
public final class DemoPlugin extends JavaPlugin implements Listener {

    private static final List<String> SCREENS = List.of("lobby", "hub-guide", "ferry", "guide", "merchant", "island", "guide-tag", "hub-tag", "island-hud");
    private static final String HUB_TAG = "oui-demo-hub";
    /** Boards in the hub: name → its config section (at: "x y z face", columns, rows). */
    private static final Map<String, String> BOARDS = Map.of("lobby", "hub.board", "poll", "hub.poll");

    private OpenUIPlugin oui;
    private Driftlands driftlands;
    private ControlRoom control;
    private Oracle oracle;
    /** Plaza: the demo built its own hub, lifted by this many blocks (0 on the map). */
    private boolean plaza;
    private int lift;
    private final Map<String, Entity> hubNpcs = new LinkedHashMap<>();

    @Override
    public void onEnable() {
        oui = (OpenUIPlugin) getServer().getPluginManager().getPlugin("OpenUI");
        saveDefaultConfig();
        getConfig().options().copyDefaults(true); // new NPCs and boards reach an older config
        saveConfig();
        Stream.of(SCREENS, ControlRoom.SCREENS, Oracle.SCREENS).flatMap(List::stream).forEach(this::install);
        driftlands = new Driftlands(this, oui);
        driftlands.enable();
        control = new ControlRoom(this, oui);
        control.enable();
        oracle = new Oracle(this, oui);
        oracle.enable();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(driftlands, this);
        Bukkit.getScheduler().runTask(this, () -> { setUpHub(); Bukkit.getOnlinePlayers().forEach(this::arrive); });
    }

    private void install(String name) {
        try (InputStream in = getResource("screens/" + name + ".oui")) {
            if (in != null) oui.installScreen(name, in, true);
            else getLogger().warning("missing screens/" + name + ".oui");
        } catch (IOException e) {
            getLogger().warning("could not install " + name + ".oui: " + e);
        }
    }

    @Override
    public void onDisable() {
        if (oracle != null) oracle.disable();
        if (control != null) control.disable();
        if (driftlands != null) driftlands.disable();
        // Demo NPCs are not saved; take them away so a reload does not double them.
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains(HUB_TAG) || e.getScoreboardTags().contains("oui-demo")) e.remove();
        }
    }

    // ── Hub ───────────────────────────────────────────────────────────────

    World hub() { return Bukkit.getWorlds().getFirst(); }

    Location hubSpawn() {
        Location at = spot("spawn", getConfig().getString("hub.spawn", ""));
        return at != null ? at : hub().getSpawnLocation().add(0.5, 0, 0.5);
    }

    void toHub(Player p) {
        go(p, hubSpawn());
    }

    /**
     * Teleports like teleportAsync. Paper refuses to move a player that carries riders to another
     * world (an OpenUI HUD rides along), so across worlds they get off first; the HUD follows.
     */
    static java.util.concurrent.CompletableFuture<Boolean> go(Player p, Location to) {
        return to.getWorld().getChunkAtAsync(to).thenApply(c -> {
            if (!p.isOnline()) return false;
            if (to.getWorld() != p.getWorld()) p.eject();
            return p.teleport(to);
        });
    }

    /** Each NPC's own look while no skin is configured: the default skins every client has. */
    private static final Map<String, String> LOOKS = Map.of("ari", "default:ari:slim", "lio", "default:kai", "jade", "default:noor:slim",
        "mira", "default:zuri", "bram", "default:efe", "nova", "default:makena:slim", "orin", "default:sunny");

    /** The skin of a demo NPC: the demo config's, else OpenUI's npc-skin (returned as ""), else its own look. */
    String skin(String npc) {
        String s = getConfig().getString("skins." + npc, "");
        if (!s.isBlank()) return s;
        return oui.getConfig().getString("npc-skin", "").isBlank() ? LOOKS.getOrDefault(npc, "default:steve") : "";
    }

    /**
     * A hub position: on the plaza its plaza override (hub.plaza.<id>) if there is one, else the
     * map's; lifted with the plaza. "x y z [yaw]".
     */
    private Location spot(String id, String value) {
        Location l = parse(plaza ? getConfig().getString("hub.plaza." + id, value) : value);
        return l == null ? null : l.add(0, lift, 0);
    }

    /** Map or plaza (decided once per world), then the NPCs and boards where the config puts them. */
    private void setUpHub() {
        World w = hub();
        decide(w);
        prepare(w);
        w.setSpawnLocation(hubSpawn()); // compasses and new players point here too
        for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains(HUB_TAG)) e.remove();
        hubNpcs.clear();
        ConfigurationSection npcs = getConfig().getConfigurationSection("hub.npcs");
        if (npcs != null) {
            for (String id : npcs.getKeys(false)) {
                ConfigurationSection s = npcs.getConfigurationSection(id);
                Location at = s == null ? null : spot(id, s.getString("at", ""));
                if (at == null) continue;
                at.getChunk().addPluginChunkTicket(this); // keeps the NPC (not saved to disk) loaded
                Entity npc = oui.spawnNpc(at, s.getString("screen", id), s.getString("name", id), skin(id), s.getString("role", null), s.getString("icon", null));
                npc.setPersistent(false);
                npc.addScoreboardTag(HUB_TAG);
                String size = s.getString("size", "");
                if (!size.isBlank()) npc.addScoreboardTag("oui-size:" + size);
                String rank = s.getString("rank", ""), tag = s.getString("tag", "");
                if (!rank.isBlank()) npc.addScoreboardTag("oui-rank:" + rank);
                if (!tag.isBlank()) npc.addScoreboardTag("oui-tag:" + tag);
                hubNpcs.put(id, npc);
            }
        }
        BOARDS.forEach(this::board);
    }

    /** Hangs a hub board where its config section (or the plaza override) says: "x y z face". */
    private void board(String name, String path) {
        ConfigurationSection b = getConfig().getConfigurationSection(path);
        if (b == null) return;
        String[] at = (plaza ? getConfig().getString("hub.plaza." + name, b.getString("at", "")) : b.getString("at", "")).trim().split("\\s+");
        if (at.length != 4) return;
        try {
            Location block = new Location(hub(), Integer.parseInt(at[0]), Integer.parseInt(at[1]) + lift, Integer.parseInt(at[2]));
            oui.placeBoard(name, name, block, BlockFace.valueOf(at[3].toUpperCase(Locale.ROOT)), b.getInt("columns", 4), b.getInt("rows", 3));
        } catch (IllegalArgumentException e) {
            getLogger().warning(path + ".at should be \"x y z face\": " + e.getMessage());
        }
    }

    private NamespacedKey key(String name) { return new NamespacedKey(this, name); }

    /**
     * Map or plaza, once per world: if a player can stand at the configured spawn, the hub is the
     * map and nothing is built. Else the plaza goes up, lifted over whatever is below (0 in the
     * void world runDemo creates without the map), and stays: the choice is saved in the world.
     */
    private void decide(World w) {
        PersistentDataContainer data = w.getPersistentDataContainer();
        NamespacedKey mode = key("hub-mode"), up = key("hub-lift"), built = key("plaza-built");
        if (!data.has(mode)) {
            String s = getConfig().getString("hub.spawn", "");
            Location at = parse(s);
            boolean map = at == null || Plaza.usable(at);
            data.set(mode, PersistentDataType.STRING, map ? "map" : "plaza");
            data.set(up, PersistentDataType.INTEGER, map ? 0 : Plaza.lift(w));
        }
        plaza = "plaza".equals(data.get(mode, PersistentDataType.STRING));
        lift = data.getOrDefault(up, PersistentDataType.INTEGER, 0);
        if (plaza && !data.has(built)) {
            Map<String, Location> pads = new LinkedHashMap<>();
            ConfigurationSection npcs = getConfig().getConfigurationSection("hub.npcs");
            if (npcs != null) for (String id : npcs.getKeys(false)) {
                Location l = spot(id, npcs.getString(id + ".at", ""));
                if (l != null) pads.put(id, l);
            }
            Plaza.build(w, lift, pads);
            data.set(built, PersistentDataType.BYTE, (byte) 1);
            getLogger().info("No hub map here: built the plaza" + (lift > 0 ? ", " + lift + " blocks up" : ""));
        }
    }

    /**
     * Once per hub world: vanilla game rules (a map may come with some changed, e.g. the day
     * stopped) and, on the map, light. Light blocks are invisible: the hub looks the same, stays
     * bright at night and no monsters spawn in it. (The plaza brings its own lights.)
     */
    private void prepare(World w) {
        NamespacedKey done = key("prepared");
        if (w.getPersistentDataContainer().has(done)) return;
        for (GameRule<?> rule : Registry.GAME_RULE) reset(w, rule);
        int lights = 0;
        if (!plaza) {
            Location c = hubSpawn();
            int r = getConfig().getInt("hub.light-radius", 64);
            for (int x = c.getBlockX() - r; x <= c.getBlockX() + r; x += 5) {
                for (int z = c.getBlockZ() - r; z <= c.getBlockZ() + r; z += 5) lights += light(w, x, z);
            }
        }
        w.getPersistentDataContainer().set(done, PersistentDataType.BYTE, (byte) 1);
        getLogger().info("Prepared the hub: vanilla game rules, " + lights + " light blocks");
    }

    private static <T> void reset(World w, GameRule<T> rule) {
        T def = w.getGameRuleDefault(rule);
        if (def != null) w.setGameRule(rule, def);
    }

    /** Light blocks two above every floor in a column (ground, halls, roofs): where air sits on a solid block. */
    private static int light(World w, int x, int z) {
        int n = 0;
        for (int y = w.getMinHeight() + 1; y < w.getMaxHeight() - 3; y++) {
            Block floor = w.getBlockAt(x, y - 1, z);
            if (!floor.getType().isSolid() || !w.getBlockAt(x, y, z).isEmpty() || !w.getBlockAt(x, y + 1, z).isEmpty()) continue;
            Block at = w.getBlockAt(x, y + 1, z);
            at.setType(Material.LIGHT, false);
            if (at.getBlockData() instanceof Levelled l) { l.setLevel(15); at.setBlockData(l, false); }
            n++;
            y += 2;
        }
        return n;
    }

    /** "x y z [yaw]" in the hub world. */
    private Location parse(String s) {
        String[] p = s.trim().split("\\s+");
        if (p.length < 3) return null;
        try {
            Location l = new Location(hub(), Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]));
            if (p.length > 3) l.setYaw(Float.parseFloat(p[3]));
            return l;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Takes a player to a hub NPC (three blocks in front of it, towards the spawn) and opens its wall. */
    private void meet(Player p, String id) {
        Entity npc = hubNpcs.get(id);
        if (npc == null || !npc.isValid()) { toHub(p); return; }
        Location at = npc.getLocation(), spawn = hubSpawn();
        Vector way = spawn.toVector().subtract(at.toVector()).setY(0);
        if (way.lengthSquared() < 0.01) way = at.getDirection().setY(0);
        Location to = at.clone().add(way.normalize().multiply(3));
        to.setDirection(at.toVector().add(new Vector(0, 1.2, 0)).subtract(to.toVector().add(new Vector(0, 1.62, 0))));
        go(p, to).thenRun(() -> Bukkit.getScheduler().runTaskLater(this, () -> {
            String screen = getConfig().getString("hub.npcs." + id + ".screen", id);
            if (p.isOnline() && npc.isValid()) oui.openNpc(p, npc, screen);
        }, 5));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!driftlands.knows(p)) {
            toHub(p);
            p.sendMessage(Component.text("Welcome! Three demos wait here: read the board, or right-click Ari for a tour.", NamedTextColor.GOLD));
        }
        arrive(p);
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) { arrive(e.getPlayer()); }

    /** Without a bed (or anchor) a player comes back at the hub spawn, not somewhere near it. */
    @EventHandler
    public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent e) {
        if (!e.isBedSpawn() && !e.isAnchorSpawn() && e.getRespawnLocation().getWorld().equals(hub())) e.setRespawnLocation(hubSpawn());
    }

    /** Off the plaza (it floats): straight back to the spawn, before the fall hurts. */
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!plaza || e.getTo().getY() > Plaza.FLOOR + lift - 8 || !e.getTo().getWorld().equals(hub())) return;
        e.getPlayer().setFallDistance(0);
        toHub(e.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onVoid(EntityDamageEvent e) {
        if (plaza && e.getCause() == EntityDamageEvent.DamageCause.VOID && e.getEntity() instanceof Player p && p.getWorld().equals(hub())) {
            e.setCancelled(true);
            toHub(p);
        }
    }

    /**
     * In the hub: adventure mode (nothing to break). In the demo's worlds a longer reach for
     * entities, so NPCs answer a right click from 5 blocks instead of 3 (there is no fighting).
     */
    private void arrive(Player p) {
        boolean hub = p.getWorld().equals(hub()), demo = hub || p.getWorld().getName().equals(Driftlands.WORLD);
        if (hub && p.getGameMode() == GameMode.SURVIVAL) p.setGameMode(GameMode.ADVENTURE);
        var reach = p.getAttribute(org.bukkit.attribute.Attribute.ENTITY_INTERACTION_RANGE);
        if (reach == null) return;
        var key = key("hub-reach");
        reach.removeModifier(key);
        if (demo) reach.addTransientModifier(new org.bukkit.attribute.AttributeModifier(key, 2, org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER));
    }

    // ── Commands ──────────────────────────────────────────────────────────

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        // The console (and tests over RCON) act for a player with a first argument "as:<name>".
        Player p = sender instanceof Player pl ? pl : null;
        if (p == null && args.length > 0 && args[0].startsWith("as:")) {
            p = Bukkit.getPlayerExact(args[0].substring(3));
            args = java.util.Arrays.copyOfRange(args, 1, args.length);
        }
        if (p == null) {
            sender.sendMessage("Players only (or as:<player> first).");
            return true;
        }
        switch (command.getName()) {
            case "hub" -> {
                if (args.length > 0 && hubNpcs.containsKey(args[0].toLowerCase(Locale.ROOT))) meet(p, args[0].toLowerCase(Locale.ROOT));
                else toHub(p);
            }
            case "island" -> driftlands.toIsland(p);
            case "demo" -> demo(p, args);
            default -> { return false; }
        }
        return true;
    }

    /**
     * /demo here <npc|spawn>: moves a hub NPC (or the arrival point) to where you stand.
     * /demo board [lobby|poll]: hangs a hub board on the block you look at. /demo reset: starts you over.
     * On the plaza both are saved as plaza overrides (hub.plaza.<id>), without the lift.
     */
    private void demo(Player p, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "here" -> {
                if (args.length < 2 || !args[1].equals("spawn") && !npcIds().contains(args[1])) { p.sendMessage(Component.text("/demo here <spawn|" + String.join("|", npcIds()) + ">", NamedTextColor.GRAY)); return; }
                Location l = p.getLocation();
                String at = String.format(Locale.ROOT, "%.1f %.1f %.1f %.0f", l.getX(), l.getY() - lift, l.getZ(), l.getYaw());
                getConfig().set(plaza ? "hub.plaza." + args[1] : args[1].equals("spawn") ? "hub.spawn" : "hub.npcs." + args[1] + ".at", at);
                saveConfig();
                setUpHub();
                p.sendMessage(Component.text("Saved " + args[1] + " at " + at + (plaza ? " (plaza)" : ""), NamedTextColor.GOLD));
            }
            case "board" -> {
                String name = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "lobby";
                if (!BOARDS.containsKey(name)) { p.sendMessage(Component.text("/demo board [" + String.join("|", BOARDS.keySet()) + "]", NamedTextColor.GRAY)); return; }
                Block block = p.getTargetBlockExact(24);
                BlockFace face = p.getTargetBlockFace(24);
                if (block == null || face == null || face.getModY() != 0) { p.sendMessage(Component.text("Look at a wall.", NamedTextColor.RED)); return; }
                getConfig().set(plaza ? "hub.plaza." + name : BOARDS.get(name) + ".at", block.getX() + " " + (block.getY() - lift) + " " + block.getZ() + " " + face.name().toLowerCase(Locale.ROOT));
                saveConfig();
                board(name, BOARDS.get(name));
                p.sendMessage(Component.text("Board placed.", NamedTextColor.GOLD));
            }
            case "reset" -> {
                driftlands.reset(p);
                p.sendMessage(Component.text("Your Driftlands progress starts over (a new island next time).", NamedTextColor.GOLD));
            }
            case "break" -> {
                // Test hook: mines a block as the player would (the same events and drops), so a
                // test client without mouse focus can play the quests: /demo break [x y z]
                if (args.length >= 4 && !java.util.Arrays.stream(args, 1, 4).allMatch(a -> a.matches("-?\\d{1,8}"))) { p.sendMessage(Component.text("/demo break [x y z]", NamedTextColor.GRAY)); return; }
                Block block = args.length >= 4 ? p.getWorld().getBlockAt(Integer.parseInt(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]))
                    : p.getTargetBlockExact(6);
                String what = block == null ? "" : block.getType().getKey().getKey();
                boolean ok = block != null && !block.getType().isAir() && p.breakBlock(block);
                p.sendMessage(Component.text(ok ? "Broke " + what : "Nothing broken", NamedTextColor.GRAY));
            }
            default -> p.sendMessage(Component.text("/demo here <spawn|npc> · /demo board [lobby|poll] · /demo reset · /demo break [x y z]", NamedTextColor.GRAY));
        }
    }

    private List<String> npcIds() {
        ConfigurationSection s = getConfig().getConfigurationSection("hub.npcs");
        return s == null ? List.of() : new ArrayList<>(s.getKeys(false));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (command.getName().equals("hub")) return args.length == 1 ? new ArrayList<>(hubNpcs.keySet()) : List.of();
        if (!command.getName().equals("demo")) return List.of();
        if (args.length == 1) return List.of("here", "board", "reset", "break");
        if (args.length == 2 && args[0].equalsIgnoreCase("board")) return new ArrayList<>(BOARDS.keySet());
        if (args.length == 2 && args[0].equalsIgnoreCase("here")) {
            List<String> out = new ArrayList<>(npcIds());
            out.add("spawn");
            return out;
        }
        return List.of();
    }
}
