package dev.oui.demo;

import java.util.List;

/** Bram's prices. Selling takes everything of a kind; buying gets one bundle. */
final class Market {

    /** info: a line about it, shown on its detail page (buy offers). */
    record Offer(String id, String name, int count, int price, String info) {
        Offer(String id, String name, int count, int price) { this(id, name, count, price, ""); }
    }

    static final List<Offer> SELL = List.of(
        new Offer("cobblestone", "Cobblestone", 1, 1),
        new Offer("oak_log", "Oak Log", 1, 3),
        new Offer("wheat", "Wheat", 1, 4),
        new Offer("sugar_cane", "Sugar Cane", 1, 3),
        new Offer("melon_slice", "Melon Slice", 1, 2),
        new Offer("coal", "Coal", 1, 6),
        new Offer("raw_iron", "Raw Iron", 1, 12),
        new Offer("diamond", "Diamond", 1, 80)
    );

    static final List<Offer> BUY = List.of(
        new Offer("oak_sapling", "Oak Sapling", 1, 12, "Plant it on dirt and wait: a tree, and wood forever."),
        new Offer("wheat_seeds", "Wheat Seeds", 4, 8, "Plant them on farmland next to water. Wheat sells well."),
        new Offer("sugar_cane", "Sugar Cane", 1, 15, "Grows next to water on dirt or sand, up to three blocks high."),
        new Offer("melon_seeds", "Melon Seeds", 1, 30, "A melon vine: slices to eat, or to sell to Bram."),
        new Offer("bone_meal", "Bone Meal", 8, 10, "Makes saplings and crops grow at once."),
        new Offer("dirt", "Dirt", 8, 16, "More ground for your island. Every block counts up here."),
        new Offer("water_bucket", "Water Bucket", 1, 40, "Pour two in a corner and the water never runs out."),
        new Offer("lava_bucket", "Lava Bucket", 1, 60, "Next to water it makes a cobblestone generator.")
    );

    static Offer find(List<Offer> list, String id) {
        for (Offer o : list) if (o.id().equals(id)) return o;
        return null;
    }

    private Market() {}
}
