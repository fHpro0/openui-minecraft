package dev.oui.paper;

import java.io.IOException;
import java.nio.file.Path;

/**
 * How a wall becomes visible. {@link DisplayBackend} builds it from text, item and block display
 * entities (true colors, translucency, crisp text, smooth motion); {@link MapBackend} paints it on
 * a grid of maps in item frames (works on any client, about 240 colors).
 */
interface Backend {

    /** The theme this wall is drawn in (a screen or a player can pick another than the server's). */
    default void theme(Theme theme) {}

    /** Hangs the wall; false if it cannot be shown. */
    boolean open(Wall.Place place);

    /** A fresh surface for one paint of the whole wall. */
    Surface surface();

    /**
     * A fresh surface of w by h pixels, for a backend that can zoom (draw a wall's pixels bigger
     * than 128 per block, see {@link #zoomable}).
     */
    default Surface surface(int w, int h) { return surface(); }

    /** Whether the wall can be drawn at another scale (display entities can, maps cannot). */
    default boolean zoomable() { return false; }

    /** Shows what was painted on the surface. */
    void show(Surface surface, Painter.Result result);

    /** The look cursor moved (x &lt; 0: off the wall); hover is the hit under it. */
    void cursor(int x, int y, Painter.Hit hover);

    /** Every tick while the wall is up; watched: the player looks at it. */
    void tick(long tick, boolean watched);

    /** Takes the wall down, animated if the theme wants it; done runs once it is gone. */
    void close(boolean animated, Runnable done);

    /** True for the client-side entities that catch clicks on this wall. */
    boolean owns(int entityId);

    /** Whether the wall can glide to another place and angle while it hangs (see {@link #move}). */
    default boolean movable() { return false; }

    /** Glides the whole wall to a new top-left corner (its yaw included), e.g. to keep facing the player. */
    default void move(org.bukkit.Location topLeft) {}

    /** Changes the blocks per 128 pixels of a movable wall, gliding (a bubble shrinks as its NPC comes near). */
    default void rescale(float scale) {}

    /** Folds the wall away without taking it down (true), or unfolds it again (false). */
    default void hidden(boolean hidden) {}

    /** True while an open or close animation runs (input is ignored). */
    default boolean busy() { return false; }

    /** Saves what the player sees, where the backend can know it. */
    void snapshot(Path file) throws IOException;
}
