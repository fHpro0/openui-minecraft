package dev.oui.paper;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every bundled theme loads, resolves its tokens, and keeps text readable on the boxes it is
 * drawn on. A theme is data a server owner copies and edits, so the shipped ones are the examples.
 */
class ThemesTest {

    private static Theme load(String name) throws IOException {
        Path dir = Files.createTempDirectory("oui-themes");
        Path file = dir.resolve(name + ".yml");
        try (InputStream in = ThemesTest.class.getResourceAsStream("/themes/" + name + ".yml")) {
            assertNotNull(in, "bundled theme " + name);
            Files.copy(in, file);
        }
        return Theme.load(file.toFile());
    }

    /** What the eye sees of a box: itself when opaque, else over the darkest world. */
    private static int seen(int argb) { return Theme.over(argb, Theme.WORLD_DARK); }

    private static void readable(String theme, String what, int text, int box) {
        // Translucent boxes carry light text and are fixed up per background by the display renderer.
        double c = Theme.contrast(0xFF000000 | text, seen(box));
        assertTrue(c >= 3.0, theme + ": " + what + " has contrast " + c);
    }

    @Test
    void everyBundledThemeLoadsAndReads() throws IOException {
        for (String name : OpenUIPlugin.THEMES) {
            Theme t = load(name);
            assertEquals(name, t.name);
            boolean darkCard = Theme.dark(t.cCard);
            readable(name, "card text", darkCard ? t.cOnDark : t.cCardText, t.cCard);
            readable(name, "primary button", t.cPrimaryText, t.cPrimary);
            readable(name, "secondary button", t.cSecondaryText, Theme.translucent(t.cSecondary) ? Theme.over(t.cSecondary, seen(t.cCard)) : t.cSecondary);
            readable(name, "danger button", t.cDangerText, t.cDangerButton);
            readable(name, "selected chip", t.cSelectedText, t.cSelected);
            readable(name, "tooltip", t.cTooltipText, t.cTooltip);
            if (!t.ticker.isBlank()) readable(name, "ticker", t.cTickerText, t.cTickerBackground);
            assertTrue(t.maxRadius >= 0 && t.bevel >= 0 && t.bevel <= 4, name + ": shape");
        }
    }

    @Test
    void aThemeOnlyNeedsTheKeysThatDiffer() throws IOException {
        Theme burn = load("burn"), vanilla = load("vanilla");
        assertEquals(Theme.defaults().cCard, burn.cCard, "burn.yml is the built-in look");
        assertEquals(2, vanilla.bevel);
        assertEquals(0, burn.bevel);
        assertEquals(burn.flamesSize, vanilla.flamesSize, "keys a theme leaves out keep the default");
    }
}
