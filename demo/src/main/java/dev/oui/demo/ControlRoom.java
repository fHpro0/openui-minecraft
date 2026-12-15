package dev.oui.demo;

import dev.oui.paper.OpenUIPlugin;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The Control Room: OpenUI as the operations and community UI of a server. Live server data
 * (refreshed by the screen itself), the players online, announcements as toasts to everyone
 * (admins only) and a poll every player votes in and sees move. Its screens: control (Nova's
 * wall) and poll (a board beside her). Announcements and the poll are kept in control.yml.
 */
final class ControlRoom {

    static final List<String> SCREENS = List.of("control", "poll");
    static final String ADMIN = "openui.admin";
    /** The tick time chart: one sample every 15 s for the last 45 s, then the live value. */
    private static final int SAMPLE_TICKS = 300, SAMPLES = 3, FEED = 5;
    private static final List<String> ICONS = List.of("bell", "cake", "diamond", "tnt", "firework_rocket", "writable_book");

    private final DemoPlugin plugin;
    private final OpenUIPlugin oui;
    private final Deque<double[]> history = new ArrayDeque<>(); // {mspt, tps, online, epoch ms}
    private final List<Map<String, Object>> feed = new ArrayList<>();
    private String question;
    private final List<String> options = new ArrayList<>();
    private final Map<UUID, Integer> votes = new LinkedHashMap<>();

    ControlRoom(DemoPlugin plugin, OpenUIPlugin oui) {
        this.plugin = plugin;
        this.oui = oui;
    }

    void enable() {
        load();
        oui.registerTool("cr_live", "Query. {} → {tps, tpsTone, mspt, memUsed, memMax, memPct, online, max, uptime: string, worlds: [{name, players, entities, chunks}], history: [{label, ms, tone}]} live server health; history = tick time every 15 s for 45 s, oldest first, last = now", (p, a) -> live());
        oui.registerTool("cr_players", "Query. {} → {count, max, avgPing, players: [{name, world, ping, health, mode}]} everyone online", (p, a) -> players());
        oui.registerTool("cr_feed", "Query. {} → {admin: boolean, empty: boolean, items: [{title, text, icon, by, ago}]} recent announcements, newest first; admin = the viewer may broadcast", (p, a) -> feed(p));
        oui.registerTool("cr_broadcast", "Mutation (admin). {title: string ≤ 32, text?: string ≤ 120, icon?: item id} shows a toast to every online player and adds it to the feed", this::broadcast);
        oui.registerTool("cr_poll", "Query. {} → {question, total, voted: boolean, mine: string, admin: boolean, options: [{id: number, label, votes, pct, mine: boolean}]} the server poll as the viewer sees it", (p, a) -> poll(p));
        oui.registerTool("cr_vote", "Mutation. {option: number} casts or changes the viewer's vote; every open copy of the poll updates", this::vote);
        oui.registerTool("cr_poll_new", "Mutation (admin). {question: string, a: string, b: string, c?: string, d?: string} starts a new poll (votes cleared)", this::newPoll);
        oui.registerTool("cr_poll_reset", "Mutation (admin). {} clears every vote of the current poll", this::resetPoll);
        sample();
        Bukkit.getScheduler().runTaskTimer(plugin, this::sample, SAMPLE_TICKS, SAMPLE_TICKS);
    }

    void disable() { save(); }

    // ── Live ──────────────────────────────────────────────────────────────

    private void sample() {
        double mspt = Bukkit.getAverageTickTime();
        if (mspt <= 0) return; // no tick yet (a fresh start)
        history.addLast(new double[] {mspt, Bukkit.getTPS()[0], Bukkit.getOnlinePlayers().size(), System.currentTimeMillis()});
        while (history.size() > SAMPLES) history.removeFirst();
    }

    private static double round(double v, int digits) {
        double f = Math.pow(10, digits);
        return Math.round(v * f) / f;
    }

    private static String msTone(double ms) { return ms < 25 ? "success" : ms < 45 ? "warning" : "danger"; }

