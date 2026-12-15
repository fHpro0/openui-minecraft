package dev.oui.paper;

import dev.oui.lang.Library;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Minecraft component library: one LibrarySpec (prompt.md, section 2) built from a small DSL,
 * so the JSON schema and the printed signatures never disagree.
 */
public final class McLibrary {

    private McLibrary() {}

    record T(Object schema, String sig) {}

    record P(String name, T type, boolean required, boolean binding) {}

    record C(String name, String description, List<P> props) {}

    record A(String name, String description, List<P> params) {}

    static final T STR = new T(Map.of("type", "string"), "string");
    static final T NUM = new T(Map.of("type", "number"), "number");
    static final T BOOL = new T(Map.of("type", "boolean"), "boolean");
    static final T ANY = new T(Map.of(), "any");
    static final T OBJ = new T(Map.of("type", "object"), "{}");
    static final T ACTION = new T(Map.of("$ref", "#/$defs/ActionExpression"), "ActionExpression");

    static T arr(T item) {
        return new T(Map.of("type", "array", "items", item.schema), (item.sig.contains("|") ? "(" + item.sig + ")" : item.sig) + "[]");
    }

    static T ref(String name) { return new T(Map.of("$ref", "#/$defs/" + name), name); }

    static T enm(String... values) {
        return new T(Map.of("type", "string", "enum", List.of(values)), "\"" + String.join("\" | \"", values) + "\"");
    }

    static P req(String name, T t) { return new P(name, t, true, false); }
    static P opt(String name, T t) { return new P(name, t, false, false); }
    static P bind(String name, T t) { return new P(name, t, false, true); }

    static final T TONE = enm("body", "heading", "muted", "success", "warning", "danger", "info", "gold");

