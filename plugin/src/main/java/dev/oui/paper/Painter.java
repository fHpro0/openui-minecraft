package dev.oui.paper;

import dev.oui.lang.Element;
import dev.oui.lang.Evaluator;
import dev.oui.lang.Js;
import dev.oui.lang.Rules;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lays out an evaluated OpenUI element tree on a wall and draws it on a {@link Surface} in the
 * theme's design (by default Burn The Chat: cream paper cards with an ink stroke and a hard
 * offset shadow on an ember background, sticker lettering, a ticker along the bottom).
 *
 * <p>Content flows down the left column, then the right one, then onto the next spread; the
 * player turns spreads with the arrow keys or the mouse wheel. Every clickable thing leaves a
 * {@link Hit}. Components come from the {@link Components} registry first (custom or replaced
 * ones), then from the built-ins below.
 */
public final class Painter {

    // ── Results ───────────────────────────────────────────────────────────

    sealed interface Handler permits Act, Toggle, Pick, Slide, Focus, Page, Close, Url, Open {}
    record Act(Object action, String form, String label) implements Handler {}
    record Toggle(Ui.Field field) implements Handler {}
    record Pick(Ui.Field field, String value) implements Handler {}
    record Slide(Ui.Field field, double min, double max, double step, int x0, int x1) implements Handler {}
    /** Selects a text field; the player then types its value in chat. */
    record Focus(Ui.Field field) implements Handler {}
    record Page(int delta) implements Handler {}
    record Close() implements Handler {}
    record Url(String url) implements Handler {}
    /** Shows another screen file (the gear button: the player's settings). */
    record Open(String screen) implements Handler {}

    record Hit(int x, int y, int w, int h, Handler handler, String tooltip, String key) {
        boolean contains(int px, int py) { return px >= x && py >= y && px < x + w && py < y + h; }
    }

    /** What changes between paints of the same tree. */
    record State(int page, String hover, String focus, boolean blink, int reveal, boolean streaming) {}

    /** typing: text is appearing (streaming or typed out); shapes should follow it at once, not glide. */
    /**
     * contentTop and contentBottom: the rows (pixels) the drawing covers; a speech bubble leaves
     * the rest of its wall empty and clear.
     */
    record Result(List<Hit> hits, List<Ui.Field> fields, int spreads, int page, int total, boolean typing, int contentTop, int contentBottom) {}

    /** Draws one block once its place is known: top-left (x, y), width w, and how many characters are revealed. */
    public interface Paint { void paint(int x, int y, int w, int chars); }

    // ── Setup ─────────────────────────────────────────────────────────────

    static final int PAD = 7, GAP = 9, LINE = 10;

    final Theme t;
    final Surface s;
    private final Components components;
    private final Ui.Values values;
    private final Map<String, String> errors;
    final State st;
    private final int W, H, x1, colW, fullW, leftX, rightX;
    /** Bottom of the window (a heads-up panel ends below its content). */
    private int y1;
    /** A narrow wall (up to 3 maps, e.g. a sidebar) has one column; pages turn column by column. */
    private final boolean single;
    private int top, tickerY;
    /** Screen style "modal": a compact dialog wall (NPC conversations): no ticker, no flames, smaller title. */
    private boolean modal;
    /** A heads-up panel (Screen style hud): a compact window nobody clicks, so no close button. */
    private boolean hud;
    /**
     * Screen style "bubble": no wall at all, a Dialog becomes a speech bubble floating beside its
     * speaker, the tail pointing at them (speaker: -1 left of the wall, 1 right, 0 below).
     */
    private boolean bubble;
    private int speaker;
    private int bottom;

    private final List<Block> blocks = new ArrayList<>();
    private final List<Hit> hits = new ArrayList<>();
    private final List<Ui.Field> fields = new ArrayList<>();
    private final List<Element> footer = new ArrayList<>();
    private final List<String> footerForms = new ArrayList<>();
    /** 2: the bottom-bar buttons get a row of their own, over the page keys. */
    private int footerRows = 1;
    /** Rows of bottom-bar buttons when one row cannot hold them (see footer). */
    private int buttonRows = 1;
    private String title = "";
    private int keys, markTop = -1, depth;
    private int caretX = -1, caretY;

    Painter(Theme theme, Surface surface, Components components, Ui.Values values, Map<String, String> errors, int width, int height, State state) {
        this.t = theme;
        this.s = surface;
        this.components = components;
        this.values = values;
        this.errors = errors;
        this.st = state;
        this.W = width;
        this.H = height;
        this.x1 = W - t.wallShadow;
        this.y1 = H - t.wallShadow;
        this.leftX = 16;
        int inner = x1 - 2 * leftX;
        this.single = W < 420;
        this.colW = single ? inner : (inner - 12) / 2;
        this.rightX = leftX + colW + 12;
        this.fullW = single ? colW - t.shadow : rightX + colW - leftX - t.shadow;
        this.top = 58;
        this.tickerY = t.ticker.isBlank() ? y1 - t.wallStroke : y1 - t.wallStroke - 22;
        this.bottom = tickerY - 8;
    }

    /** speaker value for an NPC standing left of its speech bubble, level with it (the tail points left). */
    static final int SIDE = -2;
    /** speaker value for an NPC standing right of its speech bubble (the tail points right). */
    static final int SIDE_R = -3;

    /** Which side of the wall the speaking NPC stands on, for the tail of a speech bubble. */
    /** The screen the gear button in the header opens (the player's settings), or null for none. */
    private String gear;

    Painter gear(String screen) {
        this.gear = screen == null || screen.isBlank() ? null : screen;
        return this;
    }

    /** The screen the back button in the header returns to (an assistant's answer: the screen it was asked from), or null. */
    private String back;

    Painter back(String screen) {
        this.back = screen == null || screen.isBlank() ? null : screen;
        return this;
    }

    /** Whether the header shows a close button (not on a screen the player has to finish). */
    private boolean closable = true;

    Painter closable(boolean closable) {
        this.closable = closable;
        return this;
    }

    Painter speaker(int side) {
        this.speaker = side;
        return this;
    }

    // ── Blocks and flow ───────────────────────────────────────────────────

    /** A card: its blocks share one box, also across a column break. */
    record Card(String title, int fill, int text, boolean dark) {}

    private static final class Block {
        final int h, cost;
        int gap = GAP;
        final List<Card> owners;
        final Paint paint;
        int col, y, start;
        boolean top, wide, keep;

        Block(int h, int cost, List<Card> owners, Paint paint) {
            this.h = h;
            this.cost = cost;
            this.owners = owners;
            this.paint = paint;
        }
    }

    private Block add(int h, int cost, List<Card> owners, Paint p) {
        Block b = new Block(h, cost, owners, p);
        if (blocks.size() == markTop) { b.top = true; markTop = -1; }
        blocks.add(b);
        return b;
    }

    int width(List<Card> owners) { return colW - owners.size() * 2 * PAD - t.shadow; }

    /** Text color on the innermost card (or the background). */
    int ink(List<Card> owners) { return owners.isEmpty() ? t.cOnDark : owners.getLast().text; }

    boolean dark(List<Card> owners) { return owners.isEmpty() || owners.getLast().dark; }

    /** How often the last flow broke a column inside a card (a card cut in two); 0 is the clean case. */
    int cuts;

    /** Whether something is taller than the room it has (it runs off the wall, paging can't help). */
    boolean overflow;

    /** Places the blocks in columns; returns the number of columns used. */
    private int flow() {
        int col = 0, y = top;
        cuts = 0;
        boolean empty = true, anyWide = false;
        int[] spreadTop = new int[blocks.size() + 2];
        Arrays.fill(spreadTop, top);
        int[] ends = new int[2 * blocks.size() + 4]; // where each column's content ends
        Arrays.fill(ends, top);
        int total = 0;
        for (int i = 0; i < blocks.size(); i++) {
            Block b = blocks.get(i);
            int need = b.h;
            if (b.keep && i + 1 < blocks.size()) need += b.gap + blocks.get(i + 1).h;
            if (b.wide && !single) {
                anyWide = true;
                if (col % 2 == 0 && !st.streaming) y = balanceAbove(i, col, spreadTop[col / 2], y, ends);
                if (col % 2 == 1) {
                    // After two columns: below both if it fits there, else on the next spread.
                    int under = Math.max(ends[col - 1], y);
                    if (under + need <= bottom) { col--; y = under; }
                    else { col++; y = top; empty = true; }
                }
                if (y + need > bottom && !empty) { col += 2; y = top; empty = true; }
            } else if (y + need > bottom && !empty) {
                // Inside a card that would fit a fresh column whole: the card moves there instead of
                // leaving a stray piece of itself behind (not while streaming: a growing card would hop).
                int s = i;
                while (s > 0 && !blocks.get(s).top) s--;
                int e = i + 1;
                while (e < blocks.size() && !blocks.get(e).top) e++;
                if (!st.streaming && s < i && blocks.get(s).top && blocks.get(s).col == col && !blocks.get(s).wide
                    && blocks.get(s).y > (col % 2 == 1 ? spreadTop[col / 2] : top) && height(s, e) <= bottom - top) {
                    ends[col] = blocks.get(s).y;
                    total = blocks.get(s).start;
                    i = s;
                    b = blocks.get(s);
                }
                col += single ? 2 : 1;
                y = col % 2 == 1 ? spreadTop[col / 2] : top;
                // The right column under a wide block has no room for it either: the next spread.
                if (y > top && y + need > bottom) { col++; y = top; }
                empty = y == top;
                if (!b.top) cuts++;
            }
            b.col = col;
            b.y = y;
            b.start = total;
            total += b.cost;
            y += b.h + b.gap;
            ends[col] = y;
            if (b.wide && !single) { spreadTop[col / 2] = y; ends[col + 1] = y; }
            empty = false;
        }
        if (!single && !anyWide && !st.streaming && blocks.stream().allMatch(b -> b.col <= 1)) balance();
        int last = 0;
        for (Block b : blocks) last = Math.max(last, b.col);
        return blocks.isEmpty() ? 1 : last + 1;
    }

    /** Content that fits on one spread is split over both columns where their heights even out best. */
    private void balance() {
        int n = blocks.size(), best = -1, bestH = Integer.MAX_VALUE, room = bottom - top;
        if (blocks.stream().noneMatch(b -> b.col == 1)) bestH = height(0, n) - 12;
        for (int i = 1; i < n; i++) {
            if (!blocks.get(i).top) continue;
            int left = height(0, i), right = height(i, n);
            if (left > room || right > room) continue;
            int h = Math.max(left, right);
            if (h < bestH) { bestH = h; best = i; }
        }
        if (best < 0) return;
        cuts = 0;
        int y = top;
        for (int i = 0; i < n; i++) {
            if (i == best) y = top;
            Block b = blocks.get(i);
            b.col = i < best ? 0 : 1;
            b.y = y;
            y += b.h + b.gap;
        }
    }

    /** Cards stacked in one column above a wide block (a table) go side by side, so the right column is not left empty; returns the new y. */
    private int balanceAbove(int i, int col, int top0, int y, int[] ends) {
        int s = i;
        while (s > 0 && blocks.get(s - 1).col == col && !blocks.get(s - 1).wide && blocks.get(s - 1).y >= top0) s--;
        int best = -1, bestH = height(s, i);
        for (int j = s + 1; j < i; j++) {
            List<Card> a = blocks.get(j - 1).owners, o = blocks.get(j).owners;
            // Only between cards (a card cut in two beside a table reads as two cards).
            if (!blocks.get(j).top || !a.isEmpty() && !o.isEmpty() && a.getFirst().equals(o.getFirst())) continue;
            int h = Math.max(height(s, j), height(j, i));
            if (h < bestH) { bestH = h; best = j; }
        }
        if (best < 0) return y;
        int[] at = {top0, top0};
        for (int k = s; k < i; k++) {
            Block b = blocks.get(k);
            int c = k < best ? 0 : 1;
            b.col = col + c;
            b.y = at[c];
            at[c] += b.h + b.gap;
        }
        ends[col] = at[0];
        ends[col + 1] = at[1];
        return Math.max(at[0], at[1]);
    }

    private int height(int from, int to) {
        int h = 0;
        for (int i = from; i < to; i++) h += blocks.get(i).h + (i < to - 1 ? blocks.get(i).gap : 0);
        return h;
    }

    // ── Entry ─────────────────────────────────────────────────────────────