    private Map<String, Object> live() {
        Map<String, Object> out = new LinkedHashMap<>();
        double tps = Math.min(20, Bukkit.getTPS()[0]), mspt = Bukkit.getAverageTickTime();
        out.put("tps", round(tps, 1));
        out.put("tpsTone", tps >= 18 ? "success" : tps >= 15 ? "warning" : "danger");
        out.put("mspt", round(mspt, 1));
        out.put("msptTone", msTone(mspt));
        Runtime rt = Runtime.getRuntime();
        long used = (rt.totalMemory() - rt.freeMemory()) >> 20, max = rt.maxMemory() >> 20;
        out.put("memUsed", used);
        out.put("memMax", max);
        out.put("memPct", (int) (100 * used / Math.max(1, max)));
        out.put("online", Bukkit.getOnlinePlayers().size());
        out.put("max", Bukkit.getMaxPlayers());
        long min = ManagementFactory.getRuntimeMXBean().getUptime() / 60000;
        out.put("uptime", min < 60 ? min + " min" : min / 60 + " h " + min % 60 + " min");
        List<Object> worlds = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) {
            worlds.add(Map.of("name", w.getName(), "players", w.getPlayerCount(), "entities", w.getEntityCount(), "chunks", w.getChunkCount()));
        }
        out.put("worlds", worlds);
        List<Object> hist = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (double[] s : history) {
            long ago = Math.round((now - s[3]) / 1000);
            hist.add(Map.of("label", ago < 60 ? "-" + ago + "s" : String.format(Locale.ROOT, "-%d:%02d", ago / 60, ago % 60), "ms", round(s[0], 1), "tone", msTone(s[0])));
        }
        hist.add(Map.of("label", "now", "ms", round(mspt, 1), "tone", msTone(mspt)));
        out.put("history", hist);
        return out;
    }

    private Map<String, Object> players() {
        List<Object> list = new ArrayList<>();
        int ping = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            ping += p.getPing();
            list.add(Map.of("name", p.getName(), "world", p.getWorld().getName(), "ping", p.getPing(), "health", round(p.getHealth(), 1),
                "mode", p.getGameMode().name().toLowerCase(Locale.ROOT)));
        }
        return Map.of("count", list.size(), "max", Bukkit.getMaxPlayers(), "avgPing", list.isEmpty() ? 0 : ping / list.size(), "players", list);
    }

    // ── Announcements ─────────────────────────────────────────────────────

    private Map<String, Object> feed(Player viewer) {
        long now = System.currentTimeMillis();
        List<Object> items = new ArrayList<>();
        for (Map<String, Object> f : feed) {
            long min = (now - ((Number) f.get("at")).longValue()) / 60000;
            items.add(Map.of("title", f.get("title"), "text", f.get("text"), "icon", f.get("icon"), "by", f.get("by"),
                "ago", min < 1 ? "just now" : min < 60 ? min + " min ago" : min / 60 + " h ago"));
        }
        return Map.of("admin", viewer.hasPermission(ADMIN), "empty", items.isEmpty(), "items", items);
    }

    private Map<String, Object> broadcast(Player p, Map<String, Object> a) {
        if (!p.hasPermission(ADMIN)) return fail(p, "Only admins can send announcements");
        String title = clean(a.get("title")), text = clean(a.get("text")), icon = clean(a.get("icon")).toLowerCase(Locale.ROOT);
        if (title.isEmpty()) return fail(p, "The headline is empty");
        if (title.length() > 32 || text.length() > 120) return fail(p, "Too long: headline 32, message 120 characters");
        if (Material.matchMaterial(icon) == null) icon = "bell";
        for (Player o : Bukkit.getOnlinePlayers()) {
            oui.toast(o, title, text.isEmpty() ? "From " + p.getName() : text, icon); // the message is optional: no empty bar
            o.playSound(Sound.sound(Key.key("block.note_block.chime"), Sound.Source.MASTER, 0.8f, 1.2f), Sound.Emitter.self());
        }
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("title", title);
        f.put("text", text);
        f.put("icon", icon);
        f.put("by", p.getName());
        f.put("at", System.currentTimeMillis());
        feed.addFirst(f);
        while (feed.size() > FEED) feed.removeLast();
        save();
        refreshAll();
        return ok("Sent to " + Bukkit.getOnlinePlayers().size() + " players");
    }

    /** Text from a form: no formatting codes, no line breaks, trimmed. */
    private static String clean(Object o) {
        return o == null ? "" : String.valueOf(o).replaceAll("[§\\r\\n]", " ").trim();
    }

    // ── Poll ──────────────────────────────────────────────────────────────

    private Map<String, Object> poll(Player viewer) {
        int[] counts = new int[options.size()];
        for (int v : votes.values()) if (v < counts.length) counts[v]++;
        Integer mine = votes.get(viewer.getUniqueId());
        int total = votes.size();
        List<Object> opts = new ArrayList<>();
        for (int i = 0; i < options.size(); i++) {
            opts.add(Map.of("id", i, "label", options.get(i), "votes", counts[i], "pct", total == 0 ? 0 : Math.round(100f * counts[i] / total),
                "mine", mine != null && mine == i));
        }
        return Map.of("question", question, "total", total, "voted", mine != null, "mine", mine == null || mine >= options.size() ? "" : options.get(mine),
            "admin", viewer.hasPermission(ADMIN), "options", opts);
    }

    private Map<String, Object> vote(Player p, Map<String, Object> a) {
        int option = number(a.get("option"));
        if (option < 0 || option >= options.size()) return fail(p, "No such answer");
        Integer old = votes.put(p.getUniqueId(), option);
        p.playSound(Sound.sound(Key.key("entity.experience_orb.pickup"), Sound.Source.MASTER, 0.6f, old == null ? 1.2f : 0.9f), Sound.Emitter.self());
        save();
        refreshAll();
        return ok(old == null ? "Voted" : "Vote changed");
    }

    private Map<String, Object> newPoll(Player p, Map<String, Object> a) {
        if (!p.hasPermission(ADMIN)) return fail(p, "Only admins can start a poll");
        String q = clean(a.get("question"));
        List<String> opts = new ArrayList<>();
        for (String k : List.of("a", "b", "c", "d")) {
            String o = clean(a.get(k));
            if (!o.isEmpty()) opts.add(o.length() > 24 ? o.substring(0, 24) : o);
        }
        if (q.isEmpty() || opts.size() < 2) return fail(p, "A question and at least two answers");
        question = q.length() > 60 ? q.substring(0, 60) : q;
        options.clear();
        options.addAll(opts);
        votes.clear();
        save();
        for (Player o : Bukkit.getOnlinePlayers()) oui.toast(o, "New poll", question + (question.matches(".*[?!.]") ? " " : " · ") + "Vote at **Nova**.", "writable_book");
        refreshAll();
        return ok("Poll started");
    }

    private Map<String, Object> resetPoll(Player p, Map<String, Object> a) {
        if (!p.hasPermission(ADMIN)) return fail(p, "Only admins can reset the poll");
        votes.clear();
        save();
        refreshAll();
        return ok("Votes cleared");
    }

    private static int number(Object o) {
        try {
            return (int) Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Shared state changed: every player's open walls (the poll board, Nova's wall) fetch it again. */
    private void refreshAll() { Bukkit.getOnlinePlayers().forEach(oui::refresh); }

    private static Map<String, Object> ok(String message) { return Map.of("ok", true, "message", message); }

    private static Map<String, Object> fail(Player p, String message) {
        p.playSound(Sound.sound(Key.key("entity.villager.no"), Sound.Source.MASTER, 0.7f, 1f), Sound.Emitter.self());
        p.sendActionBar(Component.text(message, NamedTextColor.RED));
        return Map.of("ok", false, "message", message);
    }

    // ── Saving ────────────────────────────────────────────────────────────

    private File file() { return new File(plugin.getDataFolder(), "control.yml"); }

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file());
        question = y.getString("poll.question", "What should we build next?");
        options.addAll(y.getStringList("poll.options"));
        if (options.size() < 2) {
            options.clear();
            options.addAll(List.of("Parkour", "PvP arena", "Market"));
        }
        ConfigurationSection v = y.getConfigurationSection("poll.votes");
        if (v != null) for (String k : v.getKeys(false)) votes.put(UUID.fromString(k), v.getInt(k));
        for (Map<?, ?> m : y.getMapList("feed")) {
            Map<String, Object> f = new LinkedHashMap<>();
            m.forEach((k, val) -> f.put(String.valueOf(k), val));
            if (f.get("at") instanceof Number && f.get("title") != null) feed.add(f);
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("poll.question", question);
        y.set("poll.options", options);
        votes.forEach((id, v) -> y.set("poll.votes." + id, v));
        y.set("feed", feed);
        try {
            y.save(file());
        } catch (IOException e) {
            plugin.getLogger().warning("could not save control.yml: " + e);
        }
    }
}
