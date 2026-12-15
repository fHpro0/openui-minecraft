package dev.oui.paper;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/**
 * Each player's own settings, kept with the player (they survive restarts): how big their menus
 * open, where their sidebar sits, how long pop-ups stay, whether text types out, UI sounds, and
 * how far they got in the tutorial. The server's defaults come from config.yml (player-defaults).
 */
final class Prefs {

    /** A setting: its key, what players read, and its values in order (a click picks the next). */
    record Pref(String key, String label, String icon, List<String> values, List<String> names) {
        String name(String value) {
            int i = values.indexOf(value);
            return i < 0 ? value : names.get(i);
        }
    }

    static final List<Pref> ALL = List.of(
        new Pref("size", "Text size", "spyglass", List.of("small", "normal", "large"), List.of("Small", "Normal", "Large")),
        new Pref("sidebar", "Sidebar", "map", List.of("auto", "on", "off"), List.of("When it changes", "Always", "Hidden")),
        new Pref("side", "Sidebar side", "compass", List.of("right", "left"), List.of("Right", "Left")),
        new Pref("toasts", "Pop-ups stay", "clock", List.of("4", "7", "12"), List.of("4 seconds", "7 seconds", "12 seconds")),
        new Pref("typing", "Text types out", "writable_book", List.of("on", "off"), List.of("Yes", "No, at once")),
        new Pref("sounds", "UI sounds", "note_block", List.of("on", "off"), List.of("On", "Off")),
        // Not shown with the others: new, done or skipped.
        new Pref("tutorial", "Tutorial", "book", List.of("new", "done", "skipped"), List.of("Not yet", "Done", "Skipped"))
    );

    private final OpenUIPlugin plugin;

    Prefs(OpenUIPlugin plugin) { this.plugin = plugin; }

    static Pref pref(String key) {
        for (Pref p : ALL) if (p.key().equals(key)) return p;
        return null;
    }

    private NamespacedKey key(String key) { return new NamespacedKey(plugin, "pref-" + key); }

    /** The player's value, else the server's default, else the first value. */
    String get(Player p, String key) {
        Pref pref = pref(key);
        if (pref == null) return "";
        String v = p.getPersistentDataContainer().get(key(key), PersistentDataType.STRING);
        if (v != null && pref.values().contains(v)) return v;
        String d = plugin.getConfig().getString("player-defaults." + key);
        return d != null && pref.values().contains(d) ? d : pref.values().getFirst();
    }

    boolean on(Player p, String key) { return "on".equals(get(p, key)); }

    /** Whether the player wants their sidebar at all ("on", or "auto": it pops up when it changes). */
    boolean sidebar(Player p) { return !"off".equals(get(p, "sidebar")); }

    /** Sets a value ("next" cycles); returns the new value, or null for an unknown key or value. */
    String set(Player p, String key, String value) {
        Pref pref = pref(key);
        if (pref == null) return null;
        if ("next".equals(value)) {
            List<String> vs = pref.values();
            value = vs.get((vs.indexOf(get(p, key)) + 1) % vs.size());
        }
        if (!pref.values().contains(value)) return null;
        p.getPersistentDataContainer().set(key(key), PersistentDataType.STRING, value);
        return value;
    }

    /**
     * How big the player wants text on their menus, NPC bubbles and HUD, relative to the server's
     * text-size. Menus keep their place in the view; bigger text fits less on a page.
     */
    double textScale(Player p) {
        return switch (get(p, "size")) {
            case "small" -> 0.85;
            case "large" -> 1.25;
            default -> 1;
        };
    }

    int toastSeconds(Player p) {
        try {
            return Integer.parseInt(get(p, "toasts"));
        } catch (NumberFormatException e) {
            return 7;
        }
    }
}
