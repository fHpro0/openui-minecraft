package dev.oui.demo;

import org.bukkit.configuration.ConfigurationSection;

import java.util.LinkedHashMap;
import java.util.Map;

/** One player's Driftlands progress: their island, coins, quest and upgrades. Saved in players.yml. */
final class Profile {

    /** Grid cell of the player's island (-1: none yet). */
    int island = -1;
    double coins;
    /** Index into {@link Quests#ALL}; past the end means the guide has taught everything. */
    int quest;
    /** Progress towards the current quest's goal. */
    int progress;
    /** The guide's welcome talk is over. */
    boolean introDone;
    final Map<String, Integer> stats = new LinkedHashMap<>();
    final Map<String, Integer> upgrades = new LinkedHashMap<>();

    int stat(String key) { return stats.getOrDefault(key, 0); }

    void count(String key, int n) { stats.merge(key, n, Integer::sum); }

    int level(String upgrade) { return upgrades.getOrDefault(upgrade, 0); }

    /** Island level: one per finished quest and per upgrade level. */
    int islandLevel() {
        int l = 1 + Math.min(quest, Quests.ALL.size());
        for (int v : upgrades.values()) l += v;
        return l;
    }

    void save(ConfigurationSection s) {
        s.set("island", island);
        s.set("coins", coins);
        s.set("quest", quest);
        s.set("progress", progress);
        s.set("intro-done", introDone);
        s.set("stats", stats);
        s.set("upgrades", upgrades);
    }

    static Profile load(ConfigurationSection s) {
        Profile p = new Profile();
        p.island = s.getInt("island", -1);
        p.coins = s.getDouble("coins");
        p.quest = s.getInt("quest");
        p.progress = s.getInt("progress");
        p.introDone = s.getBoolean("intro-done");
        ConfigurationSection st = s.getConfigurationSection("stats");
        if (st != null) for (String k : st.getKeys(false)) p.stats.put(k, st.getInt(k));
        ConfigurationSection up = s.getConfigurationSection("upgrades");
        if (up != null) for (String k : up.getKeys(false)) p.upgrades.put(k, up.getInt(k));
        return p;
    }
}