    static final List<C> COMPONENTS = List.of(
        new C("Screen", "The root: a wall of maps hung in front of the player (640x384 pixels, two columns, pages turned with arrows). Cards and loose content flow down the left column, then the right; top-level Buttons form the bottom bar. Wide tables span both columns. style: page (default), modal (a compact window), bubble (no window: for NPC talk, a Dialog becomes a speech bubble beside the NPC), tag (no window: Nameplates float over an NPC's head, bottom up), hud (a compact panel that stays on the player's screen, like a scoreboard; /oui hud or a Toast). options (all optional): {anchor: where a hud sits (right, left, top, bottom, top-right, bottom-right, ...), duration: seconds until a hud goes away (a toast), width, height: wall size in maps (1-8, 1-6), zoom: board pixels per block (1-2, default: the biggest that fits one page), scale: blocks per map of an NPC wall (0.3-1.5), distance: how far from the player an NPC wall floats (blocks), closeDistance: how far the player may walk from the NPC before it closes, theme: the look of this one wall, by name (burn: comic stickers on ember, cyberpunk: neon on dark glass, vanilla: gray Minecraft menu panels, medieval: parchment on oak, blueprint: glass with a grid; default: the server's theme)}.",
            List.of(req("title", STR), req("children", arr(ANY)), opt("style", enm("page", "modal", "bubble", "tag", "hud")), opt("options", OBJ))),
        new C("Card", "A titled paper card. tone colors the card (gold, danger, info, muted); nest Cards for sub-sections",
            List.of(req("title", STR), req("children", arr(ANY)), opt("tone", TONE))),
        new C("Stack", "Groups children without a title",
            List.of(req("children", arr(ANY)))),
        new C("Text", "A paragraph. Supports **bold**, *italic* and inline item icons like :diamond: or :heart:. Use tone for emphasis",
            List.of(req("text", STR), opt("tone", TONE))),
        new C("Step", "One step of a walkthrough or tutorial: progress dots (step of total), a big item icon and title, the text in big letters, and what to try now (task) on a strip in the tone's color, then its choices (Back, Next: Buttons that @Set($step, ...)) in a row of big buttons. Spans the wall",
            List.of(req("title", STR), req("text", STR), opt("icon", STR), opt("step", NUM), opt("total", NUM), opt("task", STR), opt("tone", TONE), opt("choices", arr(ref("Button"))))),
        new C("Item", "A Minecraft item shown with its real icon, e.g. \"diamond_sword\", \"oak_log\", \"golden_apple\". count 1-99",
            List.of(req("item", STR), req("label", STR), opt("description", STR), opt("count", NUM))),
        new C("Stat", "A key figure: icon (item id) + label + big value",
            List.of(req("label", STR), req("value", ANY), opt("icon", STR), opt("tone", TONE))),
        new C("Progress", "A progress bar. value out of max (default 100)",
            List.of(req("label", STR), req("value", NUM), opt("max", NUM), opt("tone", TONE))),
        new C("BarChart", "Horizontal bar chart, bars scaled to the largest value",
            List.of(req("bars", arr(ref("Bar"))), opt("unit", STR))),
        new C("Bar", "One bar of a BarChart",
            List.of(req("label", STR), req("value", NUM), opt("tone", TONE))),
        new C("List", "A bulleted (or numbered) list of strings",
            List.of(req("items", arr(ANY)), opt("ordered", BOOL))),
        new C("Table", "A table given as columns. Keep it under 5 columns and 12 rows",
            List.of(req("columns", arr(ref("Col"))))),
        new C("Col", "A table column: header label and cell values top to bottom",
            List.of(req("label", STR), req("data", arr(ANY)))),
        new C("Divider", "A horizontal rule", List.of()),
        new C("Link", "Clickable text that opens a URL",
            List.of(req("text", STR), req("url", STR))),
        new C("Head", "A player's face (skin) next to their name",
            List.of(req("player", STR), opt("label", STR))),
        new C("Form", "Groups inputs: the form's field values travel with its buttons' actions",
            List.of(req("name", STR), req("children", arr(ANY)))),
        new C("Input", "A text field; the player clicks it and types the value in chat. rules: {required, email, url, numeric, minLength, maxLength, min, max, pattern}",
            List.of(req("name", STR), req("label", STR), bind("value", STR), opt("rules", OBJ), opt("multiline", BOOL), opt("placeholder", STR))),
        new C("Checkbox", "An on/off toggle",
            List.of(req("name", STR), req("label", STR), bind("value", BOOL))),
        new C("Slider", "A number slider from min to max",
            List.of(req("name", STR), req("label", STR), req("min", NUM), req("max", NUM), opt("step", NUM), bind("value", NUM))),
        new C("Select", "Pick one of several options, shown as chips",
            List.of(req("name", STR), req("label", STR), req("options", arr(ref("Option"))), bind("value", STR))),
        new C("Option", "One choice of a Select",
            List.of(req("value", STR), req("label", STR), opt("icon", STR))),
        new C("Button", "A button (top-level ones form the bottom bar). No action = sends its label to the assistant",
            List.of(req("label", STR), opt("action", ACTION), opt("variant", enm("primary", "secondary", "danger")), opt("tooltip", STR), opt("icon", STR))),
        new C("Dialog", "An NPC talking, like an RPG dialog box: their skin portrait and name, a speech bubble that types itself out, then numbered answers (Buttons). Spans the whole wall; in Screen(..., \"bubble\") it is a speech bubble beside the NPC (no portrait). face: the player name whose skin to show (default: speaker)",
            List.of(req("speaker", STR), req("text", STR), opt("choices", arr(ref("Button"))), opt("face", STR))),
        new C("Grid", "Big tiles in rows (a shop, an inventory, places to go): columns default to as many as fit, up to 4. At the top level it spans the whole wall; on a bubble screen the tiles float over the speech bubble. Click a tile to act, e.g. open a detail view with @Set",
            List.of(req("children", arr(ref("Tile"))), opt("columns", NUM))),
        new C("Tile", "One tile of a Grid: an item icon, a label and a caption (e.g. a price). action like a Button's; variant primary (highlighted), secondary, danger",
            List.of(req("label", STR), opt("icon", STR), opt("caption", STR), opt("action", ACTION), opt("variant", enm("primary", "secondary", "danger")), opt("tooltip", STR))),
        new C("Nameplate", "A name tag, as an NPC wears over its head (Screen style tag): the name on a sticker with an item icon, a rank chip (e.g. \"Lv 3\", \"Elder\") and the role below. badge: a marker above it, \"!\" (has a quest for you), \"?\" (waits for you: a reward) or any short text; tone colors the plate",
            List.of(req("name", STR), opt("role", STR), opt("rank", STR), opt("badge", STR), opt("icon", STR), opt("tone", TONE)))
    );

    static final List<A> ACTIONS = List.of(
        new A("RunCommand", "Run a slash command as the player (with the player's own permissions), e.g. \"spawn\"",
            List.of(req("command", STR))),
        new A("Close", "Close the screen", List.of()),
        new A("Open", "Show another screen file (plugins/OpenUI/screens/<name>.oui) in place of this one, e.g. @Open(\"oui-settings\")",
            List.of(req("screen", STR))),
        new A("Sound", "Play a sound to the player, e.g. \"entity.experience_orb.pickup\"",
            List.of(req("sound", STR))),
        new A("Toast", "Pop up a short message at the bottom right of the player's screen for a few seconds, e.g. @Toast(\"Saved\", \"Your settings are saved\", \"writable_book\")",
            List.of(req("title", STR), opt("text", STR), opt("icon", STR)))
    );