    Result render(Element root) {
        if (root != null) {
            if (root.typeName.equals("Screen")) {
                title = Ui.str(root.props.get("title"), "");
                Object style = root.props.get("style");
                if ("tag".equals(style)) {
                    tag(Ui.elements(flat(root.props.get("children"))));
                    return new Result(hits, fields, 1, 0, 0, false, 0, H);
                }
                hud = "hud".equals(style);
                if ("modal".equals(style) || "bubble".equals(style) || hud) {
                    modal = true;
                    top = 44;
                    tickerY = y1 - t.wallStroke;
                    bottom = tickerY - 8;
                }
                if ("bubble".equals(style)) {
                    bubble = true;
                    top = 4;
                    tickerY = bottom = y1;
                }
                children(root.props.get("children"), null, List.of(), true, true);
            } else {
                children(List.of(root), null, List.of(), true, true);
            }
        }
        // The bottom-bar buttons in full beside the page keys, or (with pages to turn and no room
        // for both) on a row of their own above them: never cut down to "SE...".
        int need = -10;
        for (Element f : footer) need += btnWidth(new Btn(Ui.str(f.props.get("label"), "OK"), "", null, f.props.get("icon") instanceof String v && !v.isBlank() ? v : null, null, null), 160) + 10;
        if (!footer.isEmpty()) bottom = tickerY - 34;
        int columns = flow();
        if (!footer.isEmpty() && columns > 2 && need > x1 - 2 * leftX - 130) {
            footerRows = 2;
            bottom = tickerY - 34 - 28;
            columns = flow();
        }
        if (!footer.isEmpty()) {
            // More buttons than one row holds even at their narrowest: rows of them above the page keys.
            List<Btn> probe = new ArrayList<>();
            for (Element f : footer) probe.add(new Btn(Ui.str(f.props.get("label"), "OK"), "", null, f.props.get("icon") instanceof String v && !v.isBlank() ? v : null, null, null));
            int n = pack(probe, 48).size();
            if (n > 1) {
                buttonRows = Math.min(6, n);
                footerRows = buttonRows + 1;
                bottom = tickerY - 34 - buttonRows * 28;
                columns = flow();
            }
        }
        if (columns > 2 && footer.isEmpty()) {
            // Room for the page keys: flow again with the footer row reserved.
            bottom = tickerY - 34 - (footerRows - 1) * 28;
            columns = flow();
        }
        if (bubble && columns <= 2 && !blocks.isEmpty()) {
            // A speech bubble hangs from the wall's bottom edge, where its tail meets the speaker.
            int end = 0;
            for (Block b : blocks) end = Math.max(end, b.y + b.h);
            if (bottom > end) for (Block b : blocks) b.y += bottom - end;
        } else if (bubble && !blocks.isEmpty()) {
            // Over several pages: each page hangs from the page keys, so a short last page sits
            // right above them instead of leaving a gap of empty air in between.
            java.util.Map<Integer, Integer> ends = new java.util.HashMap<>();
            for (Block b : blocks) ends.merge(b.col / 2, b.y + b.h, Math::max);
            for (Block b : blocks) b.y += Math.max(0, bottom - ends.get(b.col / 2));
        }
        for (Block b : blocks) if (b.y + b.h > bottom + 1) overflow = true;
        int spreads = Math.max(1, (columns + 1) / 2);
        int page = Math.max(0, Math.min(spreads - 1, st.page));
        int total = 0;
        for (Block b : blocks) total += b.cost;

        if (hud && !blocks.isEmpty()) {
            // A heads-up panel is only as tall as what it shows (on this page).
            int end = 0;
            for (Block b : blocks) if (b.col / 2 == page) end = Math.max(end, b.y + b.h);
            y1 = Math.min(y1, end + 10 + t.wallStroke + (spreads > 1 ? 26 : 0));
            if (spreads > 1) tickerY = y1 - t.wallStroke;
        }
        if (!bubble) wall();
        for (int side = 0; side < 2; side++) {
            int col = page * 2 + side, x = side == 0 ? leftX : rightX;
            boxes(col, x);
            for (Block b : blocks) {
                if (b.col != col || b.start >= st.reveal || b.wide && side == 1) continue;
                int d = b.owners.size();
                int bx = x + d * PAD, bw = width(b.owners);
                if (b.wide) { bx = leftX; bw = fullW; }
                try {
                    b.paint.paint(bx, b.y, bw, Math.max(0, st.reveal - b.start));
                } catch (RuntimeException e) {
                    fail(e); // one broken block (a custom component's paint) leaves a gap, not a blank wall
                }
            }
        }
        if (blocks.isEmpty()) {
            if (st.streaming) {
                caretX = leftX + 2;
                caretY = top + 2;
            } else {
                note("Nothing here yet", leftX, top);
            }
        }
        // The streaming caret stays with the content being written, not on a bottom-bar button.
        int keepX = caretX, keepY = caretY;
        footer(page, spreads);
        caretX = keepX;
        caretY = keepY;
        if (!bubble) header();
        // Flames rise from the bottom edge: only where no page keys or buttons stand in them.
        if (!modal && !t.flames.isBlank() && spreads == 1 && footer.isEmpty()) s.flames(t.flames, t.wallStroke, tickerY, x1 - 2 * t.wallStroke, t.flamesSize);
        if (!modal) ticker();
        if (st.streaming && caretX >= 0 && st.blink) s.rect(caretX + 1, caretY - 1, 5, 9, 0, t.cAccent);
        // What a bubble covers on this page, typed out or not (so it does not move while typing).
        int contentTop = 0, contentBottom = hud ? Math.min(H, y1 + t.wallShadow) : H;
        if (bubble && !blocks.isEmpty()) {
            contentTop = H;
            contentBottom = spreads > 1 || !footer.isEmpty() ? H : 0;
            for (Block b : blocks) {
                if (b.col / 2 != page) continue;
                contentTop = Math.min(contentTop, Math.max(0, b.y - 6));
                contentBottom = Math.max(contentBottom, b.y + b.h);
            }
            if (contentTop >= contentBottom) { contentTop = 0; contentBottom = H; }
        }
        return new Result(hits, fields, spreads, page, total, st.streaming(), contentTop, contentBottom);
    }

    // ── Tree walk ─────────────────────────────────────────────────────────

    private static List<Object> flat(Object v) {
        List<Object> out = new ArrayList<>();
        if (v instanceof List<?> l) for (Object o : l) out.addAll(flat(o));
        else if (v != null) out.add(v);
        return out;
    }

    private static boolean is(Object o, String type) { return o instanceof Element e && e.typeName.equals(type); }

    /** A built-in of that type here: not replaced by a custom component (inside the custom one it is the built-in again). */
    private boolean builtin(Object o, String type) {
        return is(o, type) && (rendering.contains(type) || components.renderer(type) == null);
    }

