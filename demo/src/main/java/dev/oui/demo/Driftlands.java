package dev.oui.demo;

import dev.oui.paper.OpenUIPlugin;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.data.Ageable;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Driftlands: a small skyblock game. Each player gets an island in a void world, a guide
 * with a quest chain, a merchant and a ferry back to the hub. All of its UI are OpenUI screens
 * (guide, merchant, ferry, island) that read and change the game through tools: Query("sb_profile"),
 * Mutation("sb_sell", {item}) and so on.
 */
final class Driftlands implements Listener {

    static final String WORLD = "skyblock";
    /** Islands sit on a line, this far apart, at this height. */
    private static final int SPACING = 512, Y = 100;
    private static final String NPC_TAG = "oui-demo";

    private final DemoPlugin plugin;
    private final OpenUIPlugin oui;
    private final Map<UUID, Profile> profiles = new ConcurrentHashMap<>();
    /** Players whose walls should show new data soon (batched, at most twice a second). */
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private final Random random = new Random();
    private World world;

    Driftlands(DemoPlugin plugin, OpenUIPlugin oui) {
        this.plugin = plugin;
        this.oui = oui;
    }

    // ── Setup ─────────────────────────────────────────────────────────────

    void enable() {
        world = new WorldCreator(WORLD).generator(new Void()).createWorld();
        if (world != null) world.setSpawnLocation(0, Y + 1, 0);
        load();
        registerTools();
        oui.setHotkeyScreen(WORLD, "island");
        Bukkit.getScheduler().runTaskTimer(plugin, this::flush, 10, 10);
        Bukkit.getScheduler().runTaskTimer(plugin, this::save, 20 * 60, 20 * 60);
        for (Player p : Bukkit.getOnlinePlayers()) if (here(p)) arrive(p);
    }

    void disable() {
        save();
        oui.setHotkeyScreen(WORLD, null);
    }

    /** A world with nothing in it. */
    static final class Void extends ChunkGenerator {
        @Override public Location getFixedSpawnLocation(World world, Random random) { return new Location(world, 0.5, Y + 1, 0.5); }
    }

    private boolean here(Player p) { return world != null && p.getWorld().equals(world); }

    Profile profile(Player p) { return profiles.computeIfAbsent(p.getUniqueId(), id -> new Profile()); }

    boolean knows(Player p) { return profiles.containsKey(p.getUniqueId()); }

    void reset(Player p) {
        profiles.put(p.getUniqueId(), new Profile());
        if (here(p)) plugin.toHub(p);
    }

    // ── Islands ───────────────────────────────────────────────────────────

    private Location center(int island) { return new Location(world, island * SPACING, Y, 0); }

    private Location home(int island) { return center(island).add(0.5, 1, 0.5).setDirection(new org.bukkit.util.Vector(1, 0, 0)); }

    /** Flies the player to their island, building it first if they have none. */
    void toIsland(Player p) {
        if (world == null) return;
        Profile pr = profile(p);
        if (pr.island < 0) {
            int next = 0;
            for (Profile o : profiles.values()) next = Math.max(next, o.island + 1);
            pr.island = next;
            build(center(next));
            save();
        }
        DemoPlugin.go(p, home(pr.island)).thenRun(() -> {
            arrive(p);
            p.showTitle(Title.title(Component.text("The Driftlands", NamedTextColor.GOLD),
                Component.text(pr.introDone ? "Welcome home" : "Talk to Mira, she is waiting", NamedTextColor.GRAY)));
            p.playSound(Sound.sound(Key.key("entity.player.levelup"), Sound.Source.MASTER, 0.6f, 1.4f), Sound.Emitter.self());
        });
    }

    /** On the island: survival, the island's border, its NPCs. */
    private void arrive(Player p) {
        Profile pr = profile(p);
        if (pr.island < 0) { plugin.toHub(p); return; }
        if (p.getGameMode() == GameMode.ADVENTURE) p.setGameMode(GameMode.SURVIVAL);
        border(p, pr);
        npcs(pr.island);
        oui.setTheme(p, "medieval"); // everything on the island: menus, NPC talk, HUD, toasts
        oui.hud(p, "island-hud");
    }

