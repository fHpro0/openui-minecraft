package dev.oui.paper;

import dev.oui.lang.Js;
import dev.oui.lang.Runtime;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Tools for Query and Mutation (language.md, section 6.4): live server data and a few world
 * changes. Results are plain JSON-like values (numbers as Double).
 */
final class ServerTools implements Runtime.Tools {

    private final OpenUIPlugin plugin;
    private final Player viewer;
    /** The NPC a wall belongs to (a name tag), else null: then the one the viewer talks to. */
    private final java.util.function.Supplier<org.bukkit.entity.Entity> subject;
    private final Map<String, Function<Map<String, Object>, Object>> tools = new LinkedHashMap<>();

    ServerTools(OpenUIPlugin plugin, Player viewer, java.util.function.Supplier<org.bukkit.entity.Entity> subject) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.subject = subject;
        tools.put("players", a -> players());
        tools.put("server", a -> server());
        tools.put("world", a -> world(viewer.getWorld()));
        tools.put("me", a -> me());
        tools.put("inventory", a -> inventory());
        tools.put("setTime", this::setTime);
        tools.put("setWeather", this::setWeather);
        tools.put("give", this::give);
        tools.put("teleport", this::teleport);
        tools.put("npc", a -> npc());
    }

    /** A tool registered by another plugin (OpenUIPlugin#registerTool, looked up now: also one added after the screen opened), else a built-in one. */
    private Function<Map<String, Object>, Object> tool(String name) {
        var registered = plugin.tools().get(name);
        return registered != null ? args -> registered.apply(viewer, args) : tools.get(name);
    }

    @Override public boolean has(String tool) { return tool(tool) != null; }

    @Override public Set<String> names() {
        Set<String> all = new java.util.LinkedHashSet<>(tools.keySet());
        all.addAll(plugin.tools().keySet());
        return all;
    }

    @Override
    public CompletableFuture<Object> call(String tool, Map<String, Object> args) {
        CompletableFuture<Object> f = new CompletableFuture<>();
        Runnable task = () -> {
            try {
                f.complete(tool(tool).apply(args));
            } catch (Throwable e) { // an Error too: else the mutation stays "loading" and its button is dead
                f.completeExceptionally(e);
            }
        };
        // World time and weather belong to the global region (Folia); everything else reads or
        // changes the viewer, so it runs on the viewer's own thread. (On Paper both are the main thread.)
        if (tool.equals("setTime") || tool.equals("setWeather")) plugin.global(task);
        else plugin.run(viewer, task);
        return f;
    }


    /** The NPC of this screen (its name tag) or the one the viewer talks to: name, role, rank, icon, skin. */
    private Object npc() {
        Map<String, Object> m = new LinkedHashMap<>();
        org.bukkit.entity.Entity e = subject.get();
        if (e == null) e = plugin.talkingTo(viewer);
        String name = e == null || e.customName() == null ? "" : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(e.customName());
        if (e != null && !plugin.npcs.data(e, "name").isEmpty()) name = plugin.npcs.data(e, "name");
        m.put("role", e == null ? "" : plugin.npcs.data(e, "role"));
        m.put("rank", e == null ? "" : Npcs.tagged(e, Npcs.RANK, ""));
        m.put("icon", e == null ? "" : plugin.npcs.data(e, "icon"));
        String skin = e instanceof org.bukkit.entity.Mannequin mq && mq.getProfile().name() != null ? mq.getProfile().name() : "";
        m.put("name", name);
        m.put("skin", skin); // "" for an NPC without a player skin (never guess one from its name)
        m.put("screen", e == null ? "" : String.valueOf(Npcs.screen(e)));
        return m;
    }
    private static double n(Number v) { return v.doubleValue(); }

    private Object players() {
        List<Object> list = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", p.getName());
            m.put("health", Math.round(p.getHealth() * 10) / 10.0);
            m.put("level", n(p.getLevel()));
            m.put("world", p.getWorld().getName());
            m.put("ping", n(p.getPing()));
            m.put("gamemode", p.getGameMode().name().toLowerCase(Locale.ROOT));
            list.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", n(list.size()));
        out.put("max", n(Bukkit.getMaxPlayers()));
        out.put("players", list);
        return out;
    }

    private Object server() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", Bukkit.getMinecraftVersion());
        out.put("tps", Math.round(Math.min(20, Bukkit.getTPS()[0]) * 10) / 10.0);
        out.put("online", n(Bukkit.getOnlinePlayers().size()));
        out.put("max", n(Bukkit.getMaxPlayers()));
        out.put("motd", net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(Bukkit.motd()));
        out.put("uptimeMinutes", n(ManagementFactory.getRuntimeMXBean().getUptime() / 60000));
        return out;
    }

    private static Object world(World w) {
        Map<String, Object> out = new LinkedHashMap<>();
        long t = w.getTime();
        out.put("name", w.getName());
        out.put("time", n(t));
        out.put("day", n(w.getFullTime() / 24000));
        out.put("isDay", t < 12300 || t > 23850);
        out.put("weather", w.isThundering() ? "thunder" : w.hasStorm() ? "rain" : "clear");
        out.put("difficulty", w.getDifficulty().name().toLowerCase(Locale.ROOT));
        out.put("players", n(w.getPlayers().size()));
        return out;
    }

    private Object me() {
        Player p = viewer;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", p.getName());
        out.put("health", Math.round(p.getHealth() * 10) / 10.0);
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        out.put("maxHealth", max == null ? 20.0 : max.getValue());
        out.put("food", n(p.getFoodLevel()));
        out.put("level", n(p.getLevel()));
        out.put("xp", Math.round(p.getExp() * 100) / 100.0);
        out.put("gamemode", p.getGameMode().name().toLowerCase(Locale.ROOT));
        out.put("world", p.getWorld().getName());
        out.put("x", n(p.getLocation().getBlockX()));
        out.put("y", n(p.getLocation().getBlockY()));
        out.put("z", n(p.getLocation().getBlockZ()));
        out.put("biome", p.getLocation().getBlock().getBiome().getKey().getKey());
        return out;
    }

    private Object inventory() {
        Map<String, Double> counts = new LinkedHashMap<>();
        for (ItemStack s : viewer.getInventory().getContents()) {
            if (s == null || s.getType().isAir()) continue;
            counts.merge(s.getType().getKey().getKey(), (double) s.getAmount(), Double::sum);
        }
        List<Object> items = new ArrayList<>();
        counts.forEach((k, v) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("item", k);
            m.put("count", v);
            items.add(m);
        });
        return Map.of("items", items);
    }

    private void requireAdmin() {
        if (!viewer.hasPermission("openui.admin")) throw new IllegalStateException("permission openui.admin required");
    }

    private Object setTime(Map<String, Object> a) {
        requireAdmin();
        Object t = a.get("time");
        long ticks = switch (t instanceof String s ? s : "") {
            case "day" -> 1000;
            case "noon" -> 6000;
            case "night" -> 13000;
            case "midnight" -> 18000;
            default -> (long) Js.toNumber(t);
        };
        viewer.getWorld().setTime(ticks);
        return world(viewer.getWorld());
    }

    private Object setWeather(Map<String, Object> a) {
        requireAdmin();
        World w = viewer.getWorld();
        switch (String.valueOf(a.get("weather"))) {
            case "rain" -> { w.setStorm(true); w.setThundering(false); }
            case "thunder" -> { w.setStorm(true); w.setThundering(true); }
            default -> { w.setStorm(false); w.setThundering(false); }
        }
        return world(w);
    }

    private Object give(Map<String, Object> a) {
        requireAdmin();
        Material m = Material.matchMaterial(String.valueOf(a.get("item")));
        if (m == null || !m.isItem()) throw new IllegalArgumentException("unknown item " + a.get("item"));
        int count = a.get("count") instanceof Number c ? Math.max(1, Math.min(64 * 9, c.intValue())) : 1;
        plugin.run(viewer, () -> viewer.getInventory().addItem(new ItemStack(m, count)));
        return Map.of("item", m.getKey().getKey(), "count", (double) count);
    }

    private Object teleport(Map<String, Object> a) {
        // A screen may be written by a model: jumping to any player is for those allowed to.
        if (!viewer.hasPermission("openui.teleport")) throw new IllegalStateException("permission openui.teleport required");
        Player target = Bukkit.getPlayerExact(String.valueOf(a.get("player")));
        if (target == null) throw new IllegalArgumentException("player not online");
        viewer.teleportAsync(target.getLocation());
        return Map.of("player", target.getName());
    }
}
