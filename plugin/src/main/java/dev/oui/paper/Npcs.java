package dev.oui.paper;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NPCs that open screens. Any entity tagged {@code oui:<screen>} is one (so NPCs from other
 * plugins work too); {@link #spawn} makes a player-shaped one (a mannequin) wearing any player's
 * skin. Near a player an NPC turns to them, waves and offers to talk; while its dialog types
 * itself out it "speaks" in soft blips.
 */
final class Npcs {

    static final String TAG = "oui:";
    /** Optional second tag: the NPC's voice, e.g. "oui-voice:entity.villager.ambient". */
    static final String VOICE = "oui-voice:";
    /** Optional: the screen of its name tag (default nametag), e.g. "oui-tag:guide-tag". */
    static final String TAG_SCREEN = "oui-tag:";
    /** Optional: a rank its name tag shows, e.g. "oui-rank:Captain". */
    static final String RANK = "oui-rank:";
    private static final double LOOK = 10, GREET = 5;
    private static final long GREET_AGAIN = 30_000;

    private final OpenUIPlugin plugin;
    private final Map<String, Long> greeted = new ConcurrentHashMap<>();

    Npcs(OpenUIPlugin plugin) { this.plugin = plugin; }

    /** The screen an entity opens, or null. */
    static String screen(Entity e) {
        for (String t : e.getScoreboardTags()) if (t.startsWith(TAG) && t.length() > TAG.length()) return t.substring(TAG.length());
        return null;
    }

    /** The value of a scoreboard tag "prefix<value>" of an entity, or the fallback. */
    static String tagged(Entity e, String prefix, String fallback) {
        for (String t : e.getScoreboardTags()) if (t.startsWith(prefix) && t.length() > prefix.length()) return t.substring(prefix.length());
        return fallback;
    }

    static String tagScreen(Entity e) { return tagged(e, TAG_SCREEN, "nametag"); }

    /** What the "npc" query reads: name, role, icon (stored by spawn), or "". */
    String data(Entity e, String k) {
        return e.getPersistentDataContainer().getOrDefault(key(k), PersistentDataType.STRING, "");
    }

    /** The default skins every client has: "default:kai", "default:noor:slim" (slim arms). */
    static final java.util.List<String> DEFAULT_SKINS = java.util.List.of("steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri");

    /**
     * A mannequin NPC: a player model wearing skin, either a player's (their name: Mojang looks it
     * up) or one of the clients' own default skins ("default:zuri", "default:alex:slim"). Over its
     * head floats a name tag in the theme's style: the name, its role and a spinning icon.
     */
    Mannequin spawn(Location at, String screen, String name, String skin, String role, String icon) {
        return at.getWorld().spawn(at, Mannequin.class, m -> {
            m.setImmovable(true);
            m.setInvulnerable(true);
            m.setPersistent(true);
            m.setRemoveWhenFarAway(false);
            m.setSilent(true);
            m.setGravity(false);
            // No custom name: clients would show it on hover, over the name tag. The name is data.
            m.setDescription(null);
            ResolvableProfile profile = profile(skin);
            if (profile != null) m.setProfile(profile);
            m.addScoreboardTag(TAG + screen);
            var data = m.getPersistentDataContainer();
            data.set(key("name"), PersistentDataType.STRING, name);
            data.set(key("role"), PersistentDataType.STRING, role == null ? "Right-click to talk" : role);
            if (icon != null && !icon.isBlank()) data.set(key("icon"), PersistentDataType.STRING, icon);
        });
    }

    private static ResolvableProfile profile(String skin) {
        if (skin == null || skin.isBlank()) return null;
        if (skin.startsWith("default:")) {
            String[] p = skin.substring(8).toLowerCase(java.util.Locale.ROOT).split(":");
            if (!DEFAULT_SKINS.contains(p[0])) return null;
            boolean slim = p.length > 1 && p[1].equals("slim");
            return ResolvableProfile.resolvableProfile().skinPatch(ResolvableProfile.SkinPatch.skinPatch()
                .body(Key.key("entity/player/" + (slim ? "slim/" : "wide/") + p[0]))
                .model(slim ? org.bukkit.profile.PlayerTextures.SkinModel.SLIM : org.bukkit.profile.PlayerTextures.SkinModel.CLASSIC)
                .build()).build();
        }
        return skin.matches("[A-Za-z0-9_]{3,16}") ? ResolvableProfile.resolvableProfile().name(skin).build() : null;
    }

    private NamespacedKey key(String k) { return new NamespacedKey(plugin, "npc-" + k); }

    // ── Name tags ─────────────────────────────────────────────────────────

    /** Marks the displays of a name tag (they ride their NPC and are never saved). */
    static final String NAMETAG = "oui-nametag";
    private final java.util.Set<ItemDisplay> icons = ConcurrentHashMap.newKeySet();

    /** Gives an NPC spawned by {@link #spawn} its name tag, if it has none (after a restart: tags are not saved). */
    private void nametag(Entity npc) {
        var data = npc.getPersistentDataContainer();
        String name = data.get(key("name"), PersistentDataType.STRING);
        if (name == null) return;
        for (Entity p : npc.getPassengers()) if (p.getScoreboardTags().contains(NAMETAG)) return;
        Theme t = plugin.theme();
        String role = data.getOrDefault(key("role"), PersistentDataType.STRING, "");
        String icon = data.get(key("icon"), PersistentDataType.STRING);
        // The name: a sticker in the theme's primary color. Below it, the role on a dark chip.
        TextDisplay tag = text(npc, Component.text(name).decoration(TextDecoration.BOLD, true).color(TextColor.color(t.cPrimaryText & 0xFFFFFF)),
            t.cPrimary, 0.62f, 0.32f);
        TextDisplay sub = text(npc, Component.text(role.toUpperCase(java.util.Locale.ROOT)).color(TextColor.color(t.cOnDark & 0xFFFFFF)),
            (0xD0 << 24) | (t.cOutline & 0xFFFFFF), 0.38f, 0.15f);
        npc.addPassenger(tag);
        npc.addPassenger(sub);
        if (icon != null) {
            ItemStack stack = new ItemStack(java.util.Objects.requireNonNullElse(Material.matchMaterial(icon), Material.BOOK));
            ItemDisplay d = npc.getWorld().spawn(npc.getLocation(), ItemDisplay.class, e -> {
                e.setPersistent(false);
                e.addScoreboardTag(NAMETAG);
                e.setItemStack(stack);
                e.setBrightness(new Display.Brightness(15, 15));
                e.setTransformation(spin(0));
            });
            npc.addPassenger(d);
            icons.add(d);
        }
    }

    private static TextDisplay text(Entity npc, Component text, int background, float scale, float y) {
        return npc.getWorld().spawn(npc.getLocation(), TextDisplay.class, e -> {
            e.setPersistent(false);
            e.addScoreboardTag(NAMETAG);
            e.text(text);
            e.setBackgroundColor(Color.fromARGB(background));
            e.setBillboard(Display.Billboard.CENTER);
            e.setShadowed(false);
            e.setSeeThrough(false);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setTransformation(new Transformation(new Vector3f(0, y, 0), new Quaternionf(), new Vector3f(scale), new Quaternionf()));
        });
    }

    /** The icon over a name tag at a moment: turning, and bobbing up and down. */
    private static Transformation spin(long tick) {
        float a = (float) Math.toRadians(tick * 6 % 360);
        float bob = (float) Math.sin(tick / 10.0) * 0.06f;
        return new Transformation(new Vector3f(0, 0.95f + bob, 0), new Quaternionf().rotateY(a), new Vector3f(0.42f), new Quaternionf());
    }

    /** Every 4 ticks: icons turn on (the client interpolates between). Gone ones are forgotten. */
    void animate(long tick) {
        for (ItemDisplay d : icons) {
            if (!d.isValid()) { icons.remove(d); continue; }
            d.getScheduler().run(plugin, x -> {
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(4);
                d.setTransformation(spin(tick + 4));
            }, null);
        }
    }

    /** Takes all name tags down (the plugin stops; NPCs keep their data and get new ones later). */
    void removeTags() {
        for (org.bukkit.World w : Bukkit.getWorlds()) for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains(NAMETAG)) e.remove();
        icons.clear();
    }

    /** Every few ticks for each player: nearby NPCs look at them and greet them once in a while. */
    void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            plugin.run(p, () -> {
                Entity nearest = null;
                double best = LOOK * LOOK;
                for (Entity e : p.getNearbyEntities(LOOK, 4, LOOK)) {
                    // A name tag whose NPC is gone.
                    if (e.getScoreboardTags().contains(NAMETAG) && e.getVehicle() == null) { e.remove(); continue; }
                    if (screen(e) != null) {
                        if (!plugin.displays()) nametag(e);
                        // Hidden while it talks (its bubble names it) or the player's own menu is open
                        // (a tag between them and the menu would cover it).
                        else if (plugin.inTalk(p) || plugin.menuOpen(p)) plugin.closeTag(p, e);
                        else plugin.openTag(p, e);
                    }
                    if (screen(e) == null || !(e instanceof LivingEntity) || e instanceof Mob m && m.hasAI()) continue;
                    double d = e.getLocation().distanceSquared(p.getLocation());
                    lookAt(e, p);
                    if (d < best) { best = d; nearest = e; }
                }
                if (nearest != null && best < GREET * GREET) greet(p, nearest);
            });
        }
    }

    private static void lookAt(Entity npc, Player p) {
        Vector to = p.getEyeLocation().toVector().subtract(npc.getLocation().add(0, 1.6, 0).toVector());
        float yaw = (float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
        float pitch = (float) -Math.toDegrees(Math.atan2(to.getY(), Math.hypot(to.getX(), to.getZ())));
        npc.setRotation(yaw, Math.max(-30, Math.min(30, pitch)));
        if (npc instanceof LivingEntity l) l.setBodyYaw(yaw);
    }

    /** A wave and a hello (no text: the name tag says who it is), at most every half minute per player and NPC. */
    private void greet(Player p, Entity npc) {
        String k = p.getUniqueId() + "/" + npc.getUniqueId();
        long now = System.currentTimeMillis();
        Long last = greeted.get(k);
        if (last != null && now - last < GREET_AGAIN) return;
        greeted.put(k, now);
        if (npc instanceof LivingEntity l) l.swingMainHand();
        p.playSound(Sound.sound(voice(npc), Sound.Source.NEUTRAL, 0.6f, 1.1f), npc);
    }

    /** The NPC starts talking: it turns to the player, gestures and says something. */
    void talk(Player p, Entity npc) {
        lookAt(npc, p);
        if (npc instanceof LivingEntity l) l.swingMainHand();
        p.playSound(Sound.sound(voice(npc), Sound.Source.NEUTRAL, 0.8f, 1f), npc);
        greeted.put(p.getUniqueId() + "/" + npc.getUniqueId(), System.currentTimeMillis());
    }

    /** One soft syllable while an NPC's text types itself out. */
    static void blip(Player p) {
        float pitch = 1.3f + (float) Math.random() * 0.5f;
        p.playSound(Sound.sound(Key.key("block.note_block.bit"), Sound.Source.NEUTRAL, 0.18f, pitch), Sound.Emitter.self());
    }

    /** Its voice; a tag that is no valid sound key falls back to the default (it would break opening the talk). */
    private static Key voice(Entity npc) {
        for (String t : npc.getScoreboardTags()) {
            if (!t.startsWith(VOICE)) continue;
            try { return Key.key(t.substring(VOICE.length())); } catch (RuntimeException ignored) {}
        }
        return Key.key(npc instanceof Mannequin ? "block.amethyst_block.chime" : "entity.villager.ambient");
    }

    void forget(Player p) {
        greeted.keySet().removeIf(k -> k.startsWith(p.getUniqueId().toString()));
    }
}