    private void border(Player p, Profile pr) {
        WorldBorder b = Bukkit.createWorldBorder();
        Location c = center(pr.island);
        b.setCenter(c.getX() + 2.5, c.getZ() + 0.5);
        b.setSize(Upgrades.border(pr.level(Upgrades.BORDER.id())));
        b.setWarningDistance(2);
        p.setWorldBorder(b);
    }

    /** A small round island with a tree, a chest of essentials and a dock for the NPCs. */
    private void build(Location c) {
        int cx = c.getBlockX(), y = c.getBlockY(), cz = c.getBlockZ();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 4.4) continue;
                world.getBlockAt(cx + dx, y, cz + dz).setType(Material.GRASS_BLOCK, false);
                world.getBlockAt(cx + dx, y - 1, cz + dz).setType(Material.DIRT, false);
                if (d <= 3.3) world.getBlockAt(cx + dx, y - 2, cz + dz).setType(Material.DIRT, false);
                if (d <= 2.3) world.getBlockAt(cx + dx, y - 3, cz + dz).setType(Material.STONE, false);
                if (d <= 1.2) world.getBlockAt(cx + dx, y - 4, cz + dz).setType(Material.STONE, false);
            }
        }
        // A dock east of the island: the guide, the merchant and the ferry stand on it.
        for (int dx = 5; dx <= 10; dx++) {
            for (int dz = -1; dz <= 1; dz++) world.getBlockAt(cx + dx, y, cz + dz).setType(Material.SPRUCE_PLANKS, false);
        }
        for (int dz : new int[] {-2, 2}) {
            world.getBlockAt(cx + 10, y, cz + dz).setType(Material.SPRUCE_PLANKS, false);
            world.getBlockAt(cx + 10, y + 1, cz + dz).setType(Material.SPRUCE_FENCE, false);
            world.getBlockAt(cx + 10, y + 2, cz + dz).setType(Material.LANTERN, false);
        }
        world.getBlockAt(cx + 7, y + 1, cz - 1).setType(Material.BARREL, false);
        world.getBlockAt(cx + 7, y + 1, cz + 1).setType(Material.COMPOSTER, false);
        // An oak: leaves first, the trunk through them.
        int tx = cx - 3, tz = cz - 3; // its crown clear of the spawn point
        for (int ly = 3; ly <= 6; ly++) {
            int r = ly <= 4 ? 2 : 1;
            for (int lx = -r; lx <= r; lx++) {
                for (int lz = -r; lz <= r; lz++) {
                    if (Math.abs(lx) == r && Math.abs(lz) == r && (ly == 6 || random.nextBoolean())) continue;
                    world.getBlockAt(tx + lx, y + ly, tz + lz).setType(Material.OAK_LEAVES, false);
                }
            }
        }
        for (int i = 1; i <= 5; i++) world.getBlockAt(tx, y + i, tz).setType(Material.OAK_LOG, false);
        Block chest = world.getBlockAt(cx - 2, y + 1, cz + 2);
        chest.setType(Material.CHEST);
        if (chest.getState() instanceof Chest box) {
            box.getBlockInventory().addItem(new ItemStack(Material.LAVA_BUCKET), new ItemStack(Material.WATER_BUCKET),
                new ItemStack(Material.WHEAT_SEEDS, 6), new ItemStack(Material.WOODEN_HOE), new ItemStack(Material.BREAD, 8),
                new ItemStack(Material.BONE_MEAL, 4));
        }
    }

    /**
     * An island NPC: its id (for its skin), screen, name, role, rank and icon on its name tag, the
     * tag's screen ("": the default) and its place (relative to the island center).
     */
    private record Spot(String id, String screen, String name, String role, String rank, String icon, String tag, double x, double z) {}

    private static final List<Spot> SPOTS = List.of(
        new Spot("mira", "guide", "Mira", "Island guide", "Elder", "writable_book", "guide-tag", 2.5, 2.5),
        new Spot("bram", "merchant", "Bram", "Merchant", "Lv 12", "wheat", "", 7.5, -1.5),
        new Spot("lio", "ferry", "Lio", "Sky ferry", "Captain", "elytra", "", 10.5, 0.5));

    /** Spawns the island's NPCs that are not there. They are not saved: they come back with the island. */
    private void npcs(int island) {
        Location c = center(island);
        Set<String> present = new java.util.HashSet<>();
        for (Entity e : world.getNearbyEntities(c.clone().add(7, 1, 0), 8, 4, 6)) {
            for (String t : e.getScoreboardTags()) if (t.startsWith(NPC_TAG + ":")) present.add(t.substring(NPC_TAG.length() + 1));
        }
        for (Spot s : SPOTS) {
            if (present.contains(s.id())) continue;
            // Each NPC turns to whoever comes near; at first they look back at the island.
            Location at = c.clone().add(s.x(), 1, s.z()).setDirection(new org.bukkit.util.Vector(-1, 0, 0));
            Entity npc = oui.spawnNpc(at, s.screen(), s.name(), plugin.skin(s.id()), s.role(), s.icon());
            npc.setPersistent(false);
            npc.addScoreboardTag(NPC_TAG);
            npc.addScoreboardTag(NPC_TAG + ":" + s.id());
            npc.addScoreboardTag("oui-size:5x3");
            npc.addScoreboardTag("oui-rank:" + s.rank());
            if (!s.tag().isEmpty()) npc.addScoreboardTag("oui-tag:" + s.tag());
        }
    }

    // ── Game events ───────────────────────────────────────────────────────

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (!here(p)) return;
        Material m = e.getBlock().getType();
        add(p, "mined", 1);
        if (Tag.LOGS.isTagged(m)) add(p, "logs", 1);
        else if (m == Material.COBBLESTONE || m == Material.STONE) add(p, "cobble", 1);
        else if (m.name().endsWith("_ORE")) add(p, "ores", 1);
        else if (m == Material.WHEAT && e.getBlock().getBlockData() instanceof Ageable a && a.getAge() == a.getMaximumAge()) add(p, "wheat", 1);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onPlace(BlockPlaceEvent e) {
        if (here(e.getPlayer())) add(e.getPlayer(), "placed", 1);
    }

    /** Rich Stone: the owner's generator sometimes forms an ore instead of cobblestone. */
    @EventHandler(ignoreCancelled = true)
    public void onForm(BlockFormEvent e) {
        if (world == null || !e.getBlock().getWorld().equals(world) || e.getNewState().getType() != Material.COBBLESTONE) return;
        Profile owner = owner(e.getBlock().getX());
        int level = owner == null ? 0 : owner.level(Upgrades.ORES.id());
        if (level == 0 || random.nextDouble() > 0.05 * level + 0.03) return;
        double r = random.nextDouble();
        e.getNewState().setType(r < 0.6 ? Material.COAL_ORE : r < 0.92 ? Material.IRON_ORE : Material.DIAMOND_ORE);
    }

    /** Green Thumb: crops on the owner's island sometimes grow a second stage at once. */
    @EventHandler(ignoreCancelled = true)
    public void onGrow(BlockGrowEvent e) {
        if (world == null || !e.getBlock().getWorld().equals(world) || !(e.getNewState().getBlockData() instanceof Ageable a)) return;
        Profile owner = owner(e.getBlock().getX());
        int level = owner == null ? 0 : owner.level(Upgrades.GROWTH.id());
        if (level == 0 || random.nextDouble() > 0.35 * level || a.getAge() >= a.getMaximumAge()) return;
        a.setAge(a.getAge() + 1);
        e.getNewState().setBlockData(a);
    }

    private Profile owner(int x) {
        int island = Math.round(x / (float) SPACING);
        for (Profile p : profiles.values()) if (p.island == island) return p;
        return null;
    }

    /** Falling off the island: the wind carries you home. */
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo().getY() > Y - 40 || !here(e.getPlayer())) return;
        Player p = e.getPlayer();
        Profile pr = profile(p);
        if (pr.island < 0) return;
        p.setFallDistance(0);
        p.teleportAsync(home(pr.island));
        p.sendActionBar(Component.text("A gust of wind carries you home.", NamedTextColor.AQUA));
        p.playSound(Sound.sound(Key.key("entity.phantom.flap"), Sound.Source.MASTER, 1f, 0.8f), Sound.Emitter.self());
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && here(p) && e.getCause() == EntityDamageEvent.DamageCause.VOID) e.setCancelled(true);
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        if (here(p)) arrive(p);
        else if (e.getFrom().equals(world)) {
            p.setWorldBorder(null);
            oui.hud(p, null);
            oui.setTheme(p, null);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (here(e.getPlayer())) Bukkit.getScheduler().runTask(plugin, () -> arrive(e.getPlayer()));
    }

    /** Goods picked up or dropped: an open market shows the new counts. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onPickup(org.bukkit.event.entity.EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && here(p)) dirty.add(p.getUniqueId());
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onDrop(org.bukkit.event.player.PlayerDropItemEvent e) {
        if (here(e.getPlayer())) dirty.add(e.getPlayer().getUniqueId());
    }

    /** Counts towards stats and the current quest; tells the player when the quest's goal is met. */
    private void add(Player p, String counter, int n) {
        Profile pr = profile(p);
        pr.count(counter, n);
        dirty.add(p.getUniqueId());
        if (pr.quest >= Quests.ALL.size()) return;
        Quests.Quest q = Quests.ALL.get(pr.quest);
        if (!q.counter().equals(counter) || pr.progress >= q.goal()) return;
        pr.progress = Math.min(q.goal(), pr.progress + n);
        if (pr.progress >= q.goal()) {
            oui.toast(p, "Quest complete", q.title() + ". See **Mira** for your reward", q.icon());
            p.playSound(Sound.sound(Key.key("ui.toast.challenge_complete"), Sound.Source.MASTER, 0.7f, 1.2f), Sound.Emitter.self());
        } else {
            p.sendActionBar(Component.text(q.title() + "  " + pr.progress + " / " + q.goal(), NamedTextColor.YELLOW));
        }
    }

    /** Refreshes the walls of players whose data changed (the island menu updates as they play). */
    private void flush() {
        for (UUID id : List.copyOf(dirty)) {
            dirty.remove(id);
            Player p = Bukkit.getPlayer(id);
            if (p != null) oui.refresh(p);
        }
    }

    // ── Tools for the screens ─────────────────────────────────────────────

    private void registerTools() {
        oui.registerTool("sb_profile", "Query. {} → {name, coins, level, where: \"hub\"|\"island\", hasIsland, intro, questNo, questCount, allDone, quest: {title, icon, story, hint, value, max, reward, done}, stats: [{label, value, icon}], upgrades: [{id, name, icon, description, level, max, cost, maxed, affordable}]} the viewer's Driftlands skyblock progress", (p, a) -> profileData(p));
        oui.registerTool("sb_market", "Query. {} → {coins, sell: [{id, name, price, have, worth}], sellable: (the same, only what the viewer carries), nothing: boolean, buy: [{id, name, count, price, info, affordable}], offers: {id: offer}} the Driftlands merchant", (p, a) -> marketData(p));
        oui.registerTool("sb_intro", "Mutation. {} marks the Driftlands intro talk as seen", (p, a) -> { profile(p).introDone = true; return ok("Welcome aboard"); });
        oui.registerTool("sb_claim", "Mutation. {} claims the reward of the finished quest → {ok, message}", (p, a) -> claim(p));
        oui.registerTool("sb_sell", "Mutation. {item: id from sb_market.sell} sells all of it the viewer carries → {ok, message}", (p, a) -> sell(p, String.valueOf(a.get("item"))));
        oui.registerTool("sb_buy", "Mutation. {item: id from sb_market.buy} buys one offer for coins → {ok, message}", (p, a) -> buy(p, String.valueOf(a.get("item"))));
        oui.registerTool("sb_upgrade", "Mutation. {id: upgrade id from sb_profile.upgrades} buys the next level → {ok, message}", (p, a) -> upgrade(p, String.valueOf(a.get("id"))));
    }

    private Map<String, Object> profileData(Player p) {
        Profile pr = profile(p);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", p.getName());
        out.put("coins", (int) pr.coins);
        out.put("level", pr.islandLevel());
        out.put("where", here(p) ? "island" : "hub");
        out.put("hasIsland", pr.island >= 0);
        out.put("intro", pr.introDone);
        out.put("questNo", Math.min(pr.quest + 1, Quests.ALL.size()));
        out.put("questCount", Quests.ALL.size());
        out.put("allDone", pr.quest >= Quests.ALL.size());
        if (pr.quest < Quests.ALL.size()) {
            Quests.Quest q = Quests.ALL.get(pr.quest);
            out.put("quest", Map.of("title", q.title(), "icon", q.icon(), "story", q.story(), "hint", q.hint(), "praise", q.praise(),
                "value", pr.progress, "max", q.goal(), "reward", q.reward(), "done", pr.progress >= q.goal()));
        } else {
            out.put("quest", Map.of("title", "All quests done", "icon", "nether_star", "story", "", "hint", "", "praise", "",
                "value", 1, "max", 1, "reward", 0, "done", true));
        }
        out.put("stats", List.of(
            stat("Blocks mined", pr.stat("mined"), "iron_pickaxe"),
            stat("Logs chopped", pr.stat("logs"), "oak_log"),
            stat("Cobblestone", pr.stat("cobble"), "cobblestone"),
            stat("Wheat harvested", pr.stat("wheat"), "wheat"),
            stat("Coins earned", pr.stat("earned"), "emerald")));
        List<Object> ups = new ArrayList<>();
        for (Upgrades.Upgrade u : Upgrades.ALL) {
            int level = pr.level(u.id());
            boolean maxed = level >= u.max();
            int cost = maxed ? 0 : u.costs()[level];
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", u.id());
            m.put("name", u.name());
            m.put("icon", u.icon());
            m.put("description", u.description());
            m.put("level", level);
            m.put("max", u.max());
            m.put("cost", cost);
            m.put("maxed", maxed);
            m.put("affordable", !maxed && pr.coins >= cost);
            ups.add(m);
        }
        out.put("upgrades", ups);
        return out;
    }

    private static Map<String, Object> stat(String label, int value, String icon) {
        return Map.of("label", label, "value", value, "icon", icon);
    }

    private Map<String, Object> marketData(Player p) {
        Profile pr = profile(p);
        List<Object> sell = new ArrayList<>(), sellable = new ArrayList<>(), buy = new ArrayList<>();
        Map<String, Object> offers = new java.util.LinkedHashMap<>(); // the buy offers by id, for a detail page
        for (Market.Offer o : Market.SELL) {
            int have = count(p, material(o.id()));
            Map<String, Object> m = Map.of("id", o.id(), "name", o.name(), "price", o.price(), "have", have, "worth", have * o.price());
            sell.add(m);
            if (have > 0) sellable.add(m);
        }
        for (Market.Offer o : Market.BUY) {
            Map<String, Object> m = Map.of("id", o.id(), "name", o.name(), "count", o.count(), "price", o.price(), "info", o.info(), "affordable", pr.coins >= o.price());
            buy.add(m);
            offers.put(o.id(), m);
        }
        // sellable: only what the player carries; the buy list also in halves (a speech bubble
        // shows a few big answers at a time).
        int half = (buy.size() + 1) / 2;
        return Map.of("coins", (int) pr.coins, "sell", sell, "sellable", sellable, "nothing", sellable.isEmpty(),
            "buy", buy, "buyA", buy.subList(0, half), "buyB", buy.subList(half, buy.size()), "offers", offers);
    }

    private Map<String, Object> claim(Player p) {
        Profile pr = profile(p);
        if (pr.quest >= Quests.ALL.size()) return fail(p, "Nothing to claim");
        Quests.Quest q = Quests.ALL.get(pr.quest);
        if (pr.progress < q.goal()) return fail(p, "Not done yet: " + pr.progress + " / " + q.goal());
        pr.coins += q.reward();
        pr.quest++;
        pr.progress = 0;
        // A quest about something already done counts it at once.
        if (pr.quest < Quests.ALL.size() && Quests.ALL.get(pr.quest).counter().equals("upgrades")) {
            int levels = 0;
            for (int v : pr.upgrades.values()) levels += v;
            pr.progress = Math.min(levels, Quests.ALL.get(pr.quest).goal());
        }
        p.playSound(Sound.sound(Key.key("entity.player.levelup"), Sound.Source.MASTER, 0.8f, 1.2f), Sound.Emitter.self());
        dirty.add(p.getUniqueId());
        oui.toast(p, "Reward", "**+" + q.reward() + " coins** for " + q.title(), "emerald");
        return ok("+" + q.reward() + " coins");
    }

    private Map<String, Object> sell(Player p, String id) {
        Market.Offer o = Market.find(Market.SELL, id);
        Material m = o == null ? null : material(id);
        if (m == null) return fail(p, "Bram does not buy that");
        int have = count(p, m);
        if (have == 0) return fail(p, "You have no " + o.name());
        p.getInventory().removeItem(new ItemStack(m, have));
        int coins = have * o.price();
        profile(p).coins += coins;
        add(p, "earned", coins);
        p.playSound(Sound.sound(Key.key("entity.experience_orb.pickup"), Sound.Source.MASTER, 0.8f, 1f), Sound.Emitter.self());
        oui.toast(p, "Sold", have + " " + o.name() + " for **" + coins + (coins == 1 ? " coin**" : " coins**"), id);
        return ok("+" + coins);
    }

    private Map<String, Object> buy(Player p, String id) {
        Market.Offer o = Market.find(Market.BUY, id);
        Material m = o == null ? null : material(id);
        if (m == null) return fail(p, "Bram does not sell that");
        Profile pr = profile(p);
        if (pr.coins < o.price()) return fail(p, "Not enough coins");
        pr.coins -= o.price();
        HashMap<Integer, ItemStack> left = p.getInventory().addItem(new ItemStack(m, o.count()));
        for (ItemStack s : left.values()) p.getWorld().dropItem(p.getLocation(), s);
        dirty.add(p.getUniqueId());
        p.playSound(Sound.sound(Key.key("entity.villager.yes"), Sound.Source.MASTER, 0.7f, 1f), Sound.Emitter.self());
        oui.toast(p, "Bought", o.count() + " " + o.name() + " for **" + o.price() + " coins**", id);
        return ok("-" + o.price());
    }

    private Map<String, Object> upgrade(Player p, String id) {
        Upgrades.Upgrade u = Upgrades.find(id);
        if (u == null) return fail(p, "No such upgrade");
        Profile pr = profile(p);
        int level = pr.level(u.id());
        if (level >= u.max()) return fail(p, u.name() + " is maxed");
        if (pr.coins < u.costs()[level]) return fail(p, "Not enough coins");
        pr.coins -= u.costs()[level];
        pr.upgrades.put(u.id(), level + 1);
        if (u == Upgrades.BORDER && here(p)) border(p, pr);
        add(p, "upgrades", 1);
        p.playSound(Sound.sound(Key.key("block.beacon.power_select"), Sound.Source.MASTER, 0.8f, 1.2f), Sound.Emitter.self());
        oui.toast(p, "Upgrade", "**" + u.name() + "** is now level " + (level + 1), u.icon());
        return ok(u.name() + " " + (level + 1));
    }

    private static Map<String, Object> ok(String message) { return Map.of("ok", true, "message", message); }

    private static Map<String, Object> fail(Player p, String message) {
        p.playSound(Sound.sound(Key.key("entity.villager.no"), Sound.Source.MASTER, 0.7f, 1f), Sound.Emitter.self());
        p.sendActionBar(Component.text(message, NamedTextColor.RED));
        return Map.of("ok", false, "message", message);
    }

    private static Material material(String id) { return Material.matchMaterial(id); }

    private static int count(Player p, Material m) {
        int n = 0;
        if (m == null) return 0;
        for (ItemStack s : p.getInventory().getStorageContents()) if (s != null && s.getType() == m) n += s.getAmount();
        return n;
    }

    // ── Saving ────────────────────────────────────────────────────────────

    private File file() { return new File(plugin.getDataFolder(), "players.yml"); }

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file());
        for (String k : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(k);
            if (s != null) profiles.put(UUID.fromString(k), Profile.load(s));
        }
    }

    void save() {
        YamlConfiguration y = new YamlConfiguration();
        profiles.forEach((id, p) -> p.save(y.createSection(id.toString())));
        try {
            y.save(file());
        } catch (IOException e) {
            plugin.getLogger().warning("could not save players.yml: " + e);
        }
    }
}
