package dev.oui.demo;

import java.util.List;

/**
 * The guide's quest chain: each one teaches a piece of island life. The guide tells the story,
 * the game counts the goal (events in {@link Driftlands}), the guide pays the reward.
 */
final class Quests {

    /**
     * @param counter what counts towards the goal (a {@link Profile} stat key)
     * @param story   what the guide says when giving the quest
     * @param hint    the guide's answer to "How do I do that?"
     * @param praise  what the guide says when the player comes back with it done
     */
    record Quest(String id, String title, String icon, String counter, int goal, int reward, String story, String hint, String praise) {}

    static final List<Quest> ALL = List.of(
        new Quest("timber", "Timber!", "oak_log", "logs", 6, 25,
            "Every island starts with a tree. Chop **6 logs** from yours. Keep a sapling or two, we will need more wood later.",
            "Punch the trunk of the oak behind you (hold the attack key). Saplings fall from its leaves: plant them on dirt or grass.",
            "Nice and tidy. Wood for tools, wood for a home. Here is a little something for the work."),
        new Quest("stone", "Stone from Nothing", "cobblestone", "cobble", 16, 40,
            "No stone up here? We make it. Mine **16 cobblestone** from a stone generator.",
            "Open the chest: lava and water. Dig a 2-block trench, pour **lava** in one end, **water** two blocks away. Where they meet, stone grows back every time you mine it.",
            "Endless stone! That generator will carry you a long way. Upgrades from your island menu (press **F**) make it find ores."),
        new Quest("harvest", "First Harvest", "wheat", "wheat", 8, 50,
            "Food and coin both grow from the ground. Plant the seeds and harvest **8 ripe wheat**.",
            "Till dirt with a hoe next to water, plant seeds, wait until the wheat turns golden. Bone meal from Bram speeds it up.",
            "Golden and ripe. Bram pays well for wheat, you know."),
        new Quest("trade", "Open for Business", "emerald", "earned", 100, 75,
            "Talk to **Bram** on the dock and sell your goods. Earn **100 coins**.",
            "Right-click Bram. Each sell button sells everything of that kind you carry. Cobblestone adds up fast.",
            "A merchant at heart! Coins buy saplings, seeds and island upgrades."),
        new Quest("grow", "Room to Grow", "grass_block", "upgrades", 1, 100,
            "Your island can grow. Press **F** for your island menu and buy **one upgrade**.",
            "F opens the island menu anywhere in the Driftlands. Upgrades: a wider border, ore-rich stone, faster crops.",
            "Look at that! You do not need me any more. The sky is yours, islander.")
    );

    private Quests() {}
}
