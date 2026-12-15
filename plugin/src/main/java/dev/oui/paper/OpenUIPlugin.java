package dev.oui.paper;

import dev.oui.lang.Library;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.ArrayList;
import dev.oui.lang.Js;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * OpenUI for Paper: OpenUI Lang programs (screen files, or streamed from the model) painted on
 * walls of maps. Players need no mod and no resource pack; they use a screen by looking at it and
 * clicking, and type text in chat.
 *
 * <p>Walls are personal (opened by command, they hang in front of the player) or boards (placed
 * in the world by an admin; every player near one sees and uses their own copy of it).
 */
public final class OpenUIPlugin extends JavaPlugin implements Listener {

    static final List<String> BUNDLED = List.of("hub", "welcome", "status", "shop", "settings", "quest", "controls", "terminal", "questlog", "nametag", "oui-settings", "oui-tutorial");

    /** Each player's own settings (text size, sidebar, pop-ups, sounds, tutorial). */
    final Prefs prefs = new Prefs(this);

    /** The screen the gear button on every menu opens (config player-settings; "" hides the button). */
    String settingsScreen() { return getConfig().getString("player-settings", "oui-settings"); }

    String tutorialScreen() { return getConfig().getString("tutorial.screen", "oui-tutorial"); }
    static final List<String> THEMES = List.of("burn", "cyberpunk", "vanilla", "medieval", "blueprint");

    private volatile Library library;
    private Path screens;
    private WatchService watcher;
    private volatile Assistant assistant;
    /** A model another plugin set; null: the built-in Claude. */
    private volatile Model model;
    private Claude claude;

    private synchronized Assistant assistant() {
        if (assistant == null) assistant = new Assistant(this);
        return assistant;
    }

    /** The model that answers now. Claude is created on first use, so the server starts without credentials. */
    synchronized Model model() {
        if (model != null) return model;
        if (claude == null) {
            reloadConfig();
            claude = new Claude(this, getConfig().getString("anthropic-api-key", ""), getConfig().getString("model", "claude-opus-5-5"),
                getConfig().getString("effort", "low"), getConfig().getLong("max-tokens", 8000));
        }
        return claude;
    }

    /**
     * API: brings your own model for the assistant ({@code /oui ask}, the terminal, {@code @ToAssistant}):
     * another provider, a local model, a scripted one. null puts the built-in Claude back.
     */
    public void setModel(Model model) { this.model = model; }

    /** API: whether the assistant can answer: a model was set, or an Anthropic key is in the config or ANTHROPIC_API_KEY. */
    public boolean hasModel() {
        if (model != null) return true;
        String key = getConfig().getString("anthropic-api-key", ""), env = System.getenv("ANTHROPIC_API_KEY");
        return key != null && !key.isBlank() || env != null && !env.isBlank();
    }

    /** API: the name of the model that answers ({@link Model#name()}, or the configured Claude model), or null if none can. */
    public String modelName() {
        Model m = model;
        return m != null ? m.name() : hasModel() ? getConfig().getString("model", "claude-opus-5-5") : null;
    }

    /**
     * API: the same as {@code /oui ask <prompt>} for that player: the model builds a UI and it
     * streams onto their personal wall. False if no model can answer.
     */
    public boolean ask(Player player, String prompt) {
        if (!hasModel() || prompt == null || prompt.isBlank()) return false;
        run(player, () -> {
            if (mustFinish(player)) return;
            pauseTalk(player);
            withAssistant(player, a -> a.ask(player, prompt, personal(player)));
        });
        return true;
    }

    Library library() { return library; }

    // ── Components ────────────────────────────────────────────────────────

    /** Custom components (template files and code) on top of the built-in ones. */
    private final Components components = new Components(() -> library, getLogger());
    private volatile String systemPrompt;

    Components components() { return components; }

    /**
     * API for other plugins: adds (or, with a built-in's name, replaces) a component. The model
     * learns it at once, and open walls repaint with it. Example:
     * <pre>{@code
     * OpenUIPlugin oui = (OpenUIPlugin) Bukkit.getPluginManager().getPlugin("OpenUI");
     * oui.registerComponent("Coins", "The player's coin balance", List.of(new Components.Prop("amount", "number", true)),
     *     false, (el, ctx) -> ctx.block(20, 4, (x, y, w, chars) ->
     *         ctx.surface().text("⛃ " + el.props.get("amount"), x, y, ctx.tone("gold"), 2, true, false)));
     * }</pre>
     */
    public void registerComponent(String name, String description, List<Components.Prop> props, boolean card, Components.Renderer renderer) {
        components.register(name, description, props, card, renderer);
        rebuildLibrary();
        refreshAll();
    }

    /** API for other plugins: removes a component added with {@link #registerComponent}. */
    public void unregisterComponent(String name) {
        components.unregister(name);
        rebuildLibrary();
        refreshAll();
    }

    /** The prompt for the model, listing built-in and custom components. */
    String systemPrompt() { return systemPrompt; }

    /** Rebuilds the library and prompt after components change. */
    void rebuildLibrary() {
        var extra = components.specs();
        library = McLibrary.library(extra);
        systemPrompt = McLibrary.systemPrompt(extra, new java.util.LinkedHashMap<>(toolDocs));
        try {
            Files.writeString(getDataFolder().toPath().resolve("library.json"), JsonOut.stringify(McLibrary.spec(extra)));
            Files.writeString(getDataFolder().toPath().resolve("system-prompt.txt"), systemPrompt);
        } catch (IOException e) {
            getLogger().warning("could not write library.json: " + e);
        }
    }

    static final List<String> BUNDLED_COMPONENTS = List.of("QuestCard", "Banner");

    private void loadComponents() {
        Path dir = getDataFolder().toPath().resolve("components");
        try {
            Files.createDirectories(dir);
            for (String name : BUNDLED_COMPONENTS) {
                Path target = dir.resolve(name + ".oui");
                if (Files.exists(target)) continue;
                try (InputStream in = getResource("components/" + name + ".oui")) {
                    if (in != null) Files.copy(in, target);
                }
            }
        } catch (IOException e) {
            getLogger().warning("could not write the bundled components: " + e);
        }
        components.loadTemplates(dir);
        rebuildLibrary();
    }

    /** Which backend draws walls: display entities (default) or maps. */
    boolean displays() { return !"maps".equalsIgnoreCase(getConfig().getString("renderer", "displays")); }

    Backend backend() {
        return "maps".equalsIgnoreCase(getConfig().getString("renderer", "displays")) ? new MapBackend(this) : new DisplayBackend(this);
    }

    // ── Walls ─────────────────────────────────────────────────────────────

    /** Every wall shown to a player: key "uuid" for the personal one, "uuid@board" for board views. */
    private final Map<String, Wall> walls = new ConcurrentHashMap<>();
    private volatile ClientAssets assets;
    private volatile McFont font = new McFont(null);
    private volatile Theme theme = Theme.defaults();
    private final Map<String, BufferedImage> faces = new ConcurrentHashMap<>();

    /** Themes other than the server's that a screen or a player asked for, by name (empty: no such file). */
    private final Map<String, java.util.Optional<Theme>> named = new ConcurrentHashMap<>();
    private final Map<java.util.UUID, String> playerThemes = new ConcurrentHashMap<>();

    Theme theme() { return theme; }

    /** A theme by name; null, blank or unknown gives the server's. */
    Theme theme(String name) {
        Theme server = theme;
        if (name == null || name.isBlank() || name.equals(server.name)) return server;
        String clean = name.replaceAll("[^A-Za-z0-9_\\-]", "");
        if (clean.isEmpty()) return server;
        return named.computeIfAbsent(clean, n -> {
            File file = getDataFolder().toPath().resolve("themes").resolve(n + ".yml").toFile();
            return file.isFile() ? java.util.Optional.of(Theme.load(file)) : java.util.Optional.empty();
        }).orElse(server);
    }

    String themeOf(Player p) { return p == null ? null : playerThemes.get(p.getUniqueId()); }

    /**
     * The look of everything this player sees from now on (menus, NPC walls, boards, HUD, toasts):
     * the name of a file in themes/, or null for the server's theme. A screen that names its own
     * theme (Screen options {theme: "..."}) keeps it. Lasts until the player leaves.
     */
    public void setTheme(Player player, String theme) {
        if (theme == null || theme.isBlank()) playerThemes.remove(player.getUniqueId());
        else playerThemes.put(player.getUniqueId(), theme);
        for (Wall w : walls.values()) if (w.player.equals(player)) w.refresh();
    }

    /** The names of the themes in plugins/OpenUI/themes. */
    public List<String> themes() { return themeNames(); }

    McFont mapFont() { return font; }

    static String key(Player p, String board) { return p.getUniqueId() + (board == null ? "" : "@" + board); }

    static String key(Wall w) { return key(w.player, w.board); }

    int columns() { return Math.max(2, Math.min(8, getConfig().getInt("map-screen.columns", 5))); }

    int rows() { return Math.max(2, Math.min(6, getConfig().getInt("map-screen.rows", 3))); }

    /** The player's personal wall, created (not yet hung) on first use. */
    /**
     * Whether the player's personal wall is one they have to finish (Screen option required, like
     * the tutorial): then nothing else opens over it. Tells them so in the action bar.
     */
    boolean mustFinish(Player p) {
        Wall w = walls.get(key(p, null));
        if (w == null || !w.shown() || !w.required()) return false;
        p.sendActionBar(Component.text("Finish this first", NamedTextColor.GOLD));
        return true;
    }

