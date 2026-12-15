package dev.oui.demo;

import java.util.List;

/** Island upgrades, bought from the island menu (F). */
final class Upgrades {

    /** costs[i] is the price of level i + 1. */
    record Upgrade(String id, String name, String icon, String description, int[] costs) {
        int max() { return costs.length; }
    }

    static final Upgrade BORDER = new Upgrade("border", "Wide Skies", "spyglass",
        "Your island border grows: 40, 64, then 96 blocks", new int[] {120, 300});
    static final Upgrade ORES = new Upgrade("ores", "Rich Stone", "iron_pickaxe",
        "Your stone generator sometimes makes coal, iron and diamond ore", new int[] {80, 200, 450});
    static final Upgrade GROWTH = new Upgrade("growth", "Green Thumb", "bone_meal",
        "Crops on your island grow faster", new int[] {100, 260});

    static final List<Upgrade> ALL = List.of(BORDER, ORES, GROWTH);

    static Upgrade find(String id) {
        for (Upgrade u : ALL) if (u.id().equals(id)) return u;
        return null;
    }

    /** Border width in blocks for a level of Wide Skies. */
    static int border(int level) { return switch (level) { case 0 -> 40; case 1 -> 64; default -> 96; }; }

    private Upgrades() {}
}