    /** Tool descriptors for Query/Mutation: name → description. */
    static final Map<String, String> TOOLS = new LinkedHashMap<>();
    static {
        TOOLS.put("players", "Query. {} → {count, max, players: [{name, health, level, world, ping, gamemode}]}");
        TOOLS.put("server", "Query. {} → {version, tps, online, max, motd, uptimeMinutes}");
        TOOLS.put("world", "Query. {} → {name, time, day, isDay, weather, difficulty, players}");
        TOOLS.put("me", "Query. {} → {name, health, food, level, xp, gamemode, world, x, y, z, biome}");
        TOOLS.put("inventory", "Query. {} → {items: [{item, count}]} for the viewing player");
        TOOLS.put("npc", "Query. {} → {name, role, rank, icon, skin, screen} of the NPC this wall belongs to (empty elsewhere)");
        TOOLS.put("setTime", "Mutation (admin). {time: \"day\" | \"noon\" | \"night\" | \"midnight\" | number}");
        TOOLS.put("setWeather", "Mutation (admin). {weather: \"clear\" | \"rain\" | \"thunder\"}");
        TOOLS.put("give", "Mutation (admin). {item: string, count?: number} gives the viewing player an item");
        TOOLS.put("teleport", "Mutation (needs permission openui.teleport). {player: string} teleports the viewer to another player");
    }

    public static Map<String, Object> spec() { return spec(List.of()); }

    /** The built-in components plus extra ones (custom components replace built-ins of the same name). */
    static List<C> all(List<C> extra) {
        Map<String, C> out = new LinkedHashMap<>();
        for (C c : COMPONENTS) out.put(c.name, c);
        for (C c : extra) out.put(c.name, c);
        return new ArrayList<>(out.values());
    }

    static Map<String, Object> spec(List<C> extra) {
        Map<String, Object> properties = new LinkedHashMap<>();
        Map<String, Object> defs = new LinkedHashMap<>();
        Map<String, Object> components = new LinkedHashMap<>();
        for (C c : all(extra)) {
            properties.put(c.name, Map.of("$ref", "#/$defs/" + c.name));
            Map<String, Object> def = objectSchema(c.props);
            def.put("description", c.description);
            defs.put(c.name, def);
            components.put(c.name, Map.of("signature", signature(c.name, c.props), "description", c.description));
        }
        defs.put("ActionExpression", Map.of("anyOf", List.of(
            Map.of("type", "object", "properties", Map.of("type", Map.of("const", "open_url"), "url", Map.of("type", "string")), "required", List.of("type", "url")),
            Map.of("type", "object", "properties", Map.of("type", Map.of("const", "continue_conversation"), "context", Map.of("type", "string")), "required", List.of("type")),
            Map.of("type", "object", "properties", Map.of("type", Map.of("type", "string"), "params", Map.of("type", "object")), "required", List.of("type")))));
        Map<String, Object> actionSchemas = new LinkedHashMap<>();
        Map<String, Object> actions = new LinkedHashMap<>();
        for (A a : ACTIONS) {
            actionSchemas.put(a.name, Map.of("description", a.description, "params", objectSchema(a.params)));
            actions.put(a.name, Map.of("signature", signature(a.name, a.params), "description", a.description));
        }
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("properties", properties);
        schema.put("$defs", defs);
        schema.put("actions", actionSchemas);
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("id", "minecraft");
        spec.put("version", "1.0.0");
        spec.put("root", "Screen");
        spec.put("schema", schema);
        spec.put("components", components);
        spec.put("actions", actions);
        return spec;
    }

    public static Library library() { return new Library(spec()); }

    static Library library(List<C> extra) { return new Library(spec(extra)); }

    private static Map<String, Object> objectSchema(List<P> props) {
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        for (P p : props) {
            properties.put(p.name, p.type.schema);
            if (p.required) required.add(p.name);
        }
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("type", "object");
        def.put("properties", properties);
        if (!required.isEmpty()) def.put("required", required);
        return def;
    }

    private static String signature(String name, List<P> props) {
        StringBuilder sb = new StringBuilder(name).append('(');
        for (int i = 0; i < props.size(); i++) {
            P p = props.get(i);
            if (i > 0) sb.append(", ");
            sb.append(p.name).append(p.required ? "" : "?").append(": ");
            sb.append(p.binding ? "$binding<" + p.type.sig + ">" : p.type.sig);
        }
        return sb.append(')').toString();
    }