    /** A hit frees a player a locked wall holds still (Screen option lock). */
    @EventHandler(ignoreCancelled = true)
    public void onHurt(org.bukkit.event.entity.EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) for (Wall w : wallsOf(p)) w.release();
    }

    Wall personal(Player p) {
        return walls.computeIfAbsent(key(p, null), id -> new Wall(this, p, columns(), rows(), null, null, backend()));
    }


    // ── Tools for Query and Mutation from other plugins ───────────────────

    private final Map<String, java.util.function.BiFunction<Player, Map<String, Object>, Object>> tools = new ConcurrentHashMap<>();

    private final Map<String, String> toolDocs = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>());

    Map<String, java.util.function.BiFunction<Player, Map<String, Object>, Object>> tools() { return tools; }

    /**
     * API for other plugins: a tool screens can call with Query("name", {args}, default) for data
     * or Mutation("name", {args}) to change something. It gets the viewing player and the args
     * (numbers as Double) and returns plain values: Map, List, String, Double, Boolean. Runs on
     * the server thread.
     */
    public void registerTool(String name, java.util.function.BiFunction<Player, Map<String, Object>, Object> tool) {
        registerTool(name, "", tool);
    }

    /**
     * The same, with a line for the model: what the tool is (Query or Mutation), its args and
     * what it returns, e.g. "Query. {} → {balance: number}". With it the AI can use the tool.
     */
    public void registerTool(String name, String description, java.util.function.BiFunction<Player, Map<String, Object>, Object> tool) {
        tools.put(name, tool);
        toolDocs.put(name, description == null ? "" : description);
        if (library != null) rebuildLibrary();
    }

    /** API: opens a screen file on the player's personal wall. */
    public boolean openScreen(Player player, String screen) { return openScreen(player, screen, false, 0, false); }

    /** The screen a command opens: "oui open <screen>" for oneself, or a shortcut (/menu). Else null. */
    String screenOf(String command) {
        String[] a = command.trim().split("\\s+");
        if (a.length >= 2 && a.length <= 3 && a[0].equalsIgnoreCase("oui") && a[1].equalsIgnoreCase("open")) return a.length == 3 ? a[2] : "hub";
        ConfigurationSection s = getConfig().getConfigurationSection("shortcuts");
        return a.length == 1 && s != null ? s.getString(a[0].toLowerCase(Locale.ROOT)) : null;
    }

    /**
     * Shows a screen on a wall that already hangs (a board or an NPC's wall), for its player only.
     * Close on a board goes back to the board's own screen.
     */
    boolean openOn(Wall w, String screen) {
        String text;
        try {
            text = readScreen(screen);
        } catch (IOException e) {
            return false;
        }
        run(w.player, () -> {
            if (walls.get(key(w)) != w) return; // taken down meanwhile
            Session s = open(w, "screen:" + screen);
            if (screen.equals("terminal")) s.onAssistant = ev -> withAssistant(w.player, a -> a.onEvent(w.player, ev, w));
            s.setProgram(text);
        });
        return true;
    }

    /** API: refreshes every wall of a player (re-runs its queries), e.g. after their data changed. */
    public void refresh(Player player) {
        for (Wall w : wallsOf(player)) {
            Session s = w.session();
            if (s != null) run(player, s::refetchAll);
        }
    }
    // ── NPCs ──────────────────────────────────────────────────────────────

    /** Board name of the wall an NPC opened (one per player). */
    static final String NPC = "@npc";
    /** Board name prefix of name tag walls: "@tag:<npc uuid>" (one per player and NPC). */
    static final String TAGS = "@tag:";
    final Npcs npcs = new Npcs(this);
    /** The NPC each player talks to, for the "npc" query (name, skin) in its screen. */
    private final Map<java.util.UUID, org.bukkit.entity.Entity> talkingTo = new ConcurrentHashMap<>();

    org.bukkit.entity.Entity talkingTo(Player p) { return talkingTo.get(p.getUniqueId()); }

    /**
     * Opens an NPC's screen as a compact wall beside it (to its right as the player sees it, at
     * head height), facing the player. It stays at that spot until they walk away or close it.
     * The size is the config's npc-wall, or the NPC's tag "oui-size:5x3".
     */
    public void openNpc(Player p, org.bukkit.entity.Entity npc, String screen) {
        String text;
        try {
            text = readScreen(screen);
        } catch (IOException e) {
            p.sendMessage(Component.text("This NPC shows " + screen + ".oui, which is missing.", NamedTextColor.RED));
            return;
        }
        if (mustFinish(p)) return;
        String k = key(p, NPC);
        // Talking to an NPC puts the menu away (see openScreen), without bringing back a talk it paused.
        paused.remove(p.getUniqueId());
        Wall mine = walls.get(key(p, null));
        if (mine != null && mine.shown()) closeScreen(mine);
        Wall old = walls.remove(k);
        if (old != null) {
            if (old.session() != null) old.session().dispose();
            old.close(false);
        }
        int cols = Math.max(2, Math.min(8, getConfig().getInt("npc-wall.columns", 4)));
        int rows = Math.max(2, Math.min(6, getConfig().getInt("npc-wall.rows", 2)));
        boolean sized = false;
        for (String tag : npc.getScoreboardTags()) {
            var m = java.util.regex.Pattern.compile("oui-size:(\\d)x(\\d)").matcher(tag);
            if (m.matches()) { sized = true; cols = Math.max(2, Math.min(8, Integer.parseInt(m.group(1)))); rows = Math.max(2, Math.min(6, Integer.parseInt(m.group(2)))); }
        }
        org.bukkit.Location l = npc.getLocation();
        double tx = l.getX() - p.getLocation().getX(), tz = l.getZ() - p.getLocation().getZ();
        int dx = 0, dz = 0;
        if (Math.abs(tx) > Math.abs(tz)) dx = tx > 0 ? 1 : -1;
        else dz = tz >= 0 ? 1 : -1;
        // The wall goes beside the NPC on the side of the player's view center (so it is on
        // screen), level with it and a block of air between; a 2-row dialog floats at head height.
        // Unless the player has another wall there (a board): then the other side.
        org.bukkit.util.Vector look = p.getLocation().getDirection();
        int preferred = look.getX() * tz - look.getZ() * tx > 0.3 ? -1 : 1; // NPC right of center: wall to its left
        int topRow = l.getBlockY() + (rows <= 2 ? rows : rows - 1);
        Wall.Anchor anchor = null;
        int speaker = 0;
        for (int side : new int[] {preferred, -preferred}) {
            int half = (cols - 1) / 2, off = side > 0 ? half + 2 : cols - half + 1;
            var a = new Wall.Anchor(l.getWorld(), l.getBlockX() - dz * side * off, topRow, l.getBlockZ() + dx * side * off, dx, dz);
            if (anchor == null) { anchor = a; speaker = -side; }
            if (!crowded(p, a, cols, rows)) { anchor = a; speaker = -side; break; }
        }
        Wall w = new Wall(this, p, cols, rows, anchor, NPC, backend());
        w.roomy = !sized;
        if (displays()) {
            // Display walls float over the NPC's head, a bit smaller than map size, turned to the
            // player: in view from up close too.
            w.scale((float) getConfig().getDouble("npc-wall.scale", 0.75));
            w.follow(npc, 0);
        } else {
            w.follow(npc, -speaker);
        }
        walls.put(k, w);
        talkingTo.put(p.getUniqueId(), npc);
        closeTag(p, npc);
        npcs.talk(p, npc);
        Session s = open(w, "screen:" + screen);
        if (screen.equals("terminal")) s.onAssistant = ev -> withAssistant(p, a -> a.onEvent(p, ev, w));
        s.setProgram(text);
    }

    /**
     * Hangs an NPC's name tag for one player: a passive 3x1 wall floating over its head, turned to
     * them, showing the NPC's tag screen (oui-tag:<screen>, default nametag.oui). Only on a
     * backend that can move (display entities); maps keep the vanilla name.
     */
    void openTag(Player p, org.bukkit.entity.Entity npc) {
        String k = key(p, TAGS + npc.getUniqueId());
        if (walls.containsKey(k) || !displays()) return;
        String screen = Npcs.tagScreen(npc), text;
        try {
            text = readScreen(screen);
        } catch (IOException e) {
            return;
        }
        org.bukkit.Location l = npc.getLocation();
        Wall w = new Wall(this, p, 3, 1, new Wall.Anchor(l.getWorld(), l.getBlockX(), l.getBlockY() + 2, l.getBlockZ(), 0, 1), TAGS + npc.getUniqueId(), backend());
        w.hover(npc, 2.95);
        walls.put(k, w);
        open(w, "screen:" + screen).setProgram(text);
    }

    /** Takes a player's name tag over an NPC down (while they talk to it, the bubble names it). */
    void closeTag(Player p, org.bukkit.entity.Entity npc) {
        Wall w = walls.get(key(p, TAGS + npc.getUniqueId()));
        if (w != null) closeScreen(w);
    }

    /** Whether the player's personal wall (the F menu, a /oui open screen) is up. */
    boolean menuOpen(Player p) {
        Wall w = walls.get(key(p, null));
        return w != null && w.shown();
    }

    /** Whether the player talks to any NPC: name tags step aside (they would peek out behind the bubble). */
    boolean inTalk(Player p) {
        Wall w = walls.get(key(p, NPC));
        return w != null && w.shown();
    }

    /** Whether the player is talking to this NPC right now. */
    boolean talking(Player p, org.bukkit.entity.Entity npc) {
        Wall w = walls.get(key(p, NPC));
        return w != null && w.shown() && talkingTo(p) == npc;
    }

    /** Whether a wall at this anchor would touch another wall of the player. */
    private boolean crowded(Player p, Wall.Anchor a, int cols, int rows) {
        int half = (cols - 1) / 2;
        for (Wall o : wallsOf(p)) {
            if (o.board != null && o.board.startsWith("@")) continue; // NPC talk and name tags float
            for (int i = 0; i < cols; i++) {
                for (int j = 0; j < rows; j++) {
                    if (o.near(a.world(), a.x() - a.dz() * (i - half), a.topRow() - j, a.z() + a.dx() * (i - half))) return true;
                }
            }
        }
        return false;
    }

    /** When each player last opened an NPC: one right click can arrive as two events. */
    private final Map<java.util.UUID, Long> npcClicks = new ConcurrentHashMap<>();

    /**
     * Right click on an NPC. Clients send it as "interact at" for some entities (mannequins and
     * armor stands, which then get no plain "interact"), as plain "interact" for others, or both:
     * whichever comes first opens the screen.
     */
    @EventHandler
    public void onInteractEntity(org.bukkit.event.player.PlayerInteractEntityEvent e) {
        for (Wall w : wallsOf(e.getPlayer())) {
            if (!w.owns(e.getRightClicked().getEntityId())) continue;
            // The click box of a wall that floats free: a right-click on it.
            e.setCancelled(true);
            if (e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) w.click();
            return;
        }
        String screen = Npcs.screen(e.getRightClicked());
        if (screen == null) return;
        e.setCancelled(true); // no trading screen, no armor stand fiddling
        if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        if (wallBefore(p, e.getRightClicked())) return; // the click was meant for a wall in front of the NPC
        clickNpc(p, e.getRightClicked(), screen);
    }

    /** Opens an NPC for a click, once per click (one click can arrive as several events). */
    private void clickNpc(Player p, org.bukkit.entity.Entity npc, String screen) {
        long now = System.currentTimeMillis();
        Long last = npcClicks.put(p.getUniqueId(), now);
        if (last != null && now - last < 300) return;
        if (talking(p, npc)) return; // already talking: keep the page
        openNpc(p, npc, screen);
    }

    /** Whether one of the player's walls is under the crosshair in front of this entity. */
    private boolean wallBefore(Player p, org.bukkit.entity.Entity npc) {
        Wall w = aimed(p);
        return w != null && w.aimDistance() < p.getEyeLocation().distance(npc.getLocation().add(0, 1, 0)) - 0.4;
    }

    /**
     * The NPC under the crosshair up to 6 blocks away, unless a block or a wall is in front of it.
     * Clients only send entity clicks within 3 blocks: a swing (left click) at a farther NPC, or
     * any click at one with a wall behind it, still reaches the NPC this way.
     */
    private org.bukkit.entity.Entity npcAimed(Player p) {
        var eye = p.getEyeLocation();
        var hit = p.getWorld().rayTraceEntities(eye, eye.getDirection(), 6, 0.1, x -> x != p && Npcs.screen(x) != null);
        if (hit == null || hit.getHitEntity() == null) return null;
        double d = hit.getHitPosition().distance(eye.toVector());
        var block = p.getWorld().rayTraceBlocks(eye, eye.getDirection(), 6, org.bukkit.FluidCollisionMode.NEVER, true);
        if (block != null && block.getHitPosition().distance(eye.toVector()) < d) return null;
        Wall w = aimed(p);
        // Its own speech bubble beside it wins: the NPC is already talking.
        if (w != null && (w.aimDistance() < d || talking(p, hit.getHitEntity()))) return null;
        return hit.getHitEntity();
    }

    @EventHandler
    public void onAttackNpc(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        String screen = Npcs.screen(e.getAttacked());
        if (screen == null) return;
        e.setCancelled(true);
        if (!wallBefore(e.getPlayer(), e.getAttacked())) clickNpc(e.getPlayer(), e.getAttacked(), screen);
    }

    /** The "interact at" event has its own handler list in Bukkit: route it to the same place. */
    @EventHandler
    public void onInteractAtEntity(org.bukkit.event.player.PlayerInteractAtEntityEvent e) { onInteractEntity(e); }

    // ── Opening screens anywhere ──────────────────────────────────────────

    /** The swap-hands key (F) opens the hotkey screen on the personal wall, or closes the wall. */
    @EventHandler
    public void onSwapHands(org.bukkit.event.player.PlayerSwapHandItemsEvent e) {
        // Sneak + F: the sidebar on or off.
        if (e.getPlayer().isSneaking() && huds.containsKey(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
            toggleHud(e.getPlayer());
            return;
        }
        String screen = hotkeyScreen(e.getPlayer());
        if (screen == null || screen.isBlank()) return;
        e.setCancelled(true);
        hotkey(e.getPlayer(), screen);
    }

    private final Map<String, String> worldHotkeys = new ConcurrentHashMap<>();

    /** API: what F opens in a world (null: the config's choice), e.g. an island menu in a skyblock world. */
    public void setHotkeyScreen(String world, String screen) {
        if (screen == null) worldHotkeys.remove(world);
        else worldHotkeys.put(world, screen);
    }

    /** The screen F opens for a player: per world (API, then config hotkey-screens), else hotkey-screen. */
    private String hotkeyScreen(Player p) {
        String world = p.getWorld().getName();
        String api = worldHotkeys.get(world);
        return api != null ? api : getConfig().getString("hotkey-screens." + world, getConfig().getString("hotkey-screen", ""));
    }

    private void hotkey(Player p, String screen) {
        Wall w = walls.get(key(p, null));
        if (mustFinish(p)) return;
        if (w != null && w.shown()) closeScreen(w);
        else if (!openScreen(p, screen, false, 0)) p.sendActionBar(Component.text("F opens " + screen + ".oui, which is missing", NamedTextColor.RED));
    }

    /** Shortcut commands from the config (/quests, /menu …) open their screen (not when another plugin blocked the command, e.g. before login). */
    @EventHandler(ignoreCancelled = true)
    public void onShortcut(org.bukkit.event.player.PlayerCommandPreprocessEvent e) {
        ConfigurationSection s = getConfig().getConfigurationSection("shortcuts");
        if (s == null) return;
        String cmd = e.getMessage().substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT);
        String screen = s.getString(cmd);
        if (screen == null) return;
        e.setCancelled(true);
        if (!openScreen(e.getPlayer(), screen, false, 0))
            e.getPlayer().sendMessage(Component.text("No screen " + screen + ".oui", NamedTextColor.RED));
    }

    List<Wall> wallsOf(Player p) {
        String prefix = p.getUniqueId().toString();
        List<Wall> out = new ArrayList<>();
        for (var e : walls.entrySet()) if (e.getKey().startsWith(prefix) && e.getValue().player == p) out.add(e.getValue());
        return out;
    }

    /** The wall under the player's crosshair, if any. */
    private Wall aimed(Player p) {
        // A menu opened in front of a board covers it: the nearest wall on the look ray gets the click.
        Wall best = null;
        for (Wall w : wallsOf(p)) if (w.aimed() && (best == null || w.aimDistance() < best.aimDistance())) best = w;
        return best;
    }

    private Wall focusedWall(Player p) {
        for (Wall w : wallsOf(p)) if (w.focused()) return w;
        return null;
    }

    /** A new program on a wall: the wall's old session ends. */
    Session open(Wall w, String source) {
        Session old = w.session();
        if (old != null) old.dispose();
        // Another screen on the wall: the assistant starts over there (no old talk carried into a fresh terminal).
        if (assistant != null && !source.equals("assistant")) assistant.forget(key(w));
        return new Session(this, w.player, source, w);
    }

    Session open(Player player, String source) { return open(personal(player), source); }

    /** Close on a personal wall takes it down (burning away); on a board it returns to the board's screen. */
    void closeScreen(Wall w) {
        if (w.fixed()) {
            Board b = boards.get(w.board);
            if (assistant != null) assistant.forget(key(w));
            if (b != null) startBoard(w, b);
            return;
        }
        if (walls.remove(key(w), w)) {
            Session s = w.session();
            if (s != null) s.dispose();
            w.close(true);
            if (w.board == null) resume(w.player);
            if (TOAST.equals(w.board)) after(w.player, () -> nextToast(w.player), 8);
        }
    }

    // ── Heads-up panels ───────────────────────────────────────────────────

    /** Board names of the heads-up panels: the one that stays (a sidebar) and toasts. */
    static final String HUD = "@hud", TOAST = "@toast";
    private final Map<java.util.UUID, String> huds = new ConcurrentHashMap<>();
    private final Map<java.util.UUID, java.util.ArrayDeque<String>> toasts = new ConcurrentHashMap<>();

    /**
     * API: keeps a screen on the player's own screen, at the right edge like a scoreboard (the
     * screen can move it: Screen(..., "hud", {anchor: "top-left", width: 2, height: 3})). It rides
     * along and turns with the camera; its queries refresh with {@link #refresh}. null takes it down.
     * Needs the displays renderer.
     */
    public boolean hud(Player p, String screen) {
        String text = null;
        if (screen != null) {
            try {
                text = readScreen(screen);
            } catch (IOException e) {
                return false;
            }
        }
        if (!(backend() instanceof DisplayBackend)) return false;
        String program = text;
        run(p, () -> {
            Wall old = walls.remove(key(p, HUD));
            if (old != null) {
                if (old.session() != null) old.session().dispose();
                old.close(false);
            }
            if (program == null) { huds.remove(p.getUniqueId()); return; }
            huds.put(p.getUniqueId(), screen);
            if (!prefs.sidebar(p)) return; // the player put it away: it stays away
            Wall w = new Wall(this, p, 2, 3, null, HUD, backend());
            w.hud("top-right");
            walls.put(key(p, HUD), w);
            open(w, "screen:" + screen).setProgram(program);
        });
        return true;
    }

    /** The lowest point of the player's other heads-up panels on that side (blocks in front of the eyes), or null. */
    Float hudBottom(Player p, Wall self, String side) {
        Float low = null;
        for (Wall w : wallsOf(p)) {
            if (w == self) continue;
            Float b = w.hudBottom(side);
            if (b != null && (low == null || b < low)) low = b;
        }
        return low;
    }

    /** Puts the player's heads-up panel away, or brings it back; false if they have none. */
    public boolean toggleHud(Player p) {
        String screen = huds.get(p.getUniqueId());
        if (screen == null) return false;
        if ("auto".equals(prefs.get(p, "sidebar"))) {
            // It pops up by itself when it changes; sneak + F shows it now, for a moment.
            Wall w = walls.get(key(p, HUD));
            if (w != null) run(p, w::peek);
            p.sendActionBar(Component.text("Sidebar shows when it changes · settings: Sidebar", NamedTextColor.GRAY));
        } else if (!prefs.on(p, "sidebar")) {
            prefs.set(p, "sidebar", "on");
            hud(p, screen);
            p.sendActionBar(Component.text("Sidebar on", NamedTextColor.GRAY));
        } else {
            prefs.set(p, "sidebar", "off");
            run(p, () -> {
                Wall w = walls.remove(key(p, HUD));
                if (w != null) {
                    if (w.session() != null) w.session().dispose();
                    w.close(true);
                }
            });
            p.sendActionBar(Component.text("Sidebar off · sneak + F brings it back", NamedTextColor.GRAY));
        }
        return true;
    }

    /** Whether the player's crosshair is on one of their walls (a board, a menu, a bubble). */
    boolean aimsAtWall(Player p, double within) {
        Wall w = aimed(p);
        return w != null && !NPC.equals(w.board) && w.aimDistance() < within;
    }

    /** API: a short message that pops up at the bottom right of the player's screen for a few seconds. */
    public void toast(Player p, String title, String text, String icon) {
        String body = (icon == null || icon.isBlank() ? "" : ":" + icon.replaceAll("[^a-z0-9_]", "") + ": ") + (text == null ? "" : text);
        toastProgram(p, "root = Screen(" + quote(title) + ", [Text(" + quote(body) + ")], \"hud\", {anchor: \"bottom-right\", width: 2, height: 1, duration: " + prefs.toastSeconds(p) + "})");
    }

    /** API: a toast from OpenUI Lang (a Screen with style "hud"; options.duration in seconds, default 4). One at a time: the next waits. */
    public void toastProgram(Player p, String program) {
        if (!(backend() instanceof DisplayBackend)) {
            p.sendActionBar(net.kyori.adventure.text.Component.text(program.replaceAll(".*Screen\\(\"([^\"]*)\".*", "$1")));
            return;
        }
        run(p, () -> {
            toasts.computeIfAbsent(p.getUniqueId(), u -> new java.util.ArrayDeque<>()).add(program);
            if (!walls.containsKey(key(p, TOAST))) nextToast(p);
        });
    }

    private void nextToast(Player p) {
        var queue = toasts.get(p.getUniqueId());
        String program = queue == null ? null : queue.poll();
        if (program == null || !p.isOnline() || walls.containsKey(key(p, TOAST))) return;
        Wall w = new Wall(this, p, 2, 1, null, TOAST, backend());
        w.hud("bottom-right");
        walls.put(key(p, TOAST), w);
        open(w, "toast").setProgram(program);
    }

    /** An OpenUI Lang string literal. */
    static String quote(String v) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : (v == null ? "" : v).toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> b.append(c);
            }
        }
        return b.append('"').toString();
    }

    /** NPCs whose talk the menu paused, per player (see openScreen). */
    private final Map<java.util.UUID, org.bukkit.entity.Entity> paused = new ConcurrentHashMap<>();

    /** The menu closed: a talk it paused comes back, if the player is still near that NPC. */
    private void resume(Player p) {
        org.bukkit.entity.Entity npc = paused.remove(p.getUniqueId());
        if (npc == null || !npc.isValid() || !p.isOnline() || npc.getWorld() != p.getWorld()) return;
        if (npc.getLocation().distance(p.getLocation()) > getConfig().getDouble("npc-wall.close-distance", 6)) return;
        String screen = Npcs.screen(npc);
        if (screen != null) openNpc(p, npc, screen);
    }

    /** Takes down the walls that follow the player around: the personal one and an NPC's. */
    private void closePersonal(Player p) {
        paused.remove(p.getUniqueId()); // closing everything (world change, /oui close): no talk comes back
        for (String board : new String[]{null, NPC}) {
            Wall w = walls.get(key(p, board));
            if (w != null) closeScreen(w);
        }
    }

    // ── Themes and client assets ──────────────────────────────────────────

    private void loadTheme() {
        Path dir = getDataFolder().toPath().resolve("themes");
        try {
            Files.createDirectories(dir);
            for (String name : THEMES) {
                Path target = dir.resolve(name + ".yml");
                if (Files.exists(target)) continue;
                try (InputStream in = getResource("themes/" + name + ".yml")) {
                    if (in != null) Files.copy(in, target);
                }
            }
        } catch (IOException e) {
            getLogger().warning("could not write the bundled themes: " + e);
        }
        String name = getConfig().getString("map-screen.theme", "burn");
        File file = dir.resolve(name.replaceAll("[^A-Za-z0-9_\\-]", "") + ".yml").toFile();
        theme = file.isFile() ? Theme.load(file) : Theme.defaults();
        named.clear();
        if (!file.isFile()) getLogger().warning("theme " + name + " not found in " + dir + "; using the built-in look");
    }

    private void loadMapAssets() {
        reloadConfig();
        loadTheme();
        if (assets == null) assets = new ClientAssets(getLogger());
        boolean download = getConfig().getBoolean("map-screen.download-client-assets", true);
        Bukkit.getAsyncScheduler().runNow(this, t -> {
            long t0 = System.nanoTime();
            assets.load(getDataFolder().toPath().resolve("cache"), Bukkit.getMinecraftVersion(), download);
            if (assets.ready()) {
                font = new McFont(assets);
                getLogger().info(String.format("Map screens use the Minecraft %s font and icons (%.0f ms)", Bukkit.getMinecraftVersion(), (System.nanoTime() - t0) / 1e6));
                refreshAll();
            }
        });
    }

    private void refreshAll() {
        walls.values().forEach(w -> run(w.player, w::refresh));
    }

    private static final Map<String, String> ICON_TEXTURES = Map.ofEntries(
        Map.entry("heart", "gui/sprites/hud/heart/full"), Map.entry("hunger", "gui/sprites/hud/food_full"),
        Map.entry("armor", "gui/sprites/hud/armor_full"), Map.entry("grass_block", "block/grass_block_side"),
        Map.entry("crafting_table", "block/crafting_table_front"), Map.entry("furnace", "block/furnace_front"),
        Map.entry("tnt", "block/tnt_side"), Map.entry("pumpkin", "block/pumpkin_side"), Map.entry("bookshelf", "block/bookshelf"),
        Map.entry("enchanting_table", "block/enchanting_table_top"), Map.entry("snow_block", "block/snow"),
        Map.entry("sunflower", "block/sunflower_front"), Map.entry("command_block", "block/command_block_front"),
        Map.entry("chest", "item/chest_minecart"), Map.entry("crossbow", "item/crossbow_standby"), Map.entry("clock", "item/clock_00"),
        Map.entry("compass", "item/compass_00"));

    /** A 16x16 icon for an item id from the client textures, or null. */
    BufferedImage mapIcon(String id) {
        if (assets == null) return null;
        if (id.equals("player_head") || id.equals("head")) return face("Steve");
        String path = ICON_TEXTURES.get(id);
        BufferedImage img = path != null ? assets.texture(path) : null;
        return img != null ? img : assets.icon(id);
    }

    /** Any client texture by path (e.g. "block/fire_0"), or null. */
    BufferedImage mapTexture(String path) {
        return assets == null ? null : assets.texture(path);
    }

    /** A player's face (8x8, hat layer on top): online players' real skin, loaded once; Steve until then. */
    BufferedImage face(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        var cached = faces.get(key);
        if (cached != null) return cached;
        if (assets == null) return null;
        var steve = faceOf(assets.texture("entity/player/wide/steve"));
        if (steve == null) return null;
        faces.put(key, steve);
        Player p = Bukkit.getPlayerExact(name);
        if (p != null) loadFace(key, name, p.getPlayerProfile().getTextures().getSkin());
        else if (name.matches("[A-Za-z0-9_]{3,16}")) {
            // Not online (an NPC with a real player's skin): ask Mojang for the profile.
            Bukkit.createProfile(name).update().thenAccept(profile -> loadFace(key, name, profile.getTextures().getSkin()));
        }
        return steve;
    }

    private void loadFace(String key, String name, java.net.URL skin) {
        if (skin == null) return;
        Bukkit.getAsyncScheduler().runNow(this, t -> {
            try {
                var img = faceOf(javax.imageio.ImageIO.read(skin));
                if (img == null) return;
                faces.put(key, img);
                refreshAll();
            } catch (IOException e) {
                getLogger().fine("skin of " + name + ": " + e);
            }
        });
    }

    private static BufferedImage faceOf(BufferedImage skin) {
        if (skin == null || skin.getWidth() < 64) return null;
        int s = skin.getWidth() / 64;
        var out = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
            int c = skin.getRGB((8 + x) * s, (8 + y) * s), hat = skin.getRGB((40 + x) * s, (8 + y) * s);
            out.setRGB(x, y, (hat >>> 24) > 128 ? hat : c | 0xFF000000);
        }
        return out;
    }

    // ── Input ─────────────────────────────────────────────────────────────

    @EventHandler
    public void onUnknownEntity(com.destroystokyo.paper.event.player.PlayerUseUnknownEntityEvent e) {
        for (Wall w : wallsOf(e.getPlayer())) if (w.owns(e.getEntityId())) run(e.getPlayer(), w::click);
    }

    @EventHandler
    public void onSwing(io.papermc.paper.event.player.PlayerArmSwingEvent e) {
        if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        org.bukkit.entity.Entity npc = npcAimed(e.getPlayer());
        if (npc != null) { clickNpc(e.getPlayer(), npc, Npcs.screen(npc)); return; }
        Wall w = aimed(e.getPlayer());
        if (w != null) w.click();
    }

    @EventHandler
    public void onInteract(org.bukkit.event.player.PlayerInteractEvent e) {
        // Stepping on a pressure plate or farmland is no click (it would open an NPC the player looks at).
        if (e.getAction() == org.bukkit.event.block.Action.PHYSICAL) return;
        org.bukkit.entity.Entity npc = npcAimed(e.getPlayer());
        if (npc != null) {
            e.setCancelled(true);
            if (e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) clickNpc(e.getPlayer(), npc, Npcs.screen(npc));
            return;
        }
        Wall w = aimed(e.getPlayer());
        // A personal wall stands right in front of the player: no block breaking through it either.
        if (w == null && walls.get(key(e.getPlayer(), null)) == null) return;
        e.setCancelled(true);
        if (w != null && e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) w.click();
    }

    @EventHandler
    public void onHeld(org.bukkit.event.player.PlayerItemHeldEvent e) {
        Wall w = aimed(e.getPlayer());
        if (w == null) return;
        // One step is the wheel; a jump is a number key, which keeps picking the hotbar slot. The
        // slot only stays put when the wheel moved a slider or turned a page.
        int delta = Math.floorMod(e.getNewSlot() - e.getPreviousSlot() + 4, 9) - 4;
        if (Math.abs(delta) == 1 && w.wheel(delta)) e.setCancelled(true);
    }

    /** While a text field is selected, the next chat message is its value (and is not broadcast). */
    @EventHandler
    public void onChat(io.papermc.paper.event.player.AsyncChatEvent e) {
        Wall w = focusedWall(e.getPlayer());
        if (w == null) return;
        e.setCancelled(true);
        String text = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(e.message());
        run(e.getPlayer(), () -> w.type(text));
    }

    @EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent e) {
        closePersonal(e.getPlayer());
        // Heads-up panels ride the player: they cannot come along to another world, so they are built anew.
        Player p = e.getPlayer();
        String screen = huds.get(p.getUniqueId());
        // (Unless the new world's own code changed or took it down meanwhile.)
        if (screen != null) after(p, () -> { if (screen.equals(huds.get(p.getUniqueId())) && walls.get(key(p, HUD)) != null) hud(p, screen); }, 5);
        Wall toast = walls.get(key(p, TOAST));
        if (toast != null) closeScreen(toast);
    }

    /** A new player gets the tutorial once (config tutorial.on-join), a moment after they arrive. */
    @EventHandler
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // A locked wall holds players with walk speed 0 (Wall.hold); a crash mid-lock would keep it.
        if (p.getWalkSpeed() == 0) p.setWalkSpeed(0.2f);
        if (!getConfig().getBoolean("tutorial.on-join", true) || !"new".equals(prefs.get(p, "tutorial"))) return;
        after(p, () -> {
            if (p.isOnline() && !menuOpen(p) && talkingTo(p) == null) openScreen(p, tutorialScreen());
        }, Math.max(20, getConfig().getInt("tutorial.delay-seconds", 4) * 20));
    }

    // ── Player settings and the setup check ───────────────────────────────

    /**
     * Built-in tools for the settings and tutorial screens: Query("oui_prefs") (the player's
     * settings and a check of every module), Mutation("oui_pref", {key, value}) ("next" cycles),
     * Mutation("oui_test", {what}) (toast, sidebar, sound) and Mutation("oui_tutorial", {state}).
     */
    private void registerPlayerTools() {
        registerTool("oui_prefs", (p, a) -> prefsInfo(p));
        registerTool("oui_pref", (p, a) -> {
            String key = Js.toStr(a.get("key")), value = prefs.set(p, key, Js.toStr(a.get("value")));
            if (value == null) return prefsInfo(p);
            switch (key) {
                case "sidebar", "side" -> {
                    String screen = huds.get(p.getUniqueId());
                    if (screen != null) {
                        if (prefs.sidebar(p)) hud(p, screen);
                        else run(p, () -> {
                            Wall w = walls.remove(key(p, HUD));
                            if (w != null) {
                                if (w.session() != null) w.session().dispose();
                                w.close(true);
                            }
                        });
                    }
                }
                case "size" -> {
                    // The open menu is put up again at the new size.
                    Wall w = walls.get(key(p, null));
                    if (w != null && w.shown()) run(p, w::resize);
                }
                default -> {}
            }
            return prefsInfo(p);
        });
        registerTool("oui_test", (p, a) -> {
            switch (Js.toStr(a.get("what"))) {
                case "toast" -> toast(p, "Pop-ups work", "This one stays " + prefs.toastSeconds(p) + " seconds.", "bell");
                case "sidebar" -> {
                    String screen = huds.get(p.getUniqueId());
                    if (!displays()) toast(p, "No sidebar", "The sidebar needs the displays renderer.", "barrier");
                    else if (screen == null) toast(p, "No sidebar here", "This world has none. It shows where a server gives you one.", "map");
                    else {
                        prefs.set(p, "sidebar", "on");
                        hud(p, screen);
                        toast(p, "Sidebar on", "Sneak + F hides it again.", "map");
                    }
                }
                case "sound" -> {
                    p.playSound(net.kyori.adventure.sound.Sound.sound(net.kyori.adventure.key.Key.key("entity.experience_orb.pickup"), net.kyori.adventure.sound.Sound.Source.MASTER, 1f, 1.2f));
                    toast(p, "Did you hear that?", prefs.on(p, "sounds") ? "UI sounds are on." : "UI sounds are off, so menus stay quiet.", "note_block");
                }
                default -> {}
            }
            return prefsInfo(p);
        });
        registerTool("oui_tutorial", (p, a) -> {
            String state = Js.toStr(a.get("state"));
            prefs.set(p, "tutorial", state);
            if (state.equals("skipped")) toast(p, "Tutorial skipped", "The gear on any menu brings it back.", "book");
            else if (state.equals("done")) toast(p, "Tutorial done", "Have fun! The gear on any menu opens your settings.", "nether_star");
            return prefsInfo(p);
        });
    }

    /** The player's settings, and every module checked: works, or what to do about it. */
    private Map<String, Object> prefsInfo(Player p) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        List<Object> settings = new ArrayList<>();
        for (Prefs.Pref f : Prefs.ALL) {
            String v = prefs.get(p, f.key());
            out.put(f.key(), v);
            if (f.key().equals("tutorial")) continue;
            settings.add(Map.of("key", f.key(), "label", f.label(), "icon", f.icon(), "value", v, "name", f.name(v)));
        }
        out.put("settings", settings);
        List<Object> modules = new ArrayList<>();
        int ok = 0;
        boolean disp = displays();
        String hk = hotkeyScreen(p), sidebar = huds.get(p.getUniqueId());
        boolean hkOk = hk != null && !hk.isBlank() && screenNames().contains(hk);
        boolean ai = hasModel();
        int npcCount = 0;
        for (org.bukkit.entity.Entity en : p.getWorld().getEntities()) if (Npcs.screen(en) != null) npcCount++;
        Object[][] rows = {
            {"Renderer", "painting", true, disp ? "Display entities: crisp text, smooth motion" : "Maps in item frames",
                disp ? "All features on." : "Sidebar and pop-ups need renderer: displays."},
            {"Menu (F)", "compass", hkOk, hkOk ? "F opens " + hk : "F opens nothing here",
                hkOk ? "F again, or looking away, closes it." : "An admin sets hotkey-screen in config.yml."},
            {"Sidebar", "map", disp, !disp ? "Not available" : sidebar == null ? "None in this world" : !prefs.sidebar(p) ? "Hidden by you" : prefs.on(p, "sidebar") ? "Showing " + sidebar : "Pops up when " + sidebar + " changes",
                sidebar == null ? "Shows where the server gives you one." : "Sneak + F hides and shows it."},
            {"Pop-ups", "bell", true, disp ? "Bottom right, " + prefs.toastSeconds(p) + " seconds" : "In the action bar",
                "Test one below."},
            {"Characters", "villager_spawn_egg", true, npcCount == 0 ? "None in this world" : npcCount + " in this world",
                "Right-click one with a name tag to talk."},
            {"AI screens", "amethyst_shard", ai, ai ? "Ready: " + modelName() : "No API key",
                ai ? "/oui ask <anything>: answers stream in live." : "An admin sets anthropic-api-key in config.yml."},
            {"Your settings", "comparator", true, "Saved with you", "They stay after you log out."},
        };
        for (Object[] r : rows) {
            if ((Boolean) r[2]) ok++;
            modules.add(Map.of("name", r[0], "icon", r[1], "ok", r[2], "status", r[3], "hint", r[4]));
        }
        out.put("modules", modules);
        out.put("ok", (double) ok);
        out.put("total", (double) rows.length);
        out.put("sidebarHere", sidebar != null);
        out.put("name", p.getName());
        return out;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        for (Wall w : wallsOf(e.getPlayer())) {
            walls.remove(key(w));
            if (w.session() != null) w.session().dispose();
            w.close(false);
        }
        if (assistant != null) assistant.forgetAll(e.getPlayer());
        npcs.forget(e.getPlayer());
        talkingTo.remove(e.getPlayer().getUniqueId());
        paused.remove(e.getPlayer().getUniqueId()); // else a talk from the last visit comes back after the next menu
        npcClicks.remove(e.getPlayer().getUniqueId());
        huds.remove(e.getPlayer().getUniqueId());
        toasts.remove(e.getPlayer().getUniqueId());
        playerThemes.remove(e.getPlayer().getUniqueId());
    }

    // ── Boards ────────────────────────────────────────────────────────────

    /** A wall placed in the world; each nearby player gets their own view of it. */
    record Board(String name, String screen, Wall.Anchor anchor, int cols, int rows) {}

    private final Map<String, Board> boards = new ConcurrentHashMap<>();
    private static final double VIEW = 32, HIDE = 40;

    private File boardsFile() { return new File(getDataFolder(), "boards.yml"); }

    /**
     * Boards in a world that is not loaded (yet): another plugin may load it after us. Kept in
     * boards.yml and put up once the world is there (else the next save would drop them).
     */
    private final Map<String, ConfigurationSection> unloaded = new ConcurrentHashMap<>();

    private void loadBoards() {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(boardsFile());
        for (String name : yaml.getKeys(false)) {
            ConfigurationSection s = yaml.getConfigurationSection(name);
            if (s != null) unloaded.put(name, s);
        }
        resolveBoards();
    }

    private void resolveBoards() {
        for (var e : unloaded.entrySet()) {
            ConfigurationSection s = e.getValue();
            World world = Bukkit.getWorld(s.getString("world", ""));
            if (world == null) continue;
            unloaded.remove(e.getKey());
            boards.putIfAbsent(e.getKey(), new Board(e.getKey(), s.getString("screen", "welcome"),
                new Wall.Anchor(world, s.getInt("x"), s.getInt("top"), s.getInt("z"), s.getInt("dx"), s.getInt("dz")),
                s.getInt("columns", 5), s.getInt("rows", 3)));
        }
    }

    private void saveBoards() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (var e : unloaded.entrySet()) for (String k : e.getValue().getKeys(false)) yaml.set(e.getKey() + "." + k, e.getValue().get(k));
        for (Board b : boards.values()) {
            String p = b.name + ".";
            yaml.set(p + "screen", b.screen);
            yaml.set(p + "world", b.anchor.world().getName());
            yaml.set(p + "x", b.anchor.x());
            yaml.set(p + "top", b.anchor.topRow());
            yaml.set(p + "z", b.anchor.z());
            yaml.set(p + "dx", b.anchor.dx());
            yaml.set(p + "dz", b.anchor.dz());
            yaml.set(p + "columns", b.cols);
            yaml.set(p + "rows", b.rows);
        }
        try {
            yaml.save(boardsFile());
        } catch (IOException e) {
            getLogger().warning("could not save boards.yml: " + e);
        }
    }

    /** Shows boards to players who come near and takes them down for players who leave. */
    private void watchBoards() {
        if (!unloaded.isEmpty()) resolveBoards();
        for (Player p : Bukkit.getOnlinePlayers()) {
            run(p, () -> {
                for (Board b : boards.values()) {
                    String k = key(p, b.name);
                    Wall w = walls.get(k);
                    double d2 = p.getWorld() != b.anchor.world() ? Double.MAX_VALUE
                        : p.getLocation().distanceSquared(new org.bukkit.Location(b.anchor.world(), b.anchor.x() + 0.5, b.anchor.topRow() - b.rows / 2.0, b.anchor.z() + 0.5));
                    if (w == null && d2 < VIEW * VIEW) {
                        Wall view = new Wall(this, p, b.cols, b.rows, b.anchor, b.name, backend());
                        walls.put(k, view);
                        startBoard(view, b);
                    } else if (w != null && d2 > HIDE * HIDE) {
                        walls.remove(k);
                        if (w.session() != null) w.session().dispose();
                        w.close(false);
                    }
                }
            });
        }
    }

    /** Puts a board's own screen on a view (first show, or after Close). */
    private void startBoard(Wall view, Board b) {
        String text;
        try {
            text = readScreen(b.screen);
        } catch (IOException e) {
            text = "root = Screen(\"" + b.name + "\", [Text(\"Missing screen " + b.screen + ".oui\", \"danger\")])";
        }
        Session s = open(view, "screen:" + b.screen);
        if (b.screen.equals("terminal")) s.onAssistant = ev -> withAssistant(view.player, a -> a.onEvent(view.player, ev, view));
        s.setProgram(text);
    }

    private void withAssistant(Player p, java.util.function.Consumer<Assistant> use) {
        if (!hasModel()) {
            p.sendMessage(Component.text("Assistant not configured: set anthropic-api-key in plugins/OpenUI/config.yml", NamedTextColor.RED));
            return;
        }
        try {
            use.accept(assistant());
        } catch (Throwable e) {
            getLogger().warning("assistant unavailable: " + e);
            p.sendMessage(Component.text("Assistant unavailable: " + e.getMessage(), NamedTextColor.RED));
        }
    }

    /** A click on a screen that asks the assistant (Screen option assistant: true). */
    void toAssistant(Player p, Map<String, Object> event, Wall w) { withAssistant(p, a -> a.onEvent(p, event, w)); }

    /**
     * API: hangs a board on the face of a block (like /oui place), centered horizontally, its
     * top row at the block's height + rows / 2. Kept in boards.yml; replaces a board of that name.
     */
    public void placeBoard(String name, String screen, org.bukkit.Location block, BlockFace face, int cols, int rows) {
        var anchor = new Wall.Anchor(block.getWorld(), block.getBlockX() + face.getModX(), block.getBlockY() + rows / 2,
            block.getBlockZ() + face.getModZ(), -face.getModX(), -face.getModZ());
        addBoard(name, screen, anchor, cols, rows);
    }

    /** API: whether a board of that name exists. */
    public boolean hasBoard(String name) { return boards.containsKey(name) || unloaded.containsKey(name); }

    /**
     * API: a player-shaped NPC that opens screen when right-clicked. skin: a player's name or a
     * default skin ("default:kai", "default:noor:slim"); empty: the config's npc-skin. Over its
     * head: name, role (e.g. "Merchant") and a spinning icon (an item id, or null).
     */
    public org.bukkit.entity.Entity spawnNpc(org.bukkit.Location at, String screen, String name, String skin, String role, String icon) {
        return npcs.spawn(at, screen, name, skin == null || skin.isBlank() ? getConfig().getString("npc-skin", "") : skin, role, icon);
    }

    /** API: puts a screen file into plugins/OpenUI/screens (keeps an edited copy unless overwrite). */
    public void installScreen(String name, InputStream in, boolean overwrite) throws IOException {
        Path target = screenPath(name);
        if (!overwrite && Files.exists(target)) return;
        Files.copy(in, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    /** Puts a board in the world (replacing one with the same name) and saves boards.yml. */
    void addBoard(String name, String screen, Wall.Anchor anchor, int cols, int rows) {
        if (boards.containsKey(name)) removeBoard(name);
        unloaded.remove(name);
        boards.put(name, new Board(name, screen, anchor, cols, rows));
        saveBoards();
    }

    private void removeBoard(String name) {
        Board b = boards.remove(name);
        if (b == null) {
            if (unloaded.remove(name) != null) saveBoards();
            return;
        }
        saveBoards();
        for (var e : new ArrayList<>(walls.entrySet())) {
            Wall w = e.getValue();
            if (!name.equals(w.board)) continue;
            walls.remove(e.getKey());
            run(w.player, () -> {
                if (w.session() != null) w.session().dispose();
                w.close(true);
            });
        }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────

    private ScheduledTask boardTask, npcTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        screens = getDataFolder().toPath().resolve("screens");
        try {
            Files.createDirectories(screens);
            for (String name : BUNDLED) {
                Path target = screens.resolve(name + ".oui");
                if (Files.exists(target)) continue;
                try (InputStream in = getResource("screens/" + name + ".oui")) {
                    if (in != null) Files.copy(in, target);
                }
            }
        } catch (IOException e) {
            getLogger().warning("could not prepare data folder: " + e);
        }
        loadComponents();
        registerPlayerTools();
        getServer().getPluginManager().registerEvents(this, this);
        startWatcher();
        loadMapAssets();
        loadBoards();
        boardTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(this, t -> watchBoards(), 20, 10);
        npcTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(this, t -> { npcs.tick(); npcs.animate(Bukkit.getCurrentTick()); }, 40, 4);
        getLogger().info("OpenUI ready: " + library.components.size() + " components (" + components.specs().size() + " custom), "
            + boards.size() + " boards, theme " + theme.name + ", renderer " + getConfig().getString("renderer", "displays") + ", screens in " + screens);
    }

    @Override
    public void onDisable() {
        try {
            if (watcher != null) watcher.close();
        } catch (IOException ignored) {}
        if (boardTask != null) boardTask.cancel();
        if (npcTask != null) npcTask.cancel();
        npcs.removeTags();
        for (Wall w : walls.values()) {
            if (w.session() != null) w.session().dispose();
            w.close(false);
        }
        walls.clear();
        // After the sessions are gone (a stream thread then stops quietly when its connection closes).
        synchronized (this) {
            if (claude != null) {
                try { claude.close(); } catch (RuntimeException e) { getLogger().fine("assistant close: " + e); }
                claude = null;
            }
            assistant = null;
            model = null;
        }
        // Walls that were still folding away (their removal was scheduled) would stay behind.
        for (org.bukkit.World world : Bukkit.getWorlds()) {
            for (org.bukkit.entity.Entity e : world.getEntitiesByClasses(org.bukkit.entity.Display.class, org.bukkit.entity.Interaction.class)) {
                if (e.getScoreboardTags().contains(DisplayBackend.TAG)) e.remove();
            }
        }
    }

    // ── Scheduling (Folia-safe) ───────────────────────────────────────────

    void run(Player player, Runnable task) {
        player.getScheduler().run(this, t -> task.run(), null);
    }

    /**
     * Runs a cleanup after a delay on the player's thread; if they quit first, it runs as they go
     * (a wall folding away when they left would otherwise leave its entities in the world).
     */
    Runnable later(Player player, Runnable task, long ticks) {
        ScheduledTask t = player.getScheduler().runDelayed(this, x -> task.run(), task, Math.max(1, ticks));
        return t == null ? () -> {} : t::cancel;
    }

    /** Runs a task after a delay on the player's thread; dropped if they quit first. */
    Runnable after(Player player, Runnable task, long ticks) {
        ScheduledTask t = player.getScheduler().runDelayed(this, x -> task.run(), null, Math.max(1, ticks));
        return t == null ? () -> {} : t::cancel;
    }

    void global(Runnable task) {
        Bukkit.getGlobalRegionScheduler().execute(this, task);
    }

    // ── Screen files ──────────────────────────────────────────────────────

    /** Opens (or, with play, streams) a screen file on a player's personal wall. */
    boolean openScreen(Player target, String name, boolean play, int speed) { return openScreen(target, name, play, speed, false); }

    /**
     * Opens a screen file on the personal wall. force: asked by the screen on that wall itself (its
     * Open action), which may move on from a screen the player has to finish; nothing else may.
     */
    boolean openScreen(Player target, String name, boolean play, int speed, boolean force) {
        String text;
        try {
            text = readScreen(name);
        } catch (IOException e) {
            return false;
        }
        run(target, () -> {
            if (!force && mustFinish(target)) return;
            pauseTalk(target);
            Wall w = personal(target);
            Session s = open(w, "screen:" + name);
            if (name.equals("terminal")) s.onAssistant = ev -> withAssistant(target, a -> a.onEvent(target, ev, w));
            if (play) play(s, text, speed);
            else s.setProgram(text);
        });
        return true;
    }

    /**
     * One wall in front of the player at a time: the menu pauses a talk with an NPC (both float a
     * few blocks ahead and would cover each other); it comes back when the menu closes.
     */
    private void pauseTalk(Player target) {
        Wall talk = walls.get(key(target, NPC));
        if (talk != null && talk.subject() != null) {
            paused.put(target.getUniqueId(), talk.subject());
            closeScreen(talk);
        }
    }

    private String readScreen(String name) throws IOException {
        return Files.readString(screenPath(name), StandardCharsets.UTF_8);
    }

    private Path screenPath(String name) {
        return screens.resolve(name.replaceAll("[^A-Za-z0-9_\\-]", "") + ".oui");
    }

    private List<String> screenNames() {
        List<String> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(screens)) {
            s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".oui")).sorted()
                .forEach(n -> out.add(n.substring(0, n.length() - 4)));
        } catch (IOException ignored) {}
        return out;
    }

    private List<String> themeNames() {
        List<String> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(getDataFolder().toPath().resolve("themes"))) {
            s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".yml")).sorted()
                .forEach(n -> out.add(n.substring(0, n.length() - 4)));
        } catch (IOException ignored) {}
        return out;
    }

    // ── Hot reload of screen files and themes ─────────────────────────────

    private void startWatcher() {
        Path themes = getDataFolder().toPath().resolve("themes");
        Path comps = getDataFolder().toPath().resolve("components");
        try {
            Files.createDirectories(themes);
            Files.createDirectories(comps);
            watcher = screens.getFileSystem().newWatchService();
            screens.register(watcher, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_CREATE);
            themes.register(watcher, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_CREATE);
            comps.register(watcher, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_DELETE);
        } catch (IOException e) {
            getLogger().warning("hot reload disabled: " + e);
            return;
        }
        Thread t = new Thread(() -> {
            try {
                while (true) {
                    WatchKey key = watcher.take();
                    Thread.sleep(80); // let the editor finish writing
                    boolean componentsChanged = false;
                    for (var ev : key.pollEvents()) {
                        String file = ev.context().toString();
                        if (comps.equals(key.watchable())) componentsChanged |= file.endsWith(".oui");
                        else if (file.endsWith(".oui")) reloadScreen(file.substring(0, file.length() - 4));
                        else if (file.endsWith(".yml")) {
                            if (file.equals(theme.name + ".yml")) loadTheme();
                            named.remove(file.substring(0, file.length() - 4));
                            refreshAll();
                            getLogger().info("hot reloaded theme " + file);
                        }
                    }
                    if (componentsChanged) {
                        loadComponents();
                        refreshAll();
                        getLogger().info("hot reloaded components: " + components.specs().stream().map(McLibrary.C::name).toList());
                    }
                    key.reset();
                }
            } catch (InterruptedException | ClosedWatchServiceException ignored) {
            }
        }, "OpenUI-watcher");
        t.setDaemon(true);
        t.start();
    }

    private void reloadScreen(String name) {
        String text;
        try {
            text = readScreen(name);
        } catch (IOException e) {
            return;
        }
        for (Wall w : walls.values()) {
            Session s = w.session();
            if (s == null || !s.source.equals("screen:" + name)) continue;
            run(s.player, () -> {
                s.setProgram(text);
                getLogger().info("hot reloaded " + name + ".oui for " + s.player.getName());
            });
        }
    }

    // ── Commands ──────────────────────────────────────────────────────────

    @Override
    public boolean onCommand(@NotNull CommandSender rawSender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        CommandSender sender = rawSender instanceof org.bukkit.command.ProxiedCommandSender proxied && proxied.getCallee() instanceof Player callee ? callee : rawSender;
        String sub = args.length == 0 ? "open" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "open", "play" -> {
                String name = args.length > 1 ? args[1] : "hub";
                Player target = target(sender, args, 2);
                if (target == null) return true;
                // "/oui play status 4" (no player) means the speed too; below 1 it would never end.
                String sp = args.length > 3 ? args[3] : args.length > 2 && !args[2].isEmpty() && Character.isDigit(args[2].charAt(0)) ? args[2] : null;
                int speed = Math.max(1, sp == null ? 12 : parseInt(sp, 12));
                if (!openScreen(target, name, sub.equals("play"), speed))
                    sender.sendMessage(Component.text("No screen " + name + ". Try /oui list", NamedTextColor.RED));
            }
            case "ask" -> {
                // Players: /oui ask <prompt>. Console: /oui ask <player> <prompt>.
                Player player = sender instanceof Player p ? p : args.length > 2 ? Bukkit.getPlayerExact(args[1]) : null;
                int from = sender instanceof Player ? 1 : 2;
                if (player == null || args.length <= from) {
                    sender.sendMessage(Component.text(sender instanceof Player ? "/oui ask <what you want to see>" : "/oui ask <player> <prompt>", NamedTextColor.GRAY));
                    return true;
                }
                String prompt = String.join(" ", java.util.Arrays.copyOfRange(args, from, args.length));
                if (!ask(player, prompt))
                    sender.sendMessage(Component.text("Assistant not configured: set anthropic-api-key in plugins/OpenUI/config.yml", NamedTextColor.RED));
            }
            case "place" -> place(sender, args);
            case "npc" -> {
                if (!(sender instanceof Player p) || !sender.hasPermission("openui.admin")) return true;
                if (args.length < 2 || !Files.exists(screenPath(args[1]))) {
                    sender.sendMessage(Component.text("/oui npc <screen> [name] [skin:<player>|skin:default:kai]: a player-like NPC here that opens the screen. Or look at any entity: /oui tag <screen>", NamedTextColor.GRAY));
                    return true;
                }
                List<String> words = new ArrayList<>(List.of(args).subList(2, args.length));
                String skin = getConfig().getString("npc-skin", "");
                for (var it = words.iterator(); it.hasNext(); ) {
                    String wd = it.next();
                    if (wd.startsWith("skin:")) { skin = wd.substring(5); it.remove(); }
                }
                String name = words.isEmpty() ? args[1] : String.join(" ", words);
                org.bukkit.Location at = p.getLocation().clone();
                at.setYaw(at.getYaw() + 180);
                at.setPitch(0);
                npcs.spawn(at, args[1], name, skin, null, null);
                sender.sendMessage(Component.text("Spawned " + name + ": right-click opens " + args[1] + " beside it.", NamedTextColor.GOLD));
            }
            case "remove" -> {
                if (!sender.hasPermission("openui.admin")) return true;
                String name = args.length > 1 ? args[1] : nearestBoard(sender);
                if (name == null || !hasBoard(name)) {
                    sender.sendMessage(Component.text("No such board. /oui boards lists them.", NamedTextColor.RED));
                    return true;
                }
                removeBoard(name);
                sender.sendMessage(Component.text("Removed board " + name, NamedTextColor.GOLD));
            }
            case "boards" -> {
                if (boards.isEmpty()) sender.sendMessage(Component.text("No boards. Look at a wall and use /oui place <screen>.", NamedTextColor.GRAY));
                for (Board b : boards.values()) {
                    var a = b.anchor;
                    sender.sendMessage(Component.text(b.name + ": " + b.screen + " " + b.cols + "x" + b.rows + " in " + a.world().getName()
                        + " at " + a.x() + " " + a.topRow() + " " + a.z(), NamedTextColor.GOLD));
                }
            }
            case "theme" -> {
                if (!sender.hasPermission("openui.admin")) return true;
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Theme " + theme.name + ". Available: " + String.join(", ", themeNames()), NamedTextColor.GOLD));
                    return true;
                }
                if (!themeNames().contains(args[1])) {
                    sender.sendMessage(Component.text("No theme " + args[1] + ". Available: " + String.join(", ", themeNames()), NamedTextColor.RED));
                    return true;
                }
                getConfig().set("map-screen.theme", args[1]);
                saveConfig();
                loadTheme();
                refreshAll();
                sender.sendMessage(Component.text("Theme " + theme.name, NamedTextColor.GOLD));
            }
            case "map" -> mapHook(sender, args);
            case "renderer" -> {
                if (!sender.hasPermission("openui.admin")) return true;
                if (args.length < 2 || !List.of("displays", "maps").contains(args[1])) {
                    sender.sendMessage(Component.text("Renderer " + getConfig().getString("renderer", "displays") + ". /oui renderer displays|maps", NamedTextColor.GOLD));
                    return true;
                }
                getConfig().set("renderer", args[1]);
                saveConfig();
                // Walls keep their backend; hang them again so they use the new one.
                for (var e : new ArrayList<>(walls.entrySet())) {
                    Wall w = e.getValue();
                    walls.remove(e.getKey());
                    run(w.player, () -> {
                        if (w.session() != null) w.session().dispose();
                        w.close(false);
                    });
                }
                // Sidebars come back on their own (after the close above: same thread, queued later); toasts and tags too.
                for (Player p : Bukkit.getOnlinePlayers()) {
                    String screen = huds.get(p.getUniqueId());
                    if (screen != null) hud(p, screen);
                }
                sender.sendMessage(Component.text("Renderer " + args[1] + ". Open screens again to see it.", NamedTextColor.GOLD));
            }
            case "tag" -> {
                // Vanilla /tag takes no ':' in a tag, so this is how an existing entity (a villager,
                // another plugin's NPC) gets its "oui:<screen>" tag: look at it.
                if (!(sender instanceof Player p) || !sender.hasPermission("openui.admin")) return true;
                org.bukkit.entity.Entity e = p.getTargetEntity(8);
                boolean off = args.length > 1 && args[1].equalsIgnoreCase("off");
                if (e == null || e instanceof Player || args.length < 2 || !off && !Files.exists(screenPath(args[1]))) {
                    sender.sendMessage(Component.text(e == null || e instanceof Player ? "Look at an entity (within 8 blocks)." : "/oui tag <screen|off> [5x3] [rank]: the entity you look at opens that screen when clicked", NamedTextColor.GRAY));
                    return true;
                }
                e.getScoreboardTags().stream().filter(t -> t.startsWith("oui:") || t.startsWith("oui-size:") || t.startsWith(Npcs.RANK)).toList().forEach(e::removeScoreboardTag);
                if (!off) {
                    e.addScoreboardTag(Npcs.TAG + args[1]);
                    for (int i = 2; i < args.length; i++) e.addScoreboardTag(args[i].matches("\\dx\\d") ? "oui-size:" + args[i] : Npcs.RANK + args[i]);
                }
                sender.sendMessage(Component.text(off ? "It no longer opens a screen." : "Clicking it now opens " + args[1] + ".", NamedTextColor.GOLD));
            }
            case "components" -> {
                if (!sender.hasPermission("openui.admin")) return true;
                loadComponents();
                refreshAll();
                sender.sendMessage(Component.text("Custom components: " + String.join(", ", components.specs().stream().map(c -> c.name()).toList()), NamedTextColor.GOLD));
            }
            case "list" -> sender.sendMessage(Component.text("Screens: " + String.join(", ", screenNames()), NamedTextColor.GOLD));
            case "settings", "tutorial" -> {
                // /oui tutorial reset (oneself) or /oui tutorial <player> reset.
                boolean reset = sub.equals("tutorial") && args.length > 1 && args[args.length - 1].equalsIgnoreCase("reset");
                Player target = target(sender, args, reset && args.length == 2 ? 2 : 1);
                if (target == null) return true;
                if (reset) prefs.set(target, "tutorial", "new");
                if (!openScreen(target, sub.equals("settings") ? settingsScreen() : tutorialScreen()))
                    sender.sendMessage(Component.text("That screen is missing from plugins/OpenUI/screens", NamedTextColor.RED));
            }
            case "close" -> {
                Player target = target(sender, args, 1);
                if (target != null) run(target, () -> closePersonal(target));
            }
            case "hud" -> {
                // /oui hud <screen|off> [player]
                if (args.length < 2) { sender.sendMessage(Component.text("/oui hud <screen|off|toggle> [player]: a screen that stays on your screen", NamedTextColor.GRAY)); return true; }
                Player target = target(sender, args, 2);
                if (target == null) return true;
                if (args[1].equals("toggle")) {
                    if (!toggleHud(target)) sender.sendMessage(Component.text("No sidebar to toggle", NamedTextColor.GRAY));
                    return true;
                }
                if (!hud(target, args[1].equals("off") ? null : args[1])) sender.sendMessage(Component.text("No such screen (or the maps renderer is on): " + args[1], NamedTextColor.RED));
            }
            case "toast" -> {
                // /oui toast <player> <title> | <text> [| icon]
                if (args.length < 3 || !sender.hasPermission("openui.admin")) { sender.sendMessage(Component.text("/oui toast <player> <title> | <text> [| icon]", NamedTextColor.GRAY)); return true; }
                Player target = target(sender, args, 1);
                if (target == null) return true;
                String[] parts = String.join(" ", List.of(args).subList(2, args.length)).split("\\s*\\|\\s*");
                toast(target, parts[0], parts.length > 1 ? parts[1] : "", parts.length > 2 ? parts[2] : null);
            }
            default -> sender.sendMessage(Component.text("/oui ask <prompt> · /oui open|play <screen> [player] · /oui list · /oui close"
                + (sender.hasPermission("openui.admin") ? " · /oui place <screen> [columns rows] [name] · /oui remove [name] · /oui boards · /oui npc <screen> [name] [skin:<player>] · /oui theme [name] · /oui renderer displays|maps · /oui components" : ""), NamedTextColor.GRAY));
        }
        return true;
    }

    /** /oui place <screen> [columns rows] [name]: hangs a board on the block face the admin looks at. */
    private void place(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p) || !sender.hasPermission("openui.admin")) {
            sender.sendMessage(Component.text("Only admins in game can place boards.", NamedTextColor.RED));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text("/oui place <screen> [columns rows] [name] while looking at a wall", NamedTextColor.GRAY));
            return;
        }
        String screen = args[1];
        if (!Files.exists(screenPath(screen))) {
            sender.sendMessage(Component.text("No screen " + screen + ". Try /oui list", NamedTextColor.RED));
            return;
        }
        int cols = args.length > 3 ? Math.max(2, Math.min(8, parseInt(args[2], 5))) : 5;
        int rows = args.length > 3 ? Math.max(2, Math.min(6, parseInt(args[3], 3))) : 3;
        String name = args.length > 4 ? args[4] : args.length == 3 ? args[2] : null;
        Block block = p.getTargetBlockExact(24);
        BlockFace face = p.getTargetBlockFace(24);
        if (block == null || face == null || face.getModY() != 0 || face.getModX() != 0 && face.getModZ() != 0) {
            sender.sendMessage(Component.text("Look at the side of a block (a wall) within 24 blocks.", NamedTextColor.RED));
            return;
        }
        if (name == null) {
            name = screen;
            for (int i = 2; boards.containsKey(name); i++) name = screen + i;
        }
        name = name.replaceAll("[^A-Za-z0-9_\\-]", "");
        var anchor = new Wall.Anchor(block.getWorld(), block.getX() + face.getModX(), block.getY() + rows / 2, block.getZ() + face.getModZ(),
            -face.getModX(), -face.getModZ());
        addBoard(name, screen, anchor, cols, rows);
        sender.sendMessage(Component.text("Placed board " + name + " (" + screen + ", " + cols + "x" + rows + "). Players within "
            + (int) VIEW + " blocks see it.", NamedTextColor.GOLD));
    }

    private String nearestBoard(CommandSender sender) {
        if (!(sender instanceof Player p)) return null;
        String best = null;
        double bestD = 16 * 16;
        for (Board b : boards.values()) {
            if (b.anchor.world() != p.getWorld()) continue;
            double d = p.getLocation().distanceSquared(new org.bukkit.Location(p.getWorld(), b.anchor.x(), b.anchor.topRow(), b.anchor.z()));
            if (d < bestD) { bestD = d; best = b.name; }
        }
        return best;
    }

    /**
     * /oui map <player> point|click x y · release · scroll n · type text… · shot [name] · info
     * (admin; dev and test hooks). Acts on the wall the player aims at, else their personal wall,
     * else any board view.
     */
    private void mapHook(CommandSender sender, String[] rawArgs) {
        if (!sender.hasPermission("openui.admin") || rawArgs.length < 3) return;
        Player target = Bukkit.getPlayerExact(rawArgs[1]);
        if (target == null) { sender.sendMessage(Component.text("no player", NamedTextColor.RED)); return; }
        // "on:npc", "on:me" or "on:<board>" picks the wall instead of the one the player aims at.
        String on = rawArgs[2].startsWith("on:") ? rawArgs[2].substring(3) : null;
        String[] args = on == null ? rawArgs : java.util.stream.Stream.concat(java.util.stream.Stream.of(rawArgs[0], rawArgs[1]),
            java.util.Arrays.stream(rawArgs, 3, rawArgs.length)).toArray(String[]::new);
        if (args.length < 3) return;
        // Input the test client cannot send through window messages: the F key, right-clicking an NPC.
        if (args[2].equalsIgnoreCase("hotkey")) {
            run(target, () -> hotkey(target, hotkeyScreen(target)));
            sender.sendMessage("hotkey");
            return;
        }
        if (args[2].equalsIgnoreCase("npc")) {
            run(target, () -> {
                org.bukkit.entity.Entity best = null;
                for (org.bukkit.entity.Entity en : target.getNearbyEntities(12, 6, 12)) if (Npcs.screen(en) != null && (best == null
                    || en.getLocation().distanceSquared(target.getLocation()) < best.getLocation().distanceSquared(target.getLocation()))) best = en;
                if (best != null) openNpc(target, best, Npcs.screen(best));
                sender.sendMessage(best == null ? "no npc near" : "opened " + Npcs.screen(best));
            });
            return;
        }
        Wall w = on != null ? walls.get(key(target, on.equals("me") ? null : on.equals("npc") ? NPC : on)) : aimed(target);
        if (w == null && on == null) w = walls.get(key(target, null));
        if (w == null && on == null) w = wallsOf(target).stream().filter(Wall::shown).findFirst().orElse(null);
        if (w == null) { sender.sendMessage(Component.text("no wall", NamedTextColor.RED)); return; }
        Wall wall = w;
        String op = args[2].toLowerCase(Locale.ROOT);
        Runnable task = () -> {
            String out = switch (op) {
                case "point", "click" -> args.length < 5 ? "x y?" : wall.pointAt(parseInt(args[3], -1), parseInt(args[4], -1), op.equals("click"));
                case "release" -> wall.pointAt(-1, -1, false);
                case "aim" -> args.length < 5 ? "x y?" : wall.aimAt(parseInt(args[3], 0), parseInt(args[4], 0));
                case "hits" -> wall.hits();
                case "scroll" -> { wall.wheel(args.length > 3 ? parseInt(args[3], 1) : 1); yield "scrolled"; }
                case "type" -> { wall.type(String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length))); yield "typed"; }
                case "shot" -> {
                    Path file = getDataFolder().toPath().resolve("shots").resolve((args.length > 3 ? args[3] : "wall") + ".png");
                    try { wall.snapshot(file); yield "saved " + file.toAbsolutePath(); } catch (IOException e) { yield "failed: " + e; }
                }
                default -> wall.describe();
            };
            sender.sendMessage(out);
        };
        // Answer right away when we are on the player's thread already (RCON sees the reply).
        if (Bukkit.isOwnedByCurrentRegion(target)) task.run();
        else run(target, task);
    }

    /** Stream a program into the session in small chunks, like model output. */
    void play(Session s, String text, int charsPerTick) {
        s.beginStream();
        int[] pos = {0};
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (!s.player.isOnline() || s.disposed() || s.screen.session() != s) return;
            int end = Math.min(text.length(), pos[0] + charsPerTick);
            s.push(text.substring(pos[0], end));
            pos[0] = end;
            if (end >= text.length()) s.endStream();
            else after(s.player, step[0], 1);
        };
        after(s.player, step[0], 2);
    }

    private Player target(CommandSender sender, String[] args, int index) {
        if (args.length > index && !args[index].isEmpty() && !Character.isDigit(args[index].charAt(0))) {
            Player p = Bukkit.getPlayerExact(args[index]);
            if (p == null) sender.sendMessage(Component.text("Player not online: " + args[index], NamedTextColor.RED));
            // Someone else's screen is the admin's business only.
            else if (p != sender && !sender.hasPermission("openui.admin")) {
                sender.sendMessage(Component.text("You can only do that for yourself", NamedTextColor.RED));
                return null;
            }
            return p;
        }
        if (sender instanceof Player p) return p;
        sender.sendMessage(Component.text("Name a player", NamedTextColor.RED));
        return null;
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        boolean admin = sender.hasPermission("openui.admin");
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(List.of("ask", "open", "play", "list", "close", "settings", "tutorial", "hud", "boards"));
            if (admin) subs.addAll(List.of("place", "remove", "npc", "tag", "theme", "renderer", "components", "toast", "map"));
            return filter(subs, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && (sub.equals("open") || sub.equals("play") || sub.equals("place") || sub.equals("npc") || sub.equals("tag"))) return filter(screenNames(), args[1]);
        if (args.length == 2 && sub.equals("remove")) return filter(new ArrayList<>(boards.keySet()), args[1]);
        if (args.length == 2 && sub.equals("theme")) return filter(themeNames(), args[1]);
        if (args.length == 2 && sub.equals("renderer")) return filter(List.of("displays", "maps"), args[1]);
        return null;
    }

    private static List<String> filter(List<String> options, String prefix) {
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT))).toList();
    }
}
