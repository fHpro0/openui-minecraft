package dev.oui.paper;

import java.util.List;

/**
 * What the painter draws on: a flat panel measured in wall pixels (128 per block), y down.
 * Colors are ARGB; alpha below 255 is translucent where the backend can show it.
 *
 * <p>Two backends implement it: {@link PixelSurface} rasterizes into an image for map walls,
 * {@link DisplaySurface} records shapes that become text, item and block display entities.
 * Components only ever talk to this interface, so a custom component works on both.
 */
public interface Surface {

    /** A run of text in one style. */
    record Run(String text, int argb, boolean bold, boolean italic) {}

    /** A filled rectangle; radius rounds the corners. */
    void rect(int x, int y, int w, int h, int radius, int argb);

    /** The border of a rectangle, t pixels thick (for translucent cards, where a filled stroke would show through). */
    void frame(int x, int y, int w, int h, int radius, int t, int argb);

    /** Text at scale (font pixels per wall pixel), top-left at (x, y). spacing adds pixels between letters. Returns the end x. */
    int text(List<Run> runs, int x, int y, int scale, int spacing);

    default int text(String s, int x, int y, int argb, int scale, boolean bold, boolean italic) {
        return s.isEmpty() ? x : text(List.of(new Run(s, argb, bold, italic)), x, y, scale, 0);
    }

    /** An item icon (item id like "diamond_sword"), size pixels square. */
    void item(String id, int x, int y, int size);

    /** A player's head. */
    void head(String player, int x, int y, int size);

    /** A small symbol: close, left, right, check, link, warn. */
    void glyph(String kind, int x, int y, int size, int argb);

    /** An animated block (e.g. "fire"), size pixels square. */
    void block(String id, int x, int y, int size);

    /** The panel background: a color fading from top to bottom between the two fractions of the height. */
    void gradient(int x, int y, int w, int h, int radius, int top, int bottom, double from, double to, int dots);

    /** A scrolling line of text in a box. */
    void ticker(String text, int x, int y, int w, int h, int background, int color);

    /** Animated flames along a bottom edge, behind everything drawn so far that is not background. */
    void flames(String block, int x, int y, int w, int size);

    /** Starts a hit group: shapes until the next call belong to a clickable element (for hover feedback). */
    default void group(String key) {}

    /** Measures text like {@link #text}. */
    int width(String s, int scale, boolean bold);
}