    /**
     * root: top-level buttons go to the footer bar and loose elements are gathered on cards;
     * split: the columns may break (and be balanced) before each child.
     */
    void children(Object v, String form, List<Card> owners, boolean root, boolean split) {
        List<Object> list = flat(v);
        List<Object> loose = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Object o = list.get(i);
            boolean card = builtin(o, "Card") || builtin(o, "Dialog") || builtin(o, "Grid") || o instanceof Element e && components.isCard(e.typeName);
            boolean button = builtin(o, "Button");
            boolean container = builtin(o, "Form") || builtin(o, "Stack");
            if (root && !card && !button && !(split && container)) {
                loose.add(o);
                continue;
            }
            if (!loose.isEmpty()) { looseCard(loose, form, split); loose = new ArrayList<>(); }
            if (split) markTop = blocks.size();
            if (split && container) {
                Element e = (Element) o;
                String inner = is(o, "Form") && e.props.get("name") != null ? Js.toStr(e.props.get("name")) : form;
                children(e.props.get("children"), inner, owners, root, true);
                continue;
            }
            if (builtin(o, "Stat") || button) {
                String type = ((Element) o).typeName;
                List<Element> run = new ArrayList<>();
                while (i < list.size() && builtin(list.get(i), type)) run.add((Element) list.get(i++));
                i--;
                if (type.equals("Stat")) stats(run, owners);
                else if (root) for (Element b : run) { footer.add(b); footerForms.add(form); }
                else buttons(run, form, owners);
                continue;
            }
            node(o, form, owners);
        }
        if (!loose.isEmpty()) looseCard(loose, form, split);
    }

    /** Elements outside any card sit on an untitled card, so text never lands on the background. */
    private void looseCard(List<Object> items, String form, boolean split) {
        List<Card> inner = List.of(new Card(null, t.cCard, t.cCardText, Theme.dark(t.cCard)));
        int first = blocks.size();
        for (int i = 0; i < items.size(); i++) {
            Object o = items.get(i);
            if (split) markTop = blocks.size();
            if (builtin(o, "Stat")) {
                List<Element> run = new ArrayList<>();
                while (i < items.size() && builtin(items.get(i), "Stat")) run.add((Element) items.get(i++));
                i--;
                stats(run, inner);
            } else {
                node(o, form, inner);
            }
        }
        if (blocks.size() > first) blocks.getLast().gap += PAD + t.shadow;
    }

    /** Custom components being rendered right now, innermost first. */
    private final java.util.ArrayDeque<String> rendering = new java.util.ArrayDeque<>();

    void node(Object v, String form, List<Card> owners) {
        if (!(v instanceof Element el)) {
            paragraph(Js.toStr(v), "body", owners);
            return;
        }
        if (rendering.size() > 24) return; // runaway template recursion
        // A component that overrides a built-in (say Card) can still use the built-in inside.
        Components.Renderer custom = rendering.contains(el.typeName) ? null : components.renderer(el.typeName);
        if (custom != null) {
            rendering.push(el.typeName);
            try {
                custom.render(el, new Ctx(form, owners));
            } catch (RuntimeException e) {
                fail(e);
                paragraph("[" + el.typeName + ": " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + "]", "danger", owners);
            } finally {
                rendering.pop();
            }
            return;
        }
        try {
            component(el, form, owners);
        } catch (RuntimeException e) {
            // A malformed element (half streamed, wrong types) shows as a marker, never blanks the wall.
            fail(e);
            paragraph("[" + el.typeName + "]", "danger", owners);
        }
    }

    /** The first exception a paint swallowed (a bad custom component, a bug), for the wall to log once; null if none. */
    RuntimeException failure;

    private void fail(RuntimeException e) { if (failure == null) failure = e; }

    private void component(Element el, String form, List<Card> owners) {
        Map<String, Object> p = el.props;
        switch (el.typeName) {
            case "Screen", "Card" -> card(el, form, owners);
            case "Stack" -> children(p.get("children"), form, owners, false, false);
            case "Form" -> children(p.get("children"), p.get("name") == null ? form : Js.toStr(p.get("name")), owners, false, false);
            case "Text" -> paragraph(Ui.str(p.get("text"), ""), p.get("tone") instanceof String s ? s : "body", owners);
            case "Item" -> item(p, owners);
            case "Step" -> step(p, form, owners);
            case "Stat" -> stats(List.of(el), owners);
            case "Progress" -> progress(p, owners);
            case "BarChart" -> barChart(p, owners);
            case "Bar" -> paragraph(Ui.str(p.get("label"), "") + ": " + Ui.format(p.get("value")), "body", owners);
            case "List" -> list(p, owners);
            case "Table" -> table(Ui.elements(flat(p.get("columns"))), owners);
            case "Col" -> table(List.of(el), owners);
            case "Divider" -> add(9, 4, owners, (x, y, w, c) -> s.rect(x, y + 3, w - 2, 2, 0, ink(owners)));
            case "Link" -> link(p, owners);
            case "Head" -> head(p, owners);
            case "Input" -> input(el, form, owners);
            case "Checkbox" -> checkbox(el, form, owners);
            case "Slider" -> slider(el, form, owners);
            case "Select" -> select(el, form, owners);
            case "Button" -> buttons(List.of(el), form, owners);
            case "Dialog" -> dialog(p, form, owners);
            case "Grid" -> grid(Ui.elements(flat(p.get("children"))), p.get("columns"), form, owners);
            case "Tile" -> grid(List.of(el), null, form, owners);
            case "Option" -> paragraph(Ui.str(p.get("label"), ""), "body", owners);
            case "Nameplate" -> {
                // Outside a tag screen: the same plate, centered in the column (it was a red [Nameplate]).
                int h = (Ui.str(p.get("role"), "").isBlank() ? 0 : 25) + 37 + (Ui.str(p.get("badge"), "").isBlank() ? 0 : 34);
                add(h, 4, owners, (x, y, w, chars) -> nameplate(p, y + h, x, w));
            }
            default -> paragraph("[" + el.typeName + "]", "danger", owners);
        }
    }

    // ── The API custom components get ──────────────────────────────────────

    /**
     * Where a custom component renders: the column width it has, the colors of the card it sits
     * on, and ways to add blocks, children, hits and form fields. See {@link Components}.
     */
    public final class Ctx {
        final String form;
        final List<Card> owners;

        Ctx(String form, List<Card> owners) {
            this.form = form;
            this.owners = owners;
        }

        /** Width available in the column. */
        public int width() { return Painter.this.width(owners); }

        public Theme theme() { return t; }

        public Surface surface() { return s; }

        /** Text color on the current card, and whether the card is dark. */
        public int ink() { return Painter.this.ink(owners); }

        public boolean dark() { return Painter.this.dark(owners); }

        /** A color for a tone ("success", "muted", ...) on the current card. */
        public int tone(String tone) { return Painter.this.tone(tone, owners); }

        /** Adds a block of the given height; paint draws it once its place is known. cost is its typewriter length. */
        public void block(int height, int cost, Paint paint) { add(height, cost, owners, paint); }

        /** Renders one element (or a value, shown as text) here, as if it stood in the component's place. */
        public void render(Object element) { Painter.this.node(element, form, owners); }

        /** Renders other elements here (e.g. the component's own children). */
        public void children(Object elements) { Painter.this.children(elements, form, owners, false, false); }

        /** Renders elements inside a card of their own. */
        public void card(String title, String tone, Object elements) {
            Map<String, Object> props = new java.util.LinkedHashMap<>();
            props.put("title", title);
            props.put("children", elements);
            if (tone != null) props.put("tone", tone);
            Painter.this.card(new Element("Card", props), form, owners);
        }

        /** A fresh key for a clickable element; hovered(key) is true while the player looks at it. */
        public String key() { return Painter.this.key(); }

        public boolean hovered(String key) { return key != null && key.equals(st.hover); }

        /** Makes a rectangle clickable: action is an OpenUI action (or null for none) and tooltip shows on hover. */
        public void hit(int x, int y, int w, int h, Object action, String label, String tooltip, String key) {
            hits.add(new Hit(x, y, w, h, action == null ? null : new Act(action, form, label), tooltip, key));
        }

        /** Draws a button like the built-in ones; returns its width. */
        public int button(String label, String variant, Object action, int x, int y, int w) {
            return Painter.this.button(new Btn(label, variant, null, null, new Act(action, form, label), Painter.this.key("c:" + label)), x, y, w);
        }

        /** Draws a card box (shadow, stroke, fill). */
        public void box(int x, int y, int w, int h, int fill) { Painter.this.card(x, y, w, h, t.radius, fill, t.stroke, t.shadow); }

        /** Wraps text to a width (markdown **bold**, *italic*, :item: icons) and draws it; returns the height used. */
        public int paragraph(String text, int x, int y, int w, int color) {
            List<Line> lines = wrap(text == null ? "" : text, w, false, false);
            for (int i = 0; i < lines.size(); i++) line(lines.get(i), x, y + i * LINE, color, Integer.MAX_VALUE);
            return lines.size() * LINE;
        }

        public int lines(String text, int w) { return wrap(text == null ? "" : text, w, false, false).size(); }
    }

    // ── Components ────────────────────────────────────────────────────────

    void card(Element el, String form, List<Card> owners) {
        Map<String, Object> p = el.props;
        String tone = p.get("tone") instanceof String s ? s : "";
        int fill = switch (tone) {
            case "gold", "warning" -> t.cGoldCard;
            case "danger" -> t.cDangerCard;
            case "info" -> t.cInfoCard;
            case "muted" -> t.cMutedCard;
            default -> owners.isEmpty() ? t.cCard : owners.getLast().fill == t.cCard ? t.cTile : t.cCard;
        };
        boolean dark = Theme.dark(fill);
        Card card = new Card(Ui.str(p.get("title"), ""), fill, dark ? t.cOnDark : t.cCardText, dark);
        List<Card> own = new ArrayList<>(owners);
        own.add(card);
        List<Card> inner = List.copyOf(own);
        String name = upper(card.title);
        if (!name.isBlank()) {
            int w = width(inner);
            // Too wide for the heading size: two lines of it (split at a space), and only then small text.
            List<String> rows = s.width(name, t.headingScale, true) <= w || t.headingScale <= 1 ? List.of(name) : split(name, w, t.headingScale);
            int hs = rows == null ? 1 : t.headingScale;
            List<String> lines = rows == null ? List.of(name) : rows;
            int row = 9 * hs + (hs > 1 ? 1 : 3), hh = row * lines.size();
            Block header = add(hh, name.length(), inner, (x, y, ww, chars) -> {
                int end = x, left = chars;
                caretY = y;
                for (int i = 0; i < lines.size() && left > 0; i++) {
                    String v = fit(lines.get(i), ww, true, hs);
                    v = v.substring(0, Math.min(v.length(), left));
                    left -= lines.get(i).length() + 1;
                    end = hs > 1 ? s.text(v, x, y + i * row, card.text, hs, true, false) : label(v, x, y + 1, card.text);
                    caretY = y + i * row;
                }
                if (tone.equals("success")) s.rect(x, y + hh, Math.min(ww, end - x), 2, 0, t.cGreen);
                caretX = end;
            });
            header.keep = true;
            header.gap = 6;
        }
        int before = blocks.size();
        children(p.get("children"), form, inner, false, false);
        if (blocks.size() == before && name.isBlank()) add(4, 0, inner, (x, y, w, chars) -> {});
        blocks.getLast().gap += PAD + (owners.isEmpty() ? t.shadow : 2);
    }

    private void paragraph(String text, String tone, List<Card> owners) {
        int w = width(owners);
        int color = tone(tone, owners);
        boolean heading = tone.equals("heading"), italic = tone.equals("muted");
        if (heading && !text.contains("\n") && s.width(upper(text), 2, true) <= w) {
            String v = upper(text);
            add(19, v.length(), owners, (x, y, ww, chars) -> {
                caretX = s.text(v.substring(0, Math.min(v.length(), chars)), x, y, color, 2, true, false);
                caretY = y + 4;
            });
            return;
        }
        List<Line> lines = wrap(text, w, heading, italic);
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            Block b = add(LINE, Math.max(1, line.chars), owners, (x, y, ww, chars) -> line(line, x, y, color, chars));
            if (i < lines.size() - 1) b.gap = 0;
        }
    }

    /**
     * One step of a walkthrough: progress dots, a big icon and title, the text in big letters (it
     * types itself out), and what to try now on a colored strip. Spans the whole wall.
     */
    private void step(Map<String, Object> p, String form, List<Card> owners) {
        String title = upper(Ui.str(p.get("title"), ""));
        String text = Ui.str(p.get("text"), ""), task = Ui.str(p.get("task"), ""), icon = Ui.str(p.get("icon"), "");
        int n = p.get("step") instanceof Number v ? v.intValue() : 0;
        int total = p.get("total") instanceof Number v ? Math.max(0, Math.min(12, v.intValue())) : 0;
        String tone = p.get("tone") instanceof String v ? v : "";
        int fill = switch (tone) {
            case "gold", "warning" -> t.cGold;
            case "danger" -> t.cDangerButton;
            case "info" -> t.cBlue;
            case "success" -> t.cGreen;
            case "muted" -> t.cMutedCard;
            default -> t.cPrimary;
        };
        int ink = Theme.dark(fill) ? t.cOnDark : t.cCardText;
        // Its buttons (Back, Next, ...) in a row along the bottom, as big as the text.
        List<Btn> choices = new ArrayList<>();
        for (Element e : Ui.elements(flat(p.get("choices")))) choices.add(btn(e, form));
        int choiceH = 34;
        int w = fullW, pad = 16, dotsH = total > 0 ? 22 : 0, heroH = 50;
        // Big letters; a long step in normal size, and what still does not fit the wall is cut.
        int space = bottom - top, zz = 2;
        List<Line> ls, td;
        while (true) {
            ls = wrap(text, (w - 2 * pad) / zz, false, false);
            td = task.isBlank() ? List.of() : wrap(task, (w - 2 * pad - 20) / zz, false, false);
            int fixed = 12 + dotsH + heroH + (td.isEmpty() ? 0 : 26 + td.size() * LINE * zz) + (choices.isEmpty() ? 0 : 14 + choiceH) + 14;
            if (fixed + ls.size() * LINE * zz <= space || zz == 1) {
                int keep = Math.max(1, (space - fixed) / (LINE * zz));
                if (ls.size() > keep) ls = new ArrayList<>(ls.subList(0, keep));
                break;
            }
            zz = 1;
        }
        int z = zz, lineH = LINE * z;
        List<Line> lines = ls, todo = td;
        int textChars = 0, taskChars = 0;
        for (Line l : lines) textChars += l.chars;
        for (Line l : todo) taskChars += l.chars;
        int taskH = todo.isEmpty() ? 0 : todo.size() * lineH + 16;
        int h = 12 + dotsH + heroH + lines.size() * lineH + (taskH > 0 ? 10 + taskH : 0) + (choices.isEmpty() ? 0 : 14 + choiceH) + 14;
        int typed = title.length() + textChars;
        Block b = add(h, typed + taskChars, owners, (x, y, bw, chars) -> {
            card(x, y, bw, h, t.radius + 4, t.cCard, t.stroke, t.shadow);
            int cy = y + 12;
            if (total > 0) {
                // Where you are: STEP 2 / 7 and a dot per step, the ones done filled.
                String at = "STEP " + Math.max(1, n) + " / " + total;
                s.text(at, x + pad, cy + 1, t.cCardText, 1, true, false);
                int dx = x + bw - pad - total * 16 + 4;
                for (int i = 0; i < total; i++) {
                    boolean done = i < n, now = i == n - 1;
                    card(dx + i * 16, cy - (now ? 1 : 0), now ? 14 : 10, now ? 12 : 10, 6, done ? fill : t.cField, 2, 0);
                }
                cy += dotsH;
            }
            int tx = x + pad;
            if (!icon.isBlank()) {
                card(tx, cy, 44, 44, 10, fill, t.stroke, 2);
                s.item(icon, tx + 5, cy + 5, 34);
                tx += 56;
            }
            int room = x + bw - pad - tx, ts = s.width(title, 3, true) <= room ? 3 : 2;
            String tt = fit(title, room, true, ts);
            int rest = chars;
            String shown = tt.substring(0, Math.min(tt.length(), rest));
            caretX = s.text(shown, tx, cy + (ts == 3 ? 10 : 14), t.cCardText, ts, true, false);
            caretY = cy + 10;
            rest -= title.length();
            cy += heroH;
            for (int i = 0; i < lines.size() && rest > 0; i++) {
                line(lines.get(i), x + pad, cy + i * lineH, t.cCardText, rest, z);
                rest -= lines.get(i).chars;
            }
            cy += lines.size() * lineH + 10;
            if (taskH > 0 && chars >= typed) {
                // What to do now: on a strip in the step's color, with an arrow.
                card(x + pad - 6, cy, bw - 2 * pad + 12, taskH, 8, fill, t.stroke, 2);
                s.glyph("right", x + pad, cy + taskH / 2 - 6, 12, ink);
                int left = chars - typed;
                for (int i = 0; i < todo.size() && left > 0; i++) {
                    line(todo.get(i), x + pad + 18, cy + 8 + i * lineH, ink, left, z);
                    left -= todo.get(i).chars;
                }
                cy += taskH;
            }
            if (!choices.isEmpty()) {
                cy += 14;
                // Each button as wide as its label needs, the room left over shared out evenly.
                int gap = 10, row = bw - 2 * pad - (choices.size() - 1) * gap - t.shadow, need = 0;
                int[] cw = new int[choices.size()];
                for (int i = 0; i < cw.length; i++) {
                    Btn c = choices.get(i);
                    cw[i] = 6 + 8 * z + 12 + (c.icon != null ? 12 * z : 0) + s.width(c.label, z, true) + 14;
                    need += cw[i];
                }
                for (int i = 0, cx = x + pad; i < cw.length; i++) {
                    int wi = need <= row ? cw[i] + (row - need) / cw.length : row / cw.length;
                    choice(choices.get(i), i + 1, cx, cy, wi, choiceH, z);
                    cx += wi + gap;
                }
            }
        });
        b.wide = true;
    }

    private void item(Map<String, Object> p, List<Card> owners) {
        String id = Ui.str(p.get("item"), "barrier");
        String label = Ui.str(p.get("label"), "");
        int count = p.get("count") instanceof Number n ? Math.max(1, Math.min(999, n.intValue())) : 1;
        int w = width(owners);
        List<Line> desc = p.get("description") instanceof String d && !d.isEmpty() ? wrap(d, w - 48, false, false) : List.of();
        if (desc.size() > 6) desc = desc.subList(0, 6);
        List<Line> lines = desc;
        // The name in big letters (it is read from a few blocks away), on two lines if it must;
        // small (up to three lines) in a very narrow column or when big would cut it.
        List<String> big = w - 48 >= 72 ? tileLines(label, w - 48, 2) : null;
        int lz = big != null && String.join(" ", big).equals(label.trim()) ? 2 : 1;
        List<String> names = lz == 2 ? big : wordLines(label, w - 48, 1, 3);
        int dy = 3 + names.size() * (lz == 2 ? 17 : 11) + 1;
        int h = Math.max(40, dy - 1 + lines.size() * 9 + 2);
        String key = key("i:" + id + ":" + label);
        int text = ink(owners), muted = mutedOn(owners);
        Block b = add(h, label.length() + 4, owners, (x, y, ww, chars) -> {
            boolean hover = key.equals(st.hover);
            int lift = hover ? 1 : 0;
            card(x - lift, y - lift, 37, 37, 6, hover ? t.cHover : t.cField, 2, 2 + lift);
            s.item(id, x + 3 - lift, y + 3 - lift, 31);
            if (count > 1) {
                String n = String.valueOf(count);
                int cw = s.width(n, 1, true) + 7;
                card(x + 38 - cw, y + 27, cw, 13, 5, t.cPrimary, 2, 0);
                s.text(n, x + 38 - cw + 4, y + 30, t.cPrimaryText, 1, true, false);
            }
            int rest = chars;
            for (int i = 0; i < names.size() && rest > 0; i++) {
                String v = names.get(i).substring(0, Math.min(names.get(i).length(), rest));
                int ly = y + 3 + i * (lz == 2 ? 17 : 11);
                caretX = s.text(v, x + 47, ly, text, lz, true, false);
                caretY = ly;
                rest -= names.get(i).length();
            }
            for (int i = 0; i < lines.size() && rest > 0; i++) {
                line(lines.get(i), x + 47, y + dy + i * 9, muted, rest);
                rest -= lines.get(i).chars;
            }
            hits.add(new Hit(x, y, 40, 40, null, label + (count > 1 ? " ×" + count : ""), key));
        });
        b.gap = 5;
    }

    private void stats(List<Element> stats, List<Card> owners) {
        int w = width(owners);
        int per = w >= 200 ? 2 : 1;
        // Two to a row only when every value fits half a row at least small: a value is never cut.
        for (Element el : stats) {
            int avail = (w - 8) / 2 - 2 - (el.props.get("icon") instanceof String i && !i.isBlank() ? 42 : 7) - 7;
            if (s.width(Ui.format(el.props.get("value")), 1, true) > avail) per = 1;
        }
        int tw = (w - (per - 1) * 8) / per;
        for (int i = 0; i < stats.size(); i += per) {
            List<Element> row = stats.subList(i, Math.min(stats.size(), i + per));
            Block b = add(43, 8 * row.size(), owners, (x, y, ww, chars) -> {
                for (int k = 0; k < row.size(); k++) stat(row.get(k).props, x + k * (tw + 8), y, tw - 2);
            });
            b.gap = 6;
        }
        if (!blocks.isEmpty()) blocks.getLast().gap = GAP;
    }

    private void stat(Map<String, Object> p, int x, int y, int w) {
        card(x, y, w, 40, t.radius, t.cTile, 2, 2);
        int tx = x + 7;
        if (p.get("icon") instanceof String icon && !icon.isBlank()) {
            s.item(icon, x + 5, y + 4, 31);
            tx = x + 42;
        }
        int avail = x + w - tx - 7;
        label(fit(upper(Ui.str(p.get("label"), "")), avail, true), tx, y + 6, t.cMuted);
        String value = Ui.format(p.get("value"));
        List<Card> on = List.of(new Card(null, t.cTile, t.cCardText, Theme.dark(t.cTile)));
        int color = tone(p.get("tone") instanceof String v ? v : "heading", on);
        if (s.width(value, 2, false) <= avail) s.text(value, tx, y + 19, color, 2, false, false);
        else s.text(fit(value, avail, true), tx, y + 23, color, 1, true, false);
    }

    private void progress(Map<String, Object> p, List<Card> owners) {
        double max = p.get("max") instanceof Number n && n.doubleValue() > 0 ? n.doubleValue() : 100;
        double value = Js.toNumber(p.get("value"));
        // A max of 0 or less (nothing to do yet): the value alone, not a percent of 100.
        boolean noMax = p.get("max") instanceof Number n && !(n.doubleValue() > 0);
        double ratio = Double.isNaN(value) ? 0 : noMax ? (value > 0 ? 1 : 0) : Math.max(0, Math.min(1, value / max));
        String label = Ui.str(p.get("label"), "");
        String num = noMax ? Ui.format(value) : max == 100 ? Ui.format(value) + "%" : Ui.format(value) + " / " + Ui.format(max);
        int fillColor = barColor(p.get("tone") instanceof String v ? v : null, 0);
        int text = ink(owners);
        add(25, label.length() + 4, owners, (x, y, w, chars) -> {
            int nw = s.width(num, 1, true);
            String l = fit(upper(label), w - nw - 10, true);
            caretX = label(l.substring(0, Math.min(l.length(), chars)), x, y, text);
            caretY = y;
            s.text(num, x + w - nw, y, text, 1, true, false);
            pill(x, y + 11, w - 2, 12, ratio, fillColor);
        });
    }

    private void barChart(Map<String, Object> p, List<Card> owners) {
        List<Element> bars = Ui.elements(flat(p.get("bars")));
        double max = 0;
        int labelW = 0;
        for (Element b : bars) {
            double v = Js.toNumber(b.props.get("value"));
            if (Double.isFinite(v)) max = Math.max(max, v); // one NaN must not flatten every bar
            labelW = Math.max(labelW, s.width(Ui.str(b.props.get("label"), ""), 1, false));
        }
        String unit = p.get("unit") instanceof String u && !u.isBlank() ? " " + u : "";
        int lw = Math.min(labelW, width(owners) / 3);
        double topValue = max;
        int text = ink(owners);
        for (int i = 0; i < bars.size(); i++) {
            Map<String, Object> b = bars.get(i).props;
            double v = Js.toNumber(b.get("value"));
            String label = Ui.str(b.get("label"), "");
            String num = Ui.format(v) + unit;
            int color = barColor(b.get("tone") instanceof String tn ? tn : null, i);
            Block bl = add(15, 6, owners, (x, y, ww, chars) -> {
                s.text(fit(label, lw, false), x, y + 3, text, 1, false, false);
                int nw = s.width(num, 1, true);
                int bx = x + lw + 6, bw = ww - lw - 6 - nw - 10;
                int len = topValue <= 0 || !Double.isFinite(v) ? 0 : (int) Math.round(Math.max(0, v) / topValue * bw);
                if (len > 0) card(bx, y + 1, Math.max(len, 8), 12, 4, color, 2, 2);
                caretX = s.text(num, bx + Math.max(len, 0) + 7, y + 3, text, 1, true, false);
                caretY = y + 3;
            });
            bl.gap = 2;
        }
        if (!bars.isEmpty()) blocks.getLast().gap = GAP;
    }

    private void list(Map<String, Object> p, List<Card> owners) {
        boolean ordered = Js.truthy(p.get("ordered"));
        // A single string (or a value) is a list of one; nested lists (from @Each) are flattened.
        List<Object> items = flat(p.get("items"));
        int w = width(owners);
        int text = ink(owners);
        int n = 1;
        int indent = ordered ? s.width(items.size() + ".", 1, true) + 5 : 11;
        int start = blocks.size();
        for (Object it : items) {
            if (it instanceof Element e && !e.typeName.equals("Text")) { node(e, null, owners); continue; } // a component in a list: drawn as itself
            String bullet = ordered ? (n++) + "." : null;
            List<Line> lines = wrap(it instanceof Element e ? Ui.str(e.props.get("text"), "") : Ui.format(it), w - indent, false, false);
            for (int i = 0; i < lines.size(); i++) {
                Line line = lines.get(i);
                boolean first = i == 0;
                Block b = add(LINE, Math.max(1, line.chars), owners, (x, y, ww, chars) -> {
                    if (first) {
                        if (bullet != null) s.text(bullet, x, y, t.cAccent, 1, true, false);
                        else { s.rect(x + 1, y + 1, 6, 6, 0, t.cOutline); s.rect(x + 2, y + 2, 4, 4, 0, t.cAccent); }
                    }
                    line(line, x + indent, y, text, chars);
                });
                b.gap = 1;
            }
        }
        if (blocks.size() > start) blocks.getLast().gap = GAP;
    }

    private void table(List<Element> cols, List<Card> owners) {
        if (cols.isEmpty()) return;
        int w = width(owners);
        int n = cols.size(), rows = 0;
        String[] heads = new String[n];
        List<List<?>> data = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            heads[i] = upper(Ui.str(cols.get(i).props.get("label"), ""));
            Object raw = cols.get(i).props.get("data");
            List<?> d = raw instanceof List<?> l ? l : raw == null ? List.of() : List.of(raw);
            data.add(d);
            rows = Math.max(rows, d.size());
        }
        int more = Math.max(0, rows - 40);
        rows = Math.min(rows, 40);
        String tk = key("t:");
        int[] cw = new int[n];
        int sum = 0;
        for (int i = 0; i < n; i++) {
            cw[i] = labelWidth(heads[i]) + 12;
            for (int r = 0; r < rows; r++) cw[i] = Math.max(cw[i], s.width(Ui.cell(data.get(i), r), 1, i == 0) + 12);
            sum += cw[i];
        }
        // Too wide for one column: the table spans the whole spread.
        boolean wide = sum > w;
        List<Card> own = owners;
        if (wide) {
            w = fullW;
            own = List.of();
        }
        while (sum > w) {
            int widest = 0;
            for (int i = 1; i < n; i++) if (cw[i] > cw[widest]) widest = i;
            if (cw[widest] <= 24) break;
            cw[widest]--;
            sum--;
        }
        if (sum < w) cw[n - 1] += w - sum;
        int rowCount = rows;
        Block head = add(16, 4, own, (x, y, ww, chars) -> {
            if (wide) s.rect(x + t.shadow, y + t.shadow, ww, 16, 0, t.cShadow);
            s.rect(x, y, ww, 16, 0, t.cOutline);
            int cx = x;
            for (int i = 0; i < n; i++) {
                label(fit(heads[i], cw[i] - 10, true), cx + 6, y + 5, t.cTickerText);
                cx += cw[i];
            }
        });
        head.gap = 0;
        head.wide = wide;
        head.keep = true;
        Block last = head;
        for (int r = 0; r < rows; r++) {
            int row = r;
            String[] cells = new String[n];
            for (int i = 0; i < n; i++) cells[i] = Ui.cell(data.get(i), r);
            boolean end = r == rowCount - 1;
            last = add(14, 6, own, (x, y, ww, chars) -> {
                if (wide) s.rect(x + ww, y, t.shadow, 14, 0, t.cShadow);
                s.rect(x, y, 2, 14, 0, t.cOutline);
                s.rect(x + ww - 2, y, 2, 14, 0, t.cOutline);
                s.rect(x + 2, y, ww - 4, end ? 12 : 13, 0, row % 2 == 0 ? t.cCard : t.cTile);
                s.rect(x + 2, y + (end ? 12 : 13), ww - 4, end ? 2 : 1, 0, t.cOutline);
                if (end && wide) s.rect(x + t.shadow, y + 14, ww, t.shadow, 0, t.cShadow);
                int cx = x;
                for (int i = 0; i < n; i++) {
                    String v = fit(cells[i], cw[i] - 10, i == 0);
                    s.text(v, cx + 6, y + 3, t.cCardText, 1, i == 0, false);
                    if (!v.equals(cells[i])) hits.add(new Hit(cx, y, cw[i], 14, null, cells[i], tk + row + "." + i));
                    cx += cw[i];
                }
                caretX = cx - 6;
                caretY = y + 3;
            });
            last.gap = 0;
            last.wide = wide;
        }
        last.gap = GAP + (wide ? t.shadow : 0);
        if (more > 0) paragraph("+" + more + " more rows", "muted", own); // capped, but never silently
    }

    private void link(Map<String, Object> p, List<Card> owners) {
        String url = Ui.str(p.get("url"), "");
        String label = Ui.str(p.get("text"), url);
        String key = key("l:" + url);
        boolean dark = dark(owners);
        add(LINE + 1, label.length(), owners, (x, y, w, chars) -> {
            boolean hover = key.equals(st.hover);
            String v = fit(label, w - 12, true);
            v = v.substring(0, Math.min(v.length(), chars));
            int c = hover ? t.cAccent : dark ? t.cLinkOnDark : t.cLink;
            int end = s.text(v, x, y, c, 1, true, false);
            s.rect(x, y + 9, end - x - 1, hover ? 2 : 1, 0, c);
            s.glyph("link", end + 2, y, 8, c);
            caretX = end + 10;
            caretY = y;
            hits.add(new Hit(x, y - 1, end - x + 11, 12, new Url(url), url, key));
        });
    }

    private void head(Map<String, Object> p, List<Card> owners) {
        String player = Ui.str(p.get("player"), "Steve");
        String label = Ui.str(p.get("label"), player);
        int text = ink(owners);
        Block b = add(30, label.length(), owners, (x, y, w, chars) -> {
            card(x, y, 29, 29, 5, t.cTile, 2, 2);
            s.head(player, x + 3, y + 3, 23);
            String v = fit(label, w - 38, true);
            caretX = s.text(v.substring(0, Math.min(v.length(), chars)), x + 37, y + 10, text, 1, true, false);
            caretY = y + 10;
        });
        b.gap = 6;
    }

    /**
     * An NPC speaking: their portrait (skin) with a name plate, a speech bubble that types itself
     * out, then numbered answers. Spans the whole wall, like the dialog box of an RPG.
     */
    private void dialog(Map<String, Object> p, String form, List<Card> owners) {
        if (bubble) { speechBubble(p, form, owners); return; }
        String speaker = Ui.str(p.get("speaker"), "");
        String face = Ui.str(p.get("face"), speaker);
        String text = Ui.str(p.get("text"), "");
        List<Btn> choices = new ArrayList<>();
        for (Element e : Ui.elements(flat(p.get("choices")))) choices.add(btn(e, form));
        int portrait = 78, gap = 18;
        int bubbleW = fullW - portrait - gap - t.shadow;
        List<Line> lines = wrap(text, bubbleW - 20, false, false);
        int textChars = 0;
        for (Line l : lines) textChars += l.chars;
        int bubbleH = Math.max(34, lines.size() * LINE + 16);
        int choiceH = 22;
        int per = answerColumns(choices.size(), bubbleH + 8, choiceH + 5), rowsC = (choices.size() + per - 1) / per;
        int cw = per == 1 ? bubbleW : (bubbleW - 8) / 2;
        int h = Math.max(portrait + 14, bubbleH + 8 + rowsC * (choiceH + 5));
        int typed = textChars;
        String plate = upper(speaker);
        Block b = add(h, textChars + choices.size() * 4, owners, (x, y, w, chars) -> {
            // Portrait: the speaker's face on a tile, the name on a sticker across its foot.
            card(x, y, portrait, portrait, t.radius + 2, t.cTile, t.stroke, t.shadow);
            s.head(face, x + 7, y + 7, portrait - 14);
            if (!plate.isBlank()) {
                String v = fit(plate, portrait + 30, true);
                int pw = s.width(v, 1, true) + 14, px = x + (portrait - pw) / 2;
                card(px, y + portrait - 8, pw, 16, 6, t.cPrimary, t.stroke, 2);
                s.text(v, px + 7, y + portrait - 4, t.cPrimaryText, 1, true, false);
            }
            // Speech bubble with a tail toward the portrait.
            int bx = x + portrait + gap;
            card(bx, y, bubbleW, bubbleH, t.radius + 2, t.cCard, t.stroke, t.shadow);
            int ty = y + 14;
            s.rect(bx - 6, ty - 3, 8, 8, 0, t.cOutline);
            s.rect(bx - 3, ty - 1, 6, 4, 0, t.cCard);
            int rest = chars;
            for (int i = 0; i < lines.size() && rest > 0; i++) {
                line(lines.get(i), bx + 10, y + 9 + i * LINE, t.cCardText, rest);
                rest -= lines.get(i).chars;
            }
            if (chars < typed) return; // the answers appear once the NPC has finished speaking
            int cy = y + bubbleH + 8;
            for (int i = 0; i < choices.size(); i++) {
                if (chars < typed + choices.size() * 4) break; // all at once, after a beat: never half a list
                choice(choices.get(i), i + 1, bx + i % per * (cw + 8), cy + i / per * (choiceH + 5), cw, choiceH);
            }
        });
        b.wide = true;
        b.gap = GAP + t.shadow;
    }

    /**
     * A Dialog as a comic speech bubble: the speaker's name on a sticker across its top edge, the
     * text typing itself out, the answers inside, and a stepped tail toward the speaker below.
     */
    /**
     * One rect of a side tail, given for the left edge of the bubble at x (width bw); mirrored
     * onto its right edge when the NPC stands right of it. The shadow falls down and right.
     */
    private void sideRect(int x, int bw, int rx, int ry, int rw, int rh, int shadow, int color) {
        if (speaker == SIDE_R) rx = 2 * x + bw - rx - rw;
        s.rect(rx + shadow, ry + shadow, rw, rh, 0, color);
    }

    private void speechBubble(Map<String, Object> p, String form, List<Card> owners) {
        String plate = upper(Ui.str(p.get("speaker"), ""));
        String text = Ui.str(p.get("text"), "");
        List<Btn> choices = new ArrayList<>();
        for (Element e : Ui.elements(flat(p.get("choices")))) choices.add(btn(e, form));
        int w = fullW, pad = 14, z = 2, lineH = LINE * z, choiceH = 30, steps = 5, step = 4;
        List<Line> lines = wrap(text, (w - 2 * pad) / z, false, false);
        int textChars = 0;
        for (Line l : lines) textChars += l.chars;
        int typed = textChars;
        int per = answerColumns(choices.size(), 12 + 18 + lines.size() * lineH + 12 + steps * step + t.stroke, choiceH + 5), rowsC = (choices.size() + per - 1) / per;
        int bodyH = 18 + lines.size() * lineH + (choices.isEmpty() ? 4 : 8 + rowsC * (choiceH + 5)) + 4;
        Block b = add(12 + bodyH + steps * step + t.stroke, textChars + choices.size() * 4, owners, (x, y, bw, chars) -> {
            int by = y + 12, r = t.radius + 4, st = t.stroke;
            card(x, by, bw, bodyH, r, t.cCard, st, t.shadow);
            // The tail: a stepped triangle hanging from the bubble, its tip at the speaker. Centered
            // over an NPC the bubble floats in front of (speaker 0); leaning toward one beside it.
            // Shadow, then outline, then fill, so every step keeps a clean edge; the first step
            // covers the bubble's bottom outline, so tail and bubble are one shape.
            int lean = speaker < 0 ? -3 : speaker > 0 ? 3 : 0;
            int tip = speaker < 0 ? x + 40 : speaker > 0 ? x + bw - 40 : x + bw / 2;
            int ty = by + bodyH - st;
            boolean side = speaker == SIDE || speaker == SIDE_R;
            if (side) {
                // The NPC stands beside the bubble: the tail comes out of that edge, low down,
                // pointing at their head (drawn for the left edge, mirrored for the right).
                int my = by + bodyH - 30;
                for (int pass = 0; pass < 3; pass++) {
                    for (int i = 0; i < steps; i++) {
                        int hh = 26 - i * 6, sx = x + st - (i + 1) * step, sy = my - hh / 2 + i;
                        if (pass == 0) sideRect(x, bw, sx, sy, step, hh, t.shadow, t.cShadow);
                        else if (pass == 1) sideRect(x, bw, sx - st, sy - st, step + (i == 0 ? 0 : st), hh + 2 * st, 0, t.cOutline);
                        else sideRect(x, bw, sx, sy, step + (i == 0 ? st : 0), hh, 0, t.cCard);
                    }
                }
            }
            for (int pass = 0; pass < 3 && !side; pass++) {
                for (int i = 0; i < steps; i++) {
                    int ww = 26 - i * 6, sx = tip - ww / 2 + lean * i, sy = ty + i * step;
                    if (pass == 0) s.rect(sx + t.shadow, sy + t.shadow, ww, step, 0, t.cShadow);
                    else if (pass == 1) s.rect(sx - st, sy + (i == 0 ? st : 0), ww + 2 * st, step + st - (i == 0 ? st : 0), 0, t.cOutline);
                    else s.rect(sx, sy, ww, step, 0, t.cCard);
                }
            }
            if (!plate.isBlank()) {
                // The speaker name, as big as the text it says (it is read from a distance).
                String v = fit(plate, bw / 2, true, 2);
                int pw = s.width(v, 2, true) + 18;
                card(x + pad - 4, y - 4, pw, 26, 6, t.cPrimary, st, 2);
                s.text(v, x + pad + 5, y + 1, t.cPrimaryText, 2, true, false);
            }
            int rest = chars;
            for (int i = 0; i < lines.size() && rest > 0; i++) {
                line(lines.get(i), x + pad, by + 16 + i * lineH, t.cCardText, rest, z);
                rest -= lines.get(i).chars;
            }
            if (chars < typed) return; // the answers appear once the speaker has finished
            int cy = by + 18 + lines.size() * lineH + 6, full = bw - 2 * pad + 8 - t.shadow, cw = per == 1 ? full : (full - 8) / 2;
            for (int i = 0; i < choices.size(); i++) {
                if (chars < typed + choices.size() * 4) break; // all at once, after a beat: never half a list
                choice(choices.get(i), i + 1, x + pad - 4 + i % per * (cw + 8), cy + i / per * (choiceH + 5), cw, choiceH, z);
            }
        });
        b.wide = true;
        b.gap = GAP;
    }

    /**
     * Answers in one column, or two where five or more would run off the bottom of the wall (a
     * dialog is one block, paging can't split it: the last answers were lost).
     */
    private int answerColumns(int n, int fixed, int row) {
        return n >= 5 && fixed + n * row > bottom - top ? 2 : 1;
    }

    // ── Name tags ─────────────────────────────────────────────────────────

    /**
     * Screen style "tag": no wall, the Nameplates stand centered on the bottom edge, stacked
     * upwards (the wall floats over an NPC's head, so the last one sits just above it).
     */
    private void tag(List<Element> plates) {
        int y = H - 2;
        for (int i = plates.size() - 1; i >= 0; i--) {
            Element e = plates.get(i);
            if (e.typeName.equals("Nameplate")) y = nameplate(e.props, y, 0, W) - 6;
        }
    }

    /**
     * One name tag, bottom at y; returns its top. The same parts as the speech bubble's name plate,
     * built up: a role chip, the plate (icon, name, rank chip) and a badge over it.
     */
    private int nameplate(Map<String, Object> p, int bottom, int left, int area) {
        String name = upper(Ui.str(p.get("name"), ""));
        String role = Ui.str(p.get("role"), "").toUpperCase(Locale.ROOT);
        String rank = upper(Ui.str(p.get("rank"), ""));
        String badge = Ui.str(p.get("badge"), "");
        String icon = Ui.str(p.get("icon"), "");
        String tone = p.get("tone") instanceof String v ? v : "";
        int fill = switch (tone) {
            case "gold", "warning" -> t.cGold;
            case "danger" -> t.cDangerButton;
            case "info" -> t.cBlue;
            case "success" -> t.cGreen;
            case "muted" -> t.cMutedCard;
            default -> t.cPrimary;
        };
        int ink = tone.isEmpty() ? t.cPrimaryText : Theme.dark(fill) ? t.cOnDark : t.cCardText;
        int st = t.stroke, mid = left + area / 2, y = bottom;
        // The role: small light letters on a dark chip.
        if (!role.isBlank()) {
            String v = fit(role, area - 24, true, 2);
            int w = s.width(v, 2, true) + 14, h = 22;
            y -= h;
            card(mid - w / 2, y, w, h, 6, (0xE6 << 24) | (t.cOutline & 0xFFFFFF), 0, 0);
            s.text(v, mid - w / 2 + 7, y + 4, t.cOnDark, 2, true, false);
            y -= 3;
        }
        // The plate: icon, name, and the rank on a keycap at its right end.
        int nameScale = 3, ih = 26, rw = 0;
        String r = rank.isBlank() ? "" : fit(rank, 120, true, 2);
        if (!r.isEmpty()) rw = s.width(r, 2, true) + 12;
        int iconW = icon.isBlank() ? 0 : ih + 6;
        int room = area - 2 * st - 24 - iconW - (rw > 0 ? rw + 8 : 0);
        while (nameScale > 2 && s.width(name, nameScale, true) > room) nameScale--;
        String v = fit(name, room, true, nameScale);
        int nw = s.width(v, nameScale, true), h = 7 * nameScale + 16;
        int w = 12 + iconW + nw + (rw > 0 ? 8 + rw : 0) + 12;
        int x = mid - w / 2;
        y -= h;
        card(x, y, w, h, 8, fill, st, t.shadow);
        int cx = x + 12;
        if (iconW > 0) {
            s.item(icon, cx, y + (h - ih) / 2, ih);
            cx += iconW;
        }
        s.text(v, cx, y + (h - 7 * nameScale) / 2, ink, nameScale, true, false);
        if (rw > 0) {
            int kx = cx + nw + 8, kh = 22;
            card(kx, y + (h - kh) / 2, rw, kh, 5, t.cOutline, 0, 0);
            s.text(r, kx + 6, y + (h - 14) / 2, t.cGoldOnDark, 2, true, false);
        }
        // The badge: a marker standing on the plate, like a quest giver's.
        if (!badge.isBlank()) {
            String b = fit(badge, 60, true, 3);
            int bf = badge.equals("?") ? t.cGreen : t.cGold;
            int bw = Math.max(26, s.width(b, 3, true) + 14), bh = 30;
            y -= bh + 4;
            card(mid - bw / 2, y, bw, bh, 8, bf, st, t.shadow);
            s.text(b, mid - s.width(b, 3, true) / 2, y + (bh - 21) / 2, Theme.dark(bf) ? t.cOnDark : t.cOutline, 3, true, false);
        }
        return y;
    }

    /** One answer in a Dialog: a number keycap, the text, and an arrow while hovered. */
    private void choice(Btn b, int n, int x, int y, int w, int h) { choice(b, n, x, y, w, h, 1); }

    private void choice(Btn b, int n, int x, int y, int w, int h, int z) {
        boolean hover = b.key.equals(st.hover);
        boolean primary = b.variant.equals("primary"), danger = b.variant.equals("danger");
        int fill = hover ? t.cHover : primary ? t.cPrimary : danger ? t.cDangerButton : t.cSecondary;
        int text = hover || primary ? t.cPrimaryText : danger ? t.cDangerText : t.cSecondaryText;
        int lift = hover ? 2 : 0;
        s.group(b.key);
        card(x + lift, y, w - lift, h, t.radius, fill, t.stroke, t.shadow);
        int ty = y + (h - 7 * z) / 2, key = 6 + 8 * z;
        card(x + lift + 5, y + (h - key) / 2, key, key, 4, t.cOutline, 0, 0);
        s.text(String.valueOf(n), x + lift + 5 + (key - s.width(String.valueOf(n), z, true)) / 2, ty, t.cOnDark, z, true, false);
        int tx = x + lift + key + 12;
        if (b.icon != null) {
            s.item(b.icon, tx, ty, 8 * z);
            tx += 12 * z;
        }
        // The whole label first (a size smaller rather than cut); the hover arrow only where it leaves room for it.
        int lz = z > 1 && s.width(b.label, z, true) > w - (tx - x) - 12 ? z - 1 : z;
        String label = fit(b.label, w - (tx - x) - 12, true, lz);
        int end = tx + s.width(label, lz, true);
        s.text(label, tx, y + (h - 7 * lz) / 2, text, lz, true, false);
        if (hover && end + 6 <= x + w - 8 - 8 * z) s.glyph("right", x + w - 8 - 8 * z, ty, 8 * z, text);
        s.group(null);
        hits.add(new Hit(x, y, w + t.shadow, h + t.shadow, b.handler, b.tooltip, b.key));
    }

    // ── Form controls ─────────────────────────────────────────────────────

    private Ui.Field field(Element el, String form) {
        Map<String, Object> p = el.props;
        String name = Ui.str(p.get("name"), "field" + fields.size());
        Evaluator.Binding binding = p.get("value") instanceof Evaluator.Binding b ? b : null;
        Object current = binding != null ? values.apply("$", binding.target()) : values.apply(form, name);
        if (current == null && binding == null && p.get("value") != null) current = p.get("value");
        List<String> options = null;
        if (el.typeName.equals("Select")) {
            options = new ArrayList<>();
            for (String[] o : options(p.get("options"))) options.add(o[0]);
        }
        Ui.Field f = new Ui.Field(el.typeName, form, name, binding, Rules.parse(p.get("rules")), options, Ui.str(p.get("label"), name), current);
        fields.add(f);
        return f;
    }

    /** A Select's options as {value, label, icon} (layout, drawing and the field read the same list). */
    private static List<String[]> options(Object v) {
        List<String[]> out = new ArrayList<>();
        for (Element e : Ui.elements(flat(v))) {
            String value = Ui.str(e.props.get("value"), "");
            String icon = e.props.get("icon") instanceof String i && !i.isBlank() ? i : null;
            out.add(new String[]{value, Ui.str(e.props.get("label"), value), icon});
        }
        return out;
    }

    private void fieldLabel(Ui.Field f, int x, int y, int w, String right, int color) {
        boolean required = f.rules().stream().anyMatch(r -> r.type().equals("required"));
        int rw = right == null ? 0 : s.width(right, 1, true) + 6;
        String v = fit(upper(f.label()), w - rw - (required ? 8 : 0), true);
        int end = label(v, x, y, color);
        if (required) s.text("*", end + 1, y, t.cAccent, 1, true, false);
        if (right != null) s.text(right, x + w - rw + 6, y, color, 1, true, false);
        caretX = end;
        caretY = y;
    }

    private void errorLine(Ui.Field f, int x, int y, int w) {
        String err = errors.get(f.id());
        if (err == null) return;
        int tw = Math.min(w - 2, s.width(err, 1, false) + 18);
        card(x, y, tw, 13, 5, t.cDangerButton, 2, 0);
        s.glyph("warn", x + 4, y + 2, 8, t.cDangerText);
        s.text(fit(err, tw - 16, false), x + 12, y + 3, t.cDangerText, 1, false, false);
    }

    private static final int ERR = 15;

    private void input(Element el, String form, List<Card> owners) {
        Ui.Field f = field(el, form);
        boolean multi = Boolean.TRUE.equals(el.props.get("multiline"));
        boolean focused = f.id().equals(st.focus);
        String placeholder = el.props.get("placeholder") instanceof String v && !v.isBlank() ? v : null;
        int box = multi ? 38 : 20;
        int h = 12 + box + (errors.containsKey(f.id()) ? ERR + 2 : 0);
        String key = key("f:" + f.id());
        int text = ink(owners);
        add(h, f.label().length() + 4, owners, (x, y, w, chars) -> {
            boolean hover = key.equals(st.hover);
            fieldLabel(f, x, y, w, null, text);
            int by = y + 11, bw = w - 2;
            if (focused) s.rect(x - 2, by - 2, bw + 4, box + 4, t.radius + 1, t.cFocus);
            card(x, by, bw, box, t.radius - 1, t.cField, 2, focused ? 0 : hover ? 3 : 2);
            String value = f.initial() == null ? "" : Js.toStr(f.initial());
            int tx = x + 7, ty = by + (multi ? 6 : (box - 8) / 2);
            int hintW = focused ? labelWidth("PRESS T") + 12 : 0;
            if (value.isEmpty()) {
                String hint = focused ? "Type in chat" : placeholder != null ? placeholder : "Click, then type in chat";
                s.text(fit(hint, bw - 14 - hintW, false), tx, ty, t.cMuted, 1, false, true);
            } else if (multi) {
                List<Line> lines = wrap(value, bw - 14 - hintW, false, false);
                int from = Math.max(0, lines.size() - 3);
                for (int i = from, cy = ty; i < lines.size(); i++, cy += 9) line(lines.get(i), tx, cy, t.cFieldText, Integer.MAX_VALUE);
            } else {
                String v = value;
                while (v.length() > 1 && s.width(v, 1, false) > bw - 16 - hintW) v = v.substring(1);
                s.text(v, tx, ty, t.cFieldText, 1, false, false);
            }
            if (focused) {
                int hw = hintW - 4, hx = x + bw - hw - 4, hy = by + (multi ? 4 : (box - 14) / 2);
                card(hx, hy, hw, 14, 5, t.cFocus, 2, 0);
                label("PRESS T", hx + 6, hy + 4, t.cPrimaryText);
            }
            errorLine(f, x, by + box + 3, w);
            // No tooltip over a field's error line: it would hide the message right under the crosshair.
            hits.add(new Hit(x, by, bw, box, new Focus(f), errors.containsKey(f.id()) ? null : focused ? "Press T and type the value in chat" : "Click, then type in chat", key));
        });
    }

    private void checkbox(Element el, String form, List<Card> owners) {
        Ui.Field f = field(el, form);
        String key = key("f:" + f.id());
        boolean err = errors.containsKey(f.id());
        int text = ink(owners);
        add(17 + (err ? ERR : 0), f.label().length() + 2, owners, (x, y, w, chars) -> {
            boolean hover = key.equals(st.hover), on = Js.truthy(f.initial());
            // A switch: a pill with a knob, in the primary color when on.
            int lift = hover ? 1 : 0, sx = x - lift, sy = y + 1 - lift;
            card(sx, sy, 26, 14, 7, on ? t.cPrimary : t.cField, 2, 2 + lift);
            int kx = on ? sx + 14 : sx + 2;
            s.rect(kx, sy + 2, 10, 10, 5, t.cOutline);
            int end = s.text(fit(f.label(), w - 34, false), x + 33, y + 4, text, 1, false, false);
            caretX = end;
            caretY = y + 4;
            errorLine(f, x, y + 18, w);
            hits.add(new Hit(x - 1, y, end - x + 2, 17, new Toggle(f), null, key));
        });
    }

    private void slider(Element el, String form, List<Card> owners) {
        Ui.Field f = field(el, form);
        Map<String, Object> p = el.props;
        // Mid-stream or from a model: min/max missing, swapped or not finite, a step of 0.
        double a = Js.toNumber(p.get("min")), b = Js.toNumber(p.get("max"));
        if (!Double.isFinite(a)) a = 0;
        if (!Double.isFinite(b)) b = a + 100;
        double min = Math.min(a, b), max = a == b ? a + 1 : Math.max(a, b);
        double step = p.get("step") instanceof Number n && n.doubleValue() > 0 && Double.isFinite(n.doubleValue()) ? n.doubleValue() : 1;
        String key = key("f:" + f.id());
        boolean err = errors.containsKey(f.id());
        int text = ink(owners);
        add(30 + (err ? ERR : 0), f.label().length() + 2, owners, (x, y, w, chars) -> {
            boolean hover = key.equals(st.hover);
            double v = f.initial() == null ? min : Js.toNumber(f.initial());
            if (!Double.isFinite(v)) v = min;
            double ratio = Math.max(0, Math.min(1, (v - min) / (max - min)));
            fieldLabel(f, x, y, w, Ui.format(v), text);
            int ty = y + 16, x0 = x + 7, xe = x + w - 9;
            int kx = x0 + (int) Math.round(ratio * (xe - x0));
            pill(x, ty, w - 2, 10, ratio, t.cAccent);
            int lift = hover ? 1 : 0;
            card(kx - 6 - lift, ty - 3 - lift, 13, 16, 5, hover ? t.cHover : t.cPrimary, 2, 2 + lift);
            s.rect(kx - 1 - lift, ty + 1 - lift, 2, 8, 0, t.cOutline);
            errorLine(f, x, y + 31, w);
            hits.add(new Hit(x, ty - 5, w, 20, new Slide(f, min, max, step, x0, xe), "Click to set, scroll to fine-tune", key));
        });
    }

    private void select(Element el, String form, List<Card> owners) {
        Ui.Field f = field(el, form);
        List<String[]> opts = options(el.props.get("options"));
        int w = width(owners);
        List<int[]> pos = new ArrayList<>();
        int cx = 0, row = 0;
        for (String[] o : opts) {
            int pw = Math.min(w - 4, s.width(o[1], 1, true) + 18 + (o[2] != null ? 12 : 0));
            if (cx > 0 && cx + pw > w - 4) { cx = 0; row++; }
            pos.add(new int[]{cx, row, pw});
            cx += pw + 5;
        }
        int rows = opts.isEmpty() ? 0 : row + 1;
        boolean err = errors.containsKey(f.id());
        String base = key("f:" + f.id());
        int text = ink(owners);
        add(12 + rows * 20 + (err ? ERR : 0), f.label().length() + 4 * opts.size(), owners, (x, y, ww, chars) -> {
            fieldLabel(f, x, y, ww, null, text);
            String cur = f.initial() == null ? null : Js.toStr(f.initial());
            for (int i = 0; i < opts.size(); i++) {
                String value = opts.get(i)[0], label = opts.get(i)[1], icon = opts.get(i)[2];
                int[] ps = pos.get(i);
                String key = base + "." + i;
                boolean on = value.equals(cur), hover = key.equals(st.hover);
                int lift = hover && !on ? 1 : 0;
                int bx = x + ps[0], by = y + 12 + ps[1] * 20;
                // Chips: the chosen one is pressed in (no shadow) and inked.
                int ox = on ? 2 : -lift, oy = on ? 2 : -lift;
                card(bx + ox, by + oy, ps[2], 16, 8, on ? t.cSelected : hover ? t.cHover : t.cField, 2, on ? 0 : 2 + lift);
                int iw = icon != null ? 12 : 0;
                String v = fit(label, ps[2] - 12 - iw, true);
                int tx = bx + ox + (ps[2] - s.width(v, 1, true) - iw) / 2;
                if (icon != null) s.item(icon, tx, by + oy + 4, 8);
                s.text(v, tx + iw, by + oy + 4, on ? t.cSelectedText : t.cFieldText, 1, true, false);
                hits.add(new Hit(bx, by, ps[2] + 2, 18, new Pick(f, value), null, key));
            }
            errorLine(f, x, y + 12 + rows * 20, ww);
        });
    }

    // ── Buttons ───────────────────────────────────────────────────────────

    private record Btn(String label, String variant, String tooltip, String icon, Handler handler, String key) {}

    private Btn btn(Element el, String form) {
        Map<String, Object> p = el.props;
        String label = Ui.str(p.get("label"), "OK");
        return new Btn(label, p.get("variant") instanceof String v ? v : "secondary", p.get("tooltip") instanceof String v ? v : null,
            p.get("icon") instanceof String v && !v.isBlank() ? v : null, new Act(p.get("action"), form, label), key("b:" + label));
    }

    private int btnWidth(Btn b, int max) {
        return Math.min(max, s.width(upper(b.label), 1, true) + 22 + (b.icon != null ? 12 : 0));
    }

    private void buttons(List<Element> els, String form, List<Card> owners) {
        int w = width(owners);
        List<Btn> all = new ArrayList<>();
        for (Element e : els) all.add(btn(e, form));
        List<List<Btn>> rows = new ArrayList<>();
        List<Btn> row = new ArrayList<>();
        int used = 0;
        for (Btn b : all) {
            int bw = btnWidth(b, w - 4);
            if (!row.isEmpty() && used + bw > w - 4) { rows.add(row); row = new ArrayList<>(); used = 0; }
            row.add(b);
            used += bw + 8;
        }
        if (!row.isEmpty()) rows.add(row);
        for (List<Btn> r : rows) {
            Block b = add(24, 6 * r.size(), owners, (x, y, ww, chars) -> {
                int cx = x;
                for (Btn bt : r) cx += button(bt, cx, y, btnWidth(bt, ww - 4)) + 8;
            });
            b.gap = 4;
        }
        if (!rows.isEmpty()) blocks.getLast().gap = GAP;
    }

    /** A button with an ink stroke and a hard shadow; hover lifts it. Returns its width. */
    private int button(Btn b, int x, int y, int w) {
        boolean hover = b.key.equals(st.hover);
        int fill, text;
        switch (b.variant) {
            case "primary" -> { fill = t.cPrimary; text = t.cPrimaryText; }
            case "danger" -> { fill = t.cDangerButton; text = t.cDangerText; }
            default -> { fill = t.cSecondary; text = t.cSecondaryText; }
        }
        int lift = hover ? 1 : 0;
        s.group(b.key);
        card(x - lift, y - lift, w, 20, t.radius, hover ? (fill == t.cPrimary ? t.cHover : Theme.lighter(fill, 28)) : fill, t.stroke, t.shadow + lift);
        String v = fit(upper(b.label), w - 16 - (b.icon != null ? 12 : 0), true);
        int sw = s.width(v, 1, true) + (b.icon != null ? 12 : 0);
        int tx = x - lift + (w - sw) / 2, ty = y + 6 - lift;
        if (b.icon != null) {
            s.item(b.icon, tx, ty, 8);
            tx += 12;
        }
        s.text(v, tx, ty, text, 1, true, false);
        s.group(null);
        caretX = x + w;
        caretY = ty;
        hits.add(new Hit(x - 1, y - 1, w + t.shadow, 20 + t.shadow, b.handler, b.tooltip, b.key));
        return w;
    }

    // ── Grid of tiles ─────────────────────────────────────────────────────

    private static final int TILE_H = 132, TILE_COMPACT = 58, TILE_GAP = 8;

    /**
     * Tiles in rows: a big item icon, the label and a caption, each tile one click target. At the
     * top level (no card around it) the grid spans the whole wall, so the tiles are big enough to
     * read from a few blocks away. One block per row, so rows can flow on to the next column.
     */
    private void grid(List<Element> tiles, Object columns, String form, List<Card> owners) {
        if (tiles.isEmpty()) return;
        boolean wide = owners.isEmpty();
        int w = wide ? fullW : width(owners);
        int per = columns instanceof Number n && n.intValue() > 0 ? n.intValue() : Math.max(1, Math.min(4, (w + TILE_GAP) / (110 + TILE_GAP)));
        per = Math.min(Math.min(per, tiles.size()), Math.max(1, (w + TILE_GAP) / (56 + TILE_GAP))); // columns: 50 must not make 4-pixel tiles
        List<Btn> all = new ArrayList<>();
        List<String> captions = new ArrayList<>();
        List<Boolean> live = new ArrayList<>();
        for (Element e : tiles) {
            all.add(btn(e, form));
            live.add(e.props.get("action") != null); // without one it only shows (a picture, not a button)
            captions.add(e.props.get("caption") == null ? "" : Ui.str(e.props.get("caption"), ""));
        }
        // Big tiles where there is room; where their rows would not fit on a page next to the
        // rest (a small wall, big text), compact ones: icon beside the label, half as tall, and
        // wide enough for a name (fewer per row).
        int rows = (all.size() + per - 1) / per;
        boolean compact = rows * (TILE_H + TILE_GAP) > bottom - top - 70;
        if (compact) per = Math.max(1, Math.min(per, (w + TILE_GAP) / (170 + TILE_GAP)));
        int cols = per;
        int th0 = compact ? TILE_COMPACT : TILE_H;
        // Compact tiles as tall as their text: names (and prices) big when every name fits big on
        // at most two lines, else everything small. One size for the whole grid.
        int tw0 = (w - t.shadow - (cols - 1) * TILE_GAP) / cols;
        int lines = compact ? compactLines(all, tw0, 66) : 0;
        int z = lines > 0 ? 2 : 1;
        int th = compact && lines > 0 ? (lines == 2 ? 70 : 56) : th0;
        for (int i = 0; i < all.size(); i += cols) {
            int from = i, to = Math.min(all.size(), i + cols);
            Block b = add(th, 4 * (to - from), owners, (x, y, ww, chars) -> {
                int tw = (ww - t.shadow - (cols - 1) * TILE_GAP) / cols;
                for (int k = from; k < to; k++) {
                    int tx = x + (k - from) * (tw + TILE_GAP);
                    if (compact) compactTile(all.get(k), captions.get(k), live.get(k), tx, y, tw, th - 4, z);
                    else tile(all.get(k), captions.get(k), live.get(k), tx, y, tw, th - 4);
                }
            });
            b.wide = wide;
            b.gap = TILE_GAP;
        }
        blocks.getLast().gap = GAP;
    }

    /** One tile: a raised card, the icon on top, the label (big if it fits) and the caption. */
    private void tile(Btn b, String caption, boolean live, int x, int y, int w, int h) {
        boolean hover = live && b.key.equals(st.hover);
        int fill, text;
        switch (b.variant) {
            case "primary" -> { fill = t.cPrimary; text = t.cPrimaryText; }
            case "danger" -> { fill = t.cDangerButton; text = t.cDangerText; }
            default -> { fill = t.cSecondary; text = t.cSecondaryText; }
        }
        int lift = hover ? 2 : 0;
        s.group(b.key);
        card(x, y - lift, w, h, t.radius + 2, hover ? t.cHover : fill, t.stroke, t.shadow + lift);
        int ink = hover ? t.cPrimaryText : text;
        if (w >= 280) {
            // A wide tile (a grid of one, say an item's detail): big icon on the left, big name beside it.
            int icon = h - 20, tx = x + 14;
            if (b.icon != null) {
                s.item(b.icon, tx, y + 10 - lift, icon);
                tx += icon + 16;
            }
            int room = x + w - tx - 10;
            int z = s.width(b.label, 3, true) <= room ? 3 : 2;
            s.text(fit(b.label, room, true, z), tx, y + h / 2 - 8 * z - 2 - lift, ink, z, true, false);
            if (!caption.isBlank()) s.text(fit(caption, room, false, 2), tx, y + h / 2 + 6 - lift, ink, 2, false, false);
            s.group(null);
            if (live) hits.add(new Hit(x, y - lift, w + t.shadow, h + t.shadow, b.handler, b.tooltip, b.key));
            return;
        }
        // The icon big, in a slot like an Item's; the label big, on up to two lines (centered in
        // that room); the caption (a price) under it.
        int slot = 52, icon = 40;
        if (b.icon != null) {
            card(x + (w - slot) / 2, y + 7 - lift, slot, slot, t.radius, t.cCard, t.stroke, 0);
            s.item(b.icon, x + (w - icon) / 2, y + 13 - lift, icon);
        }
        List<String> lines = tileLines(b.label, w - 10, 2);
        int ly = y + (b.icon != null ? 64 : 30) - lift + (lines.size() == 1 ? 9 : 0);
        for (String l : lines) {
            s.text(l, x + (w - s.width(l, 2, true)) / 2, ly, ink, 2, true, false);
            ly += 18;
        }
        if (!caption.isBlank()) {
            int cz = s.width(caption, 2, false) <= w - 10 ? 2 : 1;
            String c = fit(caption, w - 8, false, cz);
            s.text(c, x + (w - s.width(c, cz, false)) / 2, y + h - 26 - lift + (cz == 1 ? 4 : 0), ink, cz, false, false);
        }
        s.group(null);
        if (live) hits.add(new Hit(x, y - lift, w + t.shadow, h + t.shadow, b.handler, b.tooltip, b.key));
    }

    /** A tile where there is little height: the icon in its slot on the left, label and caption beside it. */
    /** Where a compact tile's name starts and how much room it has (after the icon slot). */
    private int compactRoom(Btn b, int w, int h) { return w - 14 - (b.icon != null ? h - 14 + 8 : 0); }

    /** How many lines the longest tile name takes big (1 or 2), or 0 if one does not fit big on two lines. */
    private int compactLines(List<Btn> all, int w, int h) {
        int most = 1;
        for (Btn b : all) {
            int room = compactRoom(b, w, h);
            int lines = 1, used = 0;
            for (String word : b.label.split(" ")) {
                int ww = s.width(word, 2, true);
                if (ww > room) return 0; // a word too long to be big: the whole grid small, not cut
                if (used == 0) used = ww;
                else if (s.width(" " + word, 2, true) + used <= room) used += s.width(" " + word, 2, true);
                else { lines++; used = ww; }
            }
            if (lines > 2) return 0;
            most = Math.max(most, lines);
        }
        return most;
    }

    private void compactTile(Btn b, String caption, boolean live, int x, int y, int w, int h, int z) {
        boolean hover = live && b.key.equals(st.hover);
        int fill, text;
        switch (b.variant) {
            case "primary" -> { fill = t.cPrimary; text = t.cPrimaryText; }
            case "danger" -> { fill = t.cDangerButton; text = t.cDangerText; }
            default -> { fill = t.cSecondary; text = t.cSecondaryText; }
        }
        int lift = hover ? 2 : 0;
        s.group(b.key);
        card(x, y - lift, w, h, t.radius + 2, hover ? t.cHover : fill, t.stroke, t.shadow + lift);
        int ink = hover ? t.cPrimaryText : text;
        int tx = x + 8, slot = h - 14;
        if (b.icon != null) {
            card(tx, y + 7 - lift, slot, slot, t.radius, t.cCard, t.stroke, 0);
            s.item(b.icon, tx + 4, y + 11 - lift, slot - 8);
            tx += slot + 8;
        }
        int room = x + w - tx - 6;
        // The name at the grid's size on up to two lines; the caption under it.
        List<String> lines = tileLines(b.label, room, z);
        boolean cap = !caption.isBlank();
        int textH = lines.size() * 9 * z + (lines.size() - 1) + (cap ? 3 + 9 * z : 0);
        int ly = y + (h - textH) / 2 - lift;
        for (String l : lines) { s.text(fit(l, room, true, z), tx, ly, ink, z, true, false); ly += 9 * z + 1; }
        if (cap) s.text(fit(caption, room, false, z), tx, ly + 2, ink, z, false, false);
        s.group(null);
        if (live) hits.add(new Hit(x, y - lift, w + t.shadow, h + t.shadow, b.handler, b.tooltip, b.key));
    }

    /** A tile label at scale z: words on one or two lines, the rest cut off. */
    private List<String> tileLines(String label, int w, int z) { return wordLines(label, w, z, 2); }

    /** Words on up to max lines at scale z (bold); what is left goes on the last line, cut off. */
    private List<String> wordLines(String label, int w, int z, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : label.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (s.width(next, z, true) <= w || line.isEmpty()) { line = new StringBuilder(next); continue; }
            out.add(line.toString());
            line = new StringBuilder(word);
        }
        if (!line.isEmpty()) out.add(line.toString());
        if (out.size() > max) { List<String> head = new ArrayList<>(out.subList(0, max - 1)); head.add(String.join(" ", out.subList(max - 1, out.size()))); out = head; }
        for (int i = 0; i < out.size(); i++) out.set(i, fit(out.get(i), w, true, z));
        return out;
    }

    // ── Wall, header, footer, ticker ──────────────────────────────────────

    /** The whole wall is one big card: hard shadow, stroke, a background fading from the top. */
    private void wall() {
        int r = t.wallRadius, sh = t.wallShadow, b = t.wallStroke;
        if (sh > 0) s.rect(sh, sh, x1, y1, r, t.cShadow);
        if (Theme.translucent(t.cBackground)) s.frame(0, 0, x1, y1, r, b, t.cOutline);
        else s.rect(0, 0, x1, y1, r, t.cOutline);
        s.gradient(b, b, x1 - 2 * b, y1 - 2 * b, Math.max(0, r - b), t.cBackgroundTop, t.cBackground, t.fadeFrom, t.fadeTo, t.dots);
        if (t.grid > 0) {
            int g = Math.max(8, t.grid); // every line is an entity on displays: grid: 1 would be a thousand
            for (int x = b + g; x < x1 - b; x += g) s.rect(x, b + r, 1, y1 - 2 * b - 2 * r, 0, t.cGridColor);
            for (int y = b + g; y < y1 - b; y += g) s.rect(b + r, y, x1 - 2 * b - 2 * r, 1, 0, t.cGridColor);
        }
    }

    private void header() {
        int x = 16, y = 14;
        if (!t.titleIcon.isBlank()) {
            s.block(t.titleIcon, x - 3, y - 7, 32);
            x += 32;
        }
        if (hud) {
            if (title.isBlank()) return;
            String v = upper(title);
            int maxW = x1 - 16 - x - t.titleExtrude, scale = Math.min(2, t.titleScale);
            while (scale > 1 && s.width(v, scale, false) > maxW) scale--;
            sticker(fit(v, maxW, false, scale), x, y, scale);
            return;
        }
        // Close: a round sticker with a cross (none on a screen the player has to finish).
        int cx = x1 - 36;
        if (closable) {
            String key = "close";
            boolean hover = key.equals(st.hover);
            int lift = hover ? 1 : 0;
            cx -= lift;
            int cy = 11 - lift;
            card(cx, cy, 24, 24, 12, hover ? t.cHover : t.cPrimary, t.stroke, t.shadow + lift);
            s.glyph("close", cx + 6, cy + 6, 12, t.cPrimaryText);
            hits.add(new Hit(cx - 2, cy - 2, 30, 30, new Close(), "Close", key));
        } else cx += 32;
        int edge = cx;
        if (gear != null) {
            // Settings: a sticker like Close, with a comparator on it, left of it.
            boolean gh = "gear".equals(st.hover);
            int gl = gh ? 1 : 0, gx = cx - 32 - gl, gy = 11 - gl;
            card(gx, gy, 24, 24, 12, gh ? t.cHover : t.cField, t.stroke, t.shadow + gl);
            s.item("comparator", gx + 3, gy + 3, 18);
            hits.add(new Hit(gx - 2, gy - 2, 30, 30, new Open(gear), "Your settings", "gear"));
            edge = gx;
        }
        if (back != null) {
            // Back: the same sticker with an arrow, left of the others.
            boolean bh = "back".equals(st.hover);
            int bl = bh ? 1 : 0, bx = edge - 32 - bl, by = 11 - bl;
            card(bx, by, 24, 24, 12, bh ? t.cHover : t.cField, t.stroke, t.shadow + bl);
            s.glyph("left", bx + 6, by + 6, 12, t.cOutline);
            hits.add(new Hit(bx - 2, by - 2, 30, 30, new Open(back), "Back", "back"));
            edge = bx;
        }
        if (title.isBlank()) return;
        String v = upper(title);
        int maxW = edge - 12 - x - t.titleExtrude;
        int scale = modal ? Math.min(2, t.titleScale) : t.titleScale;
        while (scale > 1 && s.width(v, scale, false) > maxW) scale--;
        sticker(fit(v, maxW, false, scale), x, y, scale);
    }

    /** Sticker lettering: light letters, an outline and a hard extrusion down-right. */
    private void sticker(String v, int x, int y, int scale) {
        int o = Math.max(1, scale - 1);
        for (int k = t.titleExtrude + o; k > o; k--) s.text(v, x + k, y + k, t.cTitleShadow, scale, false, false);
        for (int dy = -o; dy <= o; dy += o) for (int dx = -o; dx <= o; dx += o) {
            if (dx != 0 || dy != 0) s.text(v, x + dx, y + dy, t.cTitleOutline, scale, false, false);
        }
        s.text(v, x, y, t.cTitle, scale, false, false);
    }

    /** A small card with bold text, for empty states. */
    private void note(String v, int x, int y) {
        int w = s.width(v, 1, true) + 16;
        card(x, y, w, 18, t.radius, t.cCard, t.stroke, t.shadow);
        s.text(v, x + 8, y + 5, t.cCardText, 1, true, false);
    }

    private void footer(int page, int spreads) {
        int y = tickerY - 28;
        // The page keys (and the page number) sit at the ends; the bottom-bar buttons get the room
        // between them, narrower if they have to, never under the keys.
        int lo = leftX, hi = x1 - leftX;
        String label = (page + 1) + " / " + spreads;
        int lw = s.width(label, 1, true) + 14;
        if (spreads > 1) {
            keycap(leftX, y, false, page > 0, "prev");
            keycap(x1 - leftX - 26, y, true, page < spreads - 1, "next");
            card(leftX + 32, y + 2, lw, 17, 8, t.cTickerBackground, 2, 0);
            s.text(label, leftX + 39, y + 7, t.cTickerText, 1, true, false);
            lo = leftX + 32 + lw + 10;
            hi = x1 - leftX - 26 - 10;
        }
        List<Btn> bs = new ArrayList<>();
        for (int i = 0; i < footer.size(); i++) bs.add(btn(footer.get(i), footerForms.get(i)));
        if (bs.isEmpty()) return;
        if (buttonRows > 1) {
            // As wide as they can be and still fit the rows; rows past the last are left out.
            for (int max : new int[] {160, 112, 80, 48}) {
                List<List<Btn>> rows = pack(bs, max);
                if (rows.size() > buttonRows && max > 48) continue;
                int ry = y - 28 * buttonRows;
                for (List<Btn> row : rows.subList(0, Math.min(buttonRows, rows.size()))) {
                    int tw = -10;
                    for (Btn b : row) tw += btnWidth(b, max) + 10;
                    int x = leftX + Math.max(0, (x1 - 2 * leftX - tw) / 2);
                    for (Btn b : row) x += button(b, x, ry, btnWidth(b, max)) + 10;
                    ry += 28;
                }
                return;
            }
        }
        if (footerRows == 2) { y -= 28; lo = leftX; hi = x1 - leftX; }
        int max = 160, total;
        while (true) {
            total = 0;
            for (Btn b : bs) total += btnWidth(b, max) + 10;
            total -= 10;
            if (total <= hi - lo || max <= 48) break;
            max -= 8;
        }
        int x = lo + Math.max(0, (hi - lo - total) / 2);
        for (Btn b : bs) x += button(b, x, y, btnWidth(b, max)) + 10;
    }

    /** Bottom-bar buttons in rows across the wall, each as wide as max allows. */
    private List<List<Btn>> pack(List<Btn> bs, int max) {
        List<List<Btn>> rows = new ArrayList<>();
        int avail = x1 - 2 * leftX, used = 0;
        for (Btn b : bs) {
            int bw = btnWidth(b, max);
            if (rows.isEmpty() || used + bw > avail) { rows.add(new ArrayList<>()); used = 0; }
            rows.get(rows.size() - 1).add(b);
            used += bw + 10;
        }
        return rows;
    }

    /** A keyboard key: pressed down while hovered. */
    private void keycap(int x, int y, boolean right, boolean enabled, String key) {
        boolean hover = enabled && key.equals(st.hover);
        int press = hover ? 2 : 0;
        int fill = !enabled ? t.cTile : hover ? t.cHover : t.cCard;
        s.rect(x, y + 3, 26, 21, 6, t.cOutline);
        card(x, y + press, 26, 21, 6, fill, 2, 0);
        s.glyph(right ? "right" : "left", x + 9, y + 6 + press, 9, enabled ? t.cOutline : t.cMuted);
        if (enabled) hits.add(new Hit(x - 2, y - 2, 30, 28, new Page(right ? 1 : -1), right ? "Next page (or scroll)" : "Previous page (or scroll)", key));
    }

    private void ticker() {
        if (t.ticker.isBlank()) return;
        String unit = upper(t.ticker.replace("{title}", title.isBlank() ? "OPENUI" : title)) + "   ";
        int x = t.wallStroke + 8, w = x1 - 2 * x;
        s.ticker(unit, x, tickerY + 3, w, 16, t.cTickerBackground, t.cTickerText);
    }

    /** Card boxes behind the blocks of one column; nested cards get inset boxes. */
    private void boxes(int col, int x) {
        int maxDepth = 0;
        for (Block b : blocks) if (b.col == col && b.start < st.reveal && !b.wide) maxDepth = Math.max(maxDepth, b.owners.size());
        for (int d = 0; d < maxDepth; d++) {
            Card open = null;
            int y0 = 0, yEnd = 0;
            for (Block b : blocks) {
                if (b.col != col || b.start >= st.reveal || b.wide) continue;
                Card c = b.owners.size() > d ? b.owners.get(d) : null;
                if (c != open) {
                    if (open != null) box(x, d, y0, yEnd, open);
                    open = c;
                    if (c != null) y0 = b.y - PAD;
                }
                if (c != null) yEnd = b.y + b.h + PAD;
            }
            if (open != null) box(x, d, y0, yEnd, open);
        }
    }

    private void box(int x, int depth, int y0, int yEnd, Card card) {
        int bx = x + depth * PAD, bw = colW - t.shadow - 2 * depth * PAD;
        card(bx, y0, bw, yEnd - y0, Math.max(3, t.radius - depth * 2), card.fill, t.stroke, depth == 0 ? t.shadow : 2);
    }

    // ── Rich text ─────────────────────────────────────────────────────────

    private record Piece(String text, boolean bold, boolean italic, String icon) {}

    private record Line(List<Piece> pieces, int chars) {}

    /** **bold**, *italic* and :item: icons on top of a base style, split into words and spaces. */
    private static List<Piece> tokens(String str, boolean bold0, boolean italic0) {
        List<Piece> out = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        boolean bold = false, italic = false;
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c == '*' && i + 1 < str.length() && str.charAt(i + 1) == '*' && (bold || str.indexOf("**", i + 2) > i + 2)) {
                words(out, buf, bold || bold0, italic || italic0);
                bold = !bold;
                i++;
            } else if (c == ':' && Ui.shortcode(str, i) > 0) {
                int end = Ui.shortcode(str, i);
                words(out, buf, bold || bold0, italic || italic0);
                out.add(new Piece("", bold || bold0, italic || italic0, str.substring(i + 1, end)));
                i = end;
            } else if (c == '*' && (italic || str.indexOf('*', i + 1) > i + 1)) {
                words(out, buf, bold || bold0, italic || italic0);
                italic = !italic;
            } else {
                buf.append(c);
            }
        }
        words(out, buf, bold || bold0, italic || italic0);
        return out;
    }

    private static void words(List<Piece> out, StringBuilder buf, boolean bold, boolean italic) {
        if (buf.isEmpty()) return;
        for (String w : buf.toString().split("(?<= )|(?= )")) if (!w.isEmpty()) out.add(new Piece(w, bold, italic, null));
        buf.setLength(0);
    }

    private int adv(Piece p) {
        if (p.icon != null) return 10;
        return p.text.isEmpty() ? 0 : s.width(p.text, 1, p.bold) + 1;
    }

    private List<Line> wrap(String str, int maxW, boolean bold, boolean italic) {
        List<Line> out = new ArrayList<>();
        for (String para : str.split("\n", -1)) {
            List<Piece> line = new ArrayList<>();
            int w = 0;
            for (Piece p : tokens(para, bold, italic)) {
                boolean space = p.icon == null && p.text.isBlank();
                int pw = adv(p);
                if (w + pw > maxW && !line.isEmpty()) {
                    out.add(line(line));
                    line = new ArrayList<>();
                    w = 0;
                    if (space) continue;
                }
                if (pw > maxW && p.icon == null) {
                    // A word longer than the line, broken by letters. Widths add up letter by
                    // letter (measuring each prefix again took seconds for a 10k-letter word).
                    StringBuilder part = new StringBuilder();
                    int partW = 0;
                    for (int i = 0; i < p.text.length(); ) {
                        int cp = p.text.codePointAt(i);
                        String ch = new String(Character.toChars(cp));
                        i += ch.length();
                        int cw = s.width(ch + " ", 1, p.bold) - s.width(" ", 1, p.bold);
                        if (partW + cw > maxW && !part.isEmpty()) {
                            line.add(new Piece(part.toString(), p.bold, p.italic, null));
                            out.add(line(line));
                            line = new ArrayList<>();
                            part.setLength(0);
                            partW = 0;
                        }
                        part.append(ch);
                        partW += cw;
                    }
                    Piece rest = new Piece(part.toString(), p.bold, p.italic, null);
                    line.add(rest);
                    w = adv(rest);
                    continue;
                }
                line.add(p);
                w += pw;
            }
            out.add(line(line));
        }
        return out;
    }

    private static Line line(List<Piece> pieces) {
        while (!pieces.isEmpty() && pieces.getLast().icon == null && pieces.getLast().text.isBlank()) pieces.removeLast();
        int chars = 0;
        for (Piece p : pieces) chars += p.icon != null ? 1 : p.text.length();
        return new Line(List.copyOf(pieces), chars);
    }

    /** Draws a line, at most chars characters of it (typewriter); runs of one style become one text. */
    private void line(Line l, int x, int y, int color, int chars) { line(l, x, y, color, chars, 1); }

    private void line(Line l, int x, int y, int color, int chars, int scale) {
        int cx = x, left = chars;
        List<Surface.Run> runs = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        boolean bold = false, italic = false;
        for (Piece p : l.pieces) {
            if (left <= 0) break;
            if (p.icon != null || p.bold != bold || p.italic != italic) {
                if (!buf.isEmpty()) runs.add(new Surface.Run(buf.toString(), color, bold, italic));
                buf.setLength(0);
                bold = p.bold;
                italic = p.italic;
            }
            if (p.icon != null) {
                if (!runs.isEmpty()) cx = s.text(runs, cx, y, scale, 0) + scale;
                runs.clear();
                s.item(p.icon, cx + scale, y, 8 * scale);
                cx += 10 * scale;
                left--;
            } else {
                String v = p.text.length() > left ? p.text.substring(0, left) : p.text;
                left -= v.length();
                buf.append(v);
            }
        }
        if (!buf.isEmpty()) runs.add(new Surface.Run(buf.toString(), color, bold, italic));
        if (!runs.isEmpty()) cx = s.text(runs, cx, y, scale, 0);
        caretX = cx;
        caretY = y;
    }

    // ── Colors ────────────────────────────────────────────────────────────

    String upper(String v) { return t.upperCase ? v.toUpperCase(Locale.ROOT) : v; }

    private int mutedOn(List<Card> owners) {
        // On a colored card (blue, gold, ...) a gray would vanish: the card's own text, a little softer.
        if (!owners.isEmpty()) {
            Card c = owners.getLast();
            if (c.fill != t.cCard && c.fill != t.cTile) return mix(c.text, c.fill, 0.3);
        }
        return dark(owners) ? t.cMutedOnDark : t.cMuted;
    }

    /** a moved toward b by f (0..1), opaque. */
    private static int mix(int a, int b, double f) {
        int r = (int) (((a >> 16) & 255) * (1 - f) + ((b >> 16) & 255) * f);
        int g = (int) (((a >> 8) & 255) * (1 - f) + ((b >> 8) & 255) * f);
        int bl = (int) ((a & 255) * (1 - f) + (b & 255) * f);
        return 0xFF000000 | r << 16 | g << 8 | bl;
    }

    int tone(String tone, List<Card> owners) {
        boolean dark = dark(owners);
        return switch (tone == null ? "" : tone) {
            case "muted" -> mutedOn(owners);
            case "success" -> dark ? t.cSuccessOnDark : t.cSuccess;
            case "warning" -> dark ? t.cWarningOnDark : t.cWarning;
            case "danger" -> dark ? t.cDangerOnDark : t.cDanger;
            case "info" -> dark ? t.cInfoOnDark : t.cInfo;
            case "gold" -> dark ? t.cGoldOnDark : t.cGoldText;
            case "heading" -> owners.isEmpty() ? t.cOnDark : dark ? owners.getLast().text : t.cHeading;
            default -> ink(owners);
        };
    }

    private static final String[] BAR_TONES = {"gold", "danger", "info", "success"};

    private int barColor(String tone, int index) {
        String v = tone != null ? tone : BAR_TONES[index % BAR_TONES.length];
        return switch (v) {
            case "danger" -> t.cDangerButton;
            case "info" -> t.cBlue;
            case "success" -> t.cGreen;
            case "muted" -> t.cMuted;
            default -> t.cPrimary;
        };
    }

    // ── Primitives ────────────────────────────────────────────────────────

    String key() { return "k" + keys++; }

    private final Map<String, Integer> seen = new java.util.HashMap<>();

    /**
     * A key named after what the element shows (its label, its field), so it stays the same when
     * other elements come or go: the hover does not jump to a neighbour while a model streams
     * content in above it.
     */
    String key(String seed) { return seed + "#" + (seen.merge(seed, 1, Integer::sum) - 1); }

    /** Label lettering: bold with an extra pixel between letters. */
    int label(String v, int x, int y, int argb) {
        return s.text(List.of(new Surface.Run(v, argb, true, false)), x, y, 1, 1);
    }

    int labelWidth(String v) { return s.width(v, 1, true) + Math.max(0, v.codePointCount(0, v.length()) - 1); }

    /** Two lines that each fit w at this scale (bold), split at the space that balances them best; null if none. */
    private List<String> split(String v, int w, int scale) {
        List<String> best = null;
        int bestW = Integer.MAX_VALUE;
        for (int i = v.indexOf(' '); i > 0; i = v.indexOf(' ', i + 1)) {
            String a = v.substring(0, i), b = v.substring(i + 1);
            int wa = s.width(a, scale, true), wb = s.width(b, scale, true);
            if (wa <= w && wb <= w && Math.max(wa, wb) < bestW) { bestW = Math.max(wa, wb); best = List.of(a, b); }
        }
        return best;
    }

    String fit(String v, int maxW, boolean bold) { return fit(v, maxW, bold, 1); }

    String fit(String v, int maxW, boolean bold, int scale) {
        if (s.width(v, scale, bold) <= maxW) return v;
        String e = "...";
        int end = v.length();
        while (end > 0 && s.width(v.substring(0, end).stripTrailing() + e, scale, bold) > maxW) end--;
        return end <= 0 ? "" : v.substring(0, end).stripTrailing() + e;
    }

    /** A box with an outline stroke and a hard shadow down-right (0 for none). */
    void card(int x, int y, int w, int h, int r, int fill, int stroke, int shadow) {
        r = Math.min(r, t.maxRadius);
        if (shadow > 0) s.rect(x + shadow, y + shadow, w, h, r, t.cShadow);
        if (stroke > 0 && Theme.translucent(fill)) {
            s.frame(x, y, w, h, r, stroke, t.cOutline);
            s.rect(x + stroke, y + stroke, w - 2 * stroke, h - 2 * stroke, Math.max(0, r - stroke), fill);
        } else if (stroke > 0) {
            s.rect(x, y, w, h, r, t.cOutline);
            s.rect(x + stroke, y + stroke, w - 2 * stroke, h - 2 * stroke, Math.max(0, r - stroke), fill);
        } else {
            s.rect(x, y, w, h, r, fill);
        }
        int b = t.bevel, ix = x + stroke, iy = y + stroke, iw = w - 2 * stroke, ih = h - 2 * stroke;
        if (b <= 0 || Theme.translucent(fill) || iw < 6 * b || ih < 6 * b || r > 4) return;
        // A raised box: light from the top left. Fields are sunken.
        boolean sunken = fill == t.cField;
        int light = Theme.over(sunken ? t.cBevelDark : t.cBevelLight, fill), dark = Theme.over(sunken ? t.cBevelLight : t.cBevelDark, fill);
        int ir = Math.max(0, r - stroke);
        s.rect(ix, iy, iw, ih, ir, dark);
        s.rect(ix, iy, iw - b, ih - b, ir, light);
        s.rect(ix + b, iy + b, iw - 2 * b, ih - 2 * b, ir, fill);
    }

    /** A pill-shaped meter: stroke, light trough, colored fill with a highlight line. */
    private void pill(int x, int y, int w, int h, double ratio, int color) {
        card(x, y, w, h, h / 2, t.cField, 2, 2);
        int inner = w - 4, fw = (int) Math.round(ratio * inner);
        if (fw <= 0) return;
        int r = Math.min((h - 4) / 2, t.maxRadius);
        int len = Math.max(fw, 2 * r);
        s.rect(x + 2, y + 2, len, h - 4, r, color);
        s.rect(x + 2 + r, y + 3, Math.max(0, len - 2 * r), 1, 0, Theme.lighter(color, 50));
    }
}