    /** The system prompt (prompt.md, section 4): syntax, components, built-ins, tools, streaming guidance. */
    public static String systemPrompt() { return systemPrompt(List.of()); }

    static String systemPrompt(List<C> extra) { return systemPrompt(extra, Map.of()); }

    /**
     * extraTools: tools other plugins registered (name → description; "" if they gave none), so
     * the model learns them too. The built-in oui_ tools of the settings screens stay out.
     */
    static String systemPrompt(List<C> extra, Map<String, String> extraTools) {
        Map<String, String> tools = new LinkedHashMap<>(TOOLS);
        for (var e : extraTools.entrySet()) {
            if (!e.getKey().startsWith("oui_")) tools.putIfAbsent(e.getKey(), e.getValue() == null || e.getValue().isBlank() ? "Registered by a plugin (Query or Mutation)" : e.getValue());
        }
        StringBuilder sb = new StringBuilder();
        sb.append("""
            You build user interfaces for players inside Minecraft. Answer ONLY with an OpenUI Lang program, no prose, no code fences.
            The UI is drawn on a wall floating in the world: two columns of cards, read and used by looking and clicking. Players type text in chat after clicking an Input.
            Give Stats, Items and Buttons fitting Minecraft item icons ("diamond_sword", "emerald", "ender_pearl"...), keep labels short, and group content in Cards.

            ## Syntax
            - One statement per line: `name = Expression`. The first statement is `root = Screen(...)`.
            - Components are called with positional arguments in signature order: `Text("Hello", "heading")`. Leave out optional arguments from the end; write null to skip one in the middle.
            - Values: strings "..." , numbers, true/false/null, arrays [a, b], objects {key: value}.
            - Reference other statements by name and define them afterwards (hoisting): `root = Screen("Shop", [intro, buy])`.
            - Operators: + - * / % == != > < >= <= && || ! and ternary `cond ? a : b`. Member access `a.b`, index `a[0]`, pluck `rows.name`.
            - Use only the components below; any other name is dropped and shows nothing. Text is plain apart from **bold**, *italic* and :item_id: icons (no § codes, HTML or other markup).

            ## Components
            """);
        for (C c : all(extra)) sb.append(signature(c.name, c.props)).append(" — ").append(c.description).append('\n');
        sb.append("""

            ## State and actions
            - `$name = default` declares state. Pass `$name` to a `$binding<...>` prop for two-way binding; elsewhere `$name` reads the value.
            - Actions go in a Button's action slot: @ToAssistant("message", context?) sends the message (and the form values) back to you; @OpenUrl(url); @Set($var, value); @Reset($var, ...); @Run(queryOrMutation).
            - Several actions: Action([@Set($n, 1), @ToAssistant("Next")]).
            - A click that reaches you arrives as the next user message ("User clicked: ..." with the form values and state). Answer it with a complete new program: it replaces the whole screen. Use @Set and state for steps the screen can handle by itself (tabs, quiz questions, detail views), and @ToAssistant when you need to answer.
            - Minecraft actions:
            """);
        for (A a : ACTIONS) sb.append("  - @").append(signature(a.name, a.params)).append(" — ").append(a.description).append('\n');
        sb.append("""
            - Built-in functions: @Count(list) @Sum @Avg @Min @Max @First @Last @Sort(list, field?, "asc"|"desc") @Filter(list, field, op, value) @Round(n, digits?) @Abs @Floor @Ceil @Each(list, "item", template).

            ## Live server data
            `name = Query("tool", {args}, {defaults})` reads live data (a fourth argument refreshes it every n seconds: `Query("server", {}, {tps: 20}, 5)`); `name = Mutation("tool", {args})` changes the world and runs only via @Run(name). Tools:
            """);
        for (var e : tools.entrySet()) sb.append("- ").append(e.getKey()).append(": ").append(e.getValue()).append('\n');
        sb.append("""

            ## Streaming
            The UI renders while you write. Write root first, then the statements top to bottom in reading order, so the screen fills in naturally.

            ## Example
            root = Screen("Server status", [status, players, Divider(), form])
            status = Card("Overview", [Stat("Online", srv.online + "/" + srv.max, "player_head", "success"), Progress("TPS", srv.tps, 20, "success")])
            srv = Query("server", {}, {online: 0, max: 0, tps: 20})
            players = Table([Col("Player", list.players.name), Col("Level", list.players.level)])
            list = Query("players", {}, {players: []})
            form = Form("feedback", [Input("msg", "Your feedback", null, {required: true}), Button("Send", @ToAssistant("Feedback sent"), "primary")])
            """);
        return sb.toString();
    }
}
