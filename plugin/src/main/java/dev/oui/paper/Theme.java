package dev.oui.paper;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The design of the screens: tokens loaded from a theme file (plugins/OpenUI/themes/*.yml).
 * Every public field is a token; a theme sets any of them by name, in any section, either as a
 * color ("#ff4d1c", or "#aarrggbb" for translucent) or by naming another token ("card: paper"),
 * like CSS custom properties.
 *
 * <p>The defaults are the Burn The Chat look: cream paper cards with an ink stroke and a hard
 * offset shadow, an ember background fading to ink at the top, sticker lettering.
 */
public final class Theme {

    // ── Palette ───────────────────────────────────────────────────────────
    public String ink = "#140d0a", ink2 = "#2a1a14", paper = "#fff3e1", paper2 = "#f6e2c3";
    public String flame = "#ff4d1c", ember = "#e2241b", gold = "#ffc531", hot = "#fff06a", blue = "#4d8bff";
    public String green = "#6d9930", smoke = "#8c7466", ash = "#5b4a42";

    // ── Roles (named after what they color) ───────────────────────────────
    public String background = "ember", backgroundTop = "ink", backgroundDots = "#a8150f", outline = "ink", shadowColor = "ink";
    public String card = "paper", cardText = "ink", tile = "paper2", muted = "smoke", field = "paper", fieldText = "ink";
    public String heading = "ink", success = "#435e1d", warning = "#a0721f", danger = "#a8150f", info = "#345ab4", goldText = "#835d19", link = "#2c4199";
    public String goldCard = "gold", dangerCard = "flame", infoCard = "blue", mutedCard = "ink2";
    public String onDark = "paper", mutedOnDark = "paper2", successOnDark = "green", warningOnDark = "gold", dangerOnDark = "flame", infoOnDark = "blue", goldOnDark = "gold", linkOnDark = "hot";
    public String primary = "gold", primaryText = "ink", secondary = "paper", secondaryText = "ink", dangerButton = "flame", dangerText = "ink", hover = "hot";
    public String accent = "flame", selected = "ink", selectedText = "paper", focus = "gold";
    public String title = "paper", titleOutline = "ink", titleShadow = "ember", tickerBackground = "ink", tickerText = "gold";
    public String tooltip = "paper", tooltipText = "ink";

    // ── Background ────────────────────────────────────────────────────────
    /** Fraction of the height that is backgroundTop, and where the fade to background ends. */
    public double fadeFrom = 0.18, fadeTo = 0.55;
    /** Dots on the background every n pixels (map walls only); 0 for none. */
    public int dots = 6;

    // ── Shape ─────────────────────────────────────────────────────────────
    public int radius = 7, stroke = 2, shadow = 3, wallRadius = 14, wallStroke = 3, wallShadow = 6;
    /** Display type: scale of the screen title and card titles, and whether they are upper case. */
    public int titleScale = 3, titleExtrude = 3, headingScale = 2;
    public boolean upperCase = true;
    /** Grid lines over the background every n pixels (a blueprint look); 0 for none. */
    public int grid = 0;
    public String gridColor = "#30ffffff";
    /** Beveled edges like a vanilla inventory: pixels of highlight (top, left) and shade (bottom, right) inside every opaque box; 0 for none. Fields are sunken (the other way round). */
    public int bevel = 0;
    /** No box is rounder than this, whatever the component asks for (0: a square look, down to the close button). */
    public int maxRadius = 99;
    public String bevelLight = "#8cffffff", bevelDark = "#73000000";

    // ── Motifs ────────────────────────────────────────────────────────────
    /** Scrolling ticker along the bottom edge; "" for none. {title} is the screen title. */
    public String ticker = "BURN THE CHAT ✦ {title} ✦ OPENUI LANG ✦";
    /** Animated block beside the title, "" for none. */
    public String titleIcon = "fire";
    /** Animated block along the bottom, behind the content (the empty space burns); "" for none. */
    public String flames = "fire";
    public int flamesSize = 56;
    /** The wall burns away when it closes and flares up when it opens. */
    public boolean burn = true;

    // Resolved role colors, ARGB (filled by resolve()).
    int cBackground, cBackgroundTop, cBackgroundDots, cOutline, cShadow, cCard, cCardText, cTile, cMuted, cField, cFieldText, cHeading;
    int cSuccess, cWarning, cDanger, cInfo, cGoldText, cLink;
    int cGoldCard, cDangerCard, cInfoCard, cMutedCard;
    int cOnDark, cMutedOnDark, cSuccessOnDark, cWarningOnDark, cDangerOnDark, cInfoOnDark, cGoldOnDark, cLinkOnDark;
    int cPrimary, cPrimaryText, cSecondary, cSecondaryText, cDangerButton, cDangerText, cHover;
    int cAccent, cSelected, cSelectedText, cFocus, cTitle, cTitleOutline, cTitleShadow, cTickerBackground, cTickerText, cTooltip, cTooltipText;
    int cGridColor, cGreen, cGold, cFlame, cBlue, cSmoke, cBevelLight, cBevelDark;

    String name = "burn";

    static Theme defaults() {
        Theme t = new Theme();
        t.resolve();
        return t;
    }

    /** Loads a theme file; unknown keys are ignored, missing ones keep the defaults. */
    static Theme load(File file) {
        Theme t = new Theme();
        t.name = file.getName().replaceAll("\\.ya?ml$", "");
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        Map<String, Object> raw = new HashMap<>();
        for (String path : yaml.getKeys(true)) {
            if (yaml.isConfigurationSection(path)) continue;
            String key = path.contains(".") ? path.substring(path.lastIndexOf('.') + 1) : path;
            raw.put(key, yaml.get(path));
        }
        for (Field f : Theme.class.getFields()) {
            Object v = raw.get(f.getName());
            if (v == null || Modifier.isStatic(f.getModifiers())) continue;
            try {
                if (f.getType() == int.class && v instanceof Number n) f.setInt(t, n.intValue());
                else if (f.getType() == double.class && v instanceof Number n) f.setDouble(t, n.doubleValue());
                else if (f.getType() == boolean.class) f.setBoolean(t, Boolean.parseBoolean(String.valueOf(v)));
                else if (f.getType() == String.class) f.set(t, String.valueOf(v));
            } catch (IllegalAccessException ignored) {}
        }
        // A typo in a theme must not break walls: no zero-size text, no negative strokes, no
        // flames of size 0 (an endless loop on maps), fades inside the wall.
        t.titleScale = Math.max(1, Math.min(6, t.titleScale));
        t.headingScale = Math.max(1, Math.min(4, t.headingScale));
        t.titleExtrude = Math.max(0, Math.min(8, t.titleExtrude));
        t.radius = Math.max(0, Math.min(24, t.radius));
        t.wallRadius = Math.max(0, Math.min(32, t.wallRadius));
        t.stroke = Math.max(0, Math.min(8, t.stroke));
        t.wallStroke = Math.max(0, Math.min(12, t.wallStroke));
        t.shadow = Math.max(0, Math.min(12, t.shadow));
        t.wallShadow = Math.max(0, Math.min(16, t.wallShadow));
        t.flamesSize = Math.max(8, Math.min(128, t.flamesSize));
        t.dots = Math.max(0, t.dots);
        t.grid = Math.max(0, t.grid);
        t.bevel = Math.max(0, Math.min(4, t.bevel));
        t.maxRadius = Math.max(0, t.maxRadius);
        if (!(t.fadeFrom >= 0 && t.fadeFrom <= 1)) t.fadeFrom = 0.18;
        if (!(t.fadeTo >= 0 && t.fadeTo <= 1)) t.fadeTo = 0.55;
        t.resolve();
        return t;
    }

    /** Turns tokens (colors or names of other tokens) into ARGB colors: cFooBar is token fooBar. */
    private void resolve() {
        for (Field f : Theme.class.getDeclaredFields()) {
            String n = f.getName();
            if (f.getType() != int.class || n.length() < 2 || n.charAt(0) != 'c' || !Character.isUpperCase(n.charAt(1))) continue;
            String role = Character.toLowerCase(n.charAt(1)) + n.substring(2);
            try {
                Field r = Theme.class.getField(role);
                // cShadow is the token "shadowColor" ("shadow" is the offset in pixels).
                if (r.getType() != String.class) r = Theme.class.getField(role + "Color");
                f.setInt(this, color((String) r.get(this), 0));
            } catch (ReflectiveOperationException ignored) {}
        }
    }

    /** An ARGB color by hex or token name, following references. */
    public int color(String value, int depth) {
        Integer c = hex(value);
        if (c != null) return c;
        if (depth > 8 || value == null) return 0xFF000000;
        try {
            Field f = Theme.class.getField(value.trim());
            if (f.getType() == String.class) return color((String) f.get(this), depth + 1);
        } catch (ReflectiveOperationException ignored) {}
        return 0xFF000000;
    }

    private static Integer hex(String s) {
        if (s == null) return null;
        String v = s.trim().toLowerCase(Locale.ROOT).replace("#", "").replace("0x", "");
        if (v.matches("[0-9a-f]{6}")) return 0xFF000000 | Integer.parseInt(v, 16);
        if (v.matches("[0-9a-f]{8}")) return (int) Long.parseLong(v, 16);
        return null;
    }

    /** True for dark colors, where text should be light. Translucent colors count as dark (they sit on the world). */
    static boolean dark(int argb) {
        if ((argb >>> 24) < 200) return true;
        int r = argb >> 16 & 0xFF, g = argb >> 8 & 0xFF, b = argb & 0xFF;
        return r * 299 + g * 587 + b * 114 < 128_000;
    }

    /** True when the color is not fully opaque. */
    static boolean translucent(int argb) { return (argb >>> 24) < 255; }

    // ── Legibility ────────────────────────────────────────────────────────

    /** Relative luminance (WCAG) of the opaque part of a color, 0..1. */
    static double luminance(int argb) {
        double r = lin(argb >> 16 & 0xFF), g = lin(argb >> 8 & 0xFF), b = lin(argb & 0xFF);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double lin(int c) {
        double v = c / 255.0;
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** WCAG contrast ratio of two opaque colors, 1..21. */
    static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    /** fg (with its alpha) laid over an opaque bg: the color the eye sees. */
    static int over(int fg, int bg) {
        double a = (fg >>> 24) / 255.0;
        int r = (int) Math.round((fg >> 16 & 0xFF) * a + (bg >> 16 & 0xFF) * (1 - a));
        int g = (int) Math.round((fg >> 8 & 0xFF) * a + (bg >> 8 & 0xFF) * (1 - a));
        int b = (int) Math.round((fg & 0xFF) * a + (bg & 0xFF) * (1 - a));
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    /** The brightest and the darkest world a translucent wall can sit on (snow at noon, a cave). */
    static final int WORLD_LIGHT = 0xFFF2F4F8, WORLD_DARK = 0xFF0C0C10;

    /**
     * How a background really looks under text: a translucent one over the world behind the
     * wall, where the world is the worst case for that text (bright behind light text, dark
     * behind dark text). layers go from the top (the card) down to the wall.
     */
    static int behind(boolean lightText, int... layers) {
        int c = lightText ? WORLD_LIGHT : WORLD_DARK;
        for (int i = layers.length - 1; i >= 0; i--) c = over(layers[i], c);
        return c;
    }

    /**
     * fg made readable on an opaque bg: moved toward white or black (whichever reads better),
     * keeping its hue, until the contrast reaches min. Themes stay as designed where they
     * already read well; a custom theme can't make text vanish by accident.
     */
    static int readable(int fg, int bg, double min) {
        int f = 0xFF000000 | fg;
        if (contrast(f, bg) >= min) return f;
        // Toward the pole with more headroom: light text gets lighter on dark, dark text darker on light.
        int pole = contrast(0xFFFFFFFF, bg) >= contrast(0xFF000000, bg) ? 0xFFFFFFFF : 0xFF000000;
        for (int step = 1; step <= 20; step++) {
            int c = over((int) Math.round(step * 0.05 * 255) << 24 | pole & 0xFFFFFF, f);
            if (contrast(c, bg) >= min) return c;
        }
        return pole;
    }


    /** A color a step brighter (hover). */
    static int lighter(int argb, int amount) {
        int r = Math.min(255, (argb >> 16 & 0xFF) + amount), g = Math.min(255, (argb >> 8 & 0xFF) + amount), b = Math.min(255, (argb & 0xFF) + amount);
        return (argb & 0xFF000000) | r << 16 | g << 8 | b;
    }
}
