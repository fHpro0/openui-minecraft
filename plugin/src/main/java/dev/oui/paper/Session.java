package dev.oui.paper;

import dev.oui.lang.Element;
import dev.oui.lang.Evaluator;
import dev.oui.lang.Js;
import dev.oui.lang.OuiError;
import dev.oui.lang.ParseResult;
import dev.oui.lang.Parser;
import dev.oui.lang.Rules;
import dev.oui.lang.Runtime;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * One OpenUI program running for one player on one map wall: parser stream, runtime, form
 * validation and the host events its actions raise. The wall decides how it looks; the session
 * decides what it means.
 */
final class Session {

    final OpenUIPlugin plugin;
    final Player player;
    final String source;
    final Wall screen;
    final Parser.Stream stream;
    final Runtime runtime;
    private final Map<String, String> fieldErrors = new HashMap<>();
    private final List<Map<String, Object>> pendingEvents = new ArrayList<>();
    private boolean streaming;
    private boolean busy;
    /** Volatile: the assistant's stream thread reads it to stop early. */
    private volatile boolean disposed;
    private long lastShow;
    private boolean showQueued;
    /**
     * Called for continue_conversation events (the assistant turn). null: the assistant takes them
     * if the screen asks for it (Screen option assistant: true), else they show in chat.
     */
    Consumer<Map<String, Object>> onAssistant;
    /** The screen a Back button in the header returns to (an answer goes back to the screen it was asked from), or null. */
    String back;
    /** The last tree shown, for the root Screen's options. */
    private Element tree;

    Session(OpenUIPlugin plugin, Player player, String source, Wall screen) {
        this.plugin = plugin;
        this.player = player;
        this.source = source;
        this.screen = screen;
        this.stream = new Parser(plugin.library()).stream();
        this.runtime = new Runtime(plugin.library(), new ServerTools(plugin, player, () -> screen == null ? null : screen.subject()), new Runtime.Host() {
            @Override public void onEvent(Map<String, Object> event) { pendingEvents.add(event); if (!busy) drainEvents(); }
            @Override public void onChange() { if (!busy) requestShow(false); }
            @Override public void onError(OuiError e) { plugin.getLogger().warning("[" + source + "] " + e.code() + ": " + e.message()); }
            @Override public Runnable schedule(Runnable task, long millis) { return plugin.after(player, task, Math.max(1, millis / 50)); }
        }, task -> plugin.run(player, task));
    }

    // ── Program input ─────────────────────────────────────────────────────

    /** Runs every Query again (the data behind the screen changed). */
    void refetchAll() {
        var r = runtime.result();
        if (r != null) for (var q : r.queries()) runtime.refetch(q.statementId());
    }

    /** Runtime errors already in the log (see show). */
    private final java.util.Set<String> logged = new java.util.HashSet<>();

    /** Replace the whole program (file open or hot reload). State the user produced is kept. */
    void setProgram(String text) {
        streaming = false;
        logged.clear();
        ParseResult r = stream.set(text, true);
        runtime.load(r);
        logErrors(r);
        // A file is complete: what a stream would still be waiting for is a mistake here.
        if (r.incomplete()) plugin.getLogger().warning("[" + source + "] the program does not parse to its end (a syntax error?): the rest is not shown");
        if (!r.unresolved().isEmpty()) plugin.getLogger().warning("[" + source + "] undefined (or cyclic) references, drawn as nothing: " + r.unresolved());
        requestShow(true);
    }

    void beginStream() {
        streaming = true;
        logged.clear();
        stream.reset();
        requestShow(true);
    }

    void push(String chunk) {
        runtime.load(stream.push(chunk));
        requestShow(false);
    }

    void endStream() {
        streaming = false;
        ParseResult r = stream.end();
        runtime.load(r);
        logErrors(r);
        String said = stream.text();
        OuiError fatal = r.root() == null && r.rootExpression() == null ? r.errors().stream().filter(OuiError::fatal).findFirst().orElse(null) : null;
        if (fatal != null || r.root() == null && r.rootExpression() == null && said.isBlank()) {
            // Prose, a refusal, a broken program or nothing at all: say so on the wall rather than leave it blank.
            String why = fatal == null ? "empty" : fatal.code() + ": " + fatal.message();
            plugin.getLogger().warning("[" + source + "] the stream for " + player.getName() + " ended without a screen: " + why);
            setProgram(notice("No screen in this answer", fatal == null ? "The answer was empty. Try again."
                : fatal.code().equals("parse-failed") ? "The answer was text, not an OpenUI program. Try again, or ask in other words."
                : fatal.message(), said.isBlank() ? null : said));
            return;
        }
        requestShow(true);
    }

    private void logErrors(ParseResult r) {
        for (OuiError e : r.errors()) plugin.getLogger().info("[" + source + "] " + e.code() + " @" + e.statementId() + ": " + e.message());
    }

    /** A small screen with a message (and, muted, what was said instead: the first lines), for errors. */
    static String notice(String title, String message, String said) {
        return "root = Screen(" + quote(title) + ", [Card(\"Something went wrong\", [Text(" + quote(message) + ", \"danger\")], \"danger\")"
            + (said == null ? "" : ", Card(\"The answer began with\", [Text(" + quote(said.length() > 280 ? said.substring(0, 280) + "…" : said) + ", \"muted\")], \"muted\")")
            + "])";
    }

    /** A string literal of plain text: no markup or color codes from a model or an exception reach the wall. */
    static String quote(String s) {
        String plain = String.valueOf(s).replaceAll("[§*`\\p{Cntrl}]", " ").replaceAll(":(?=\\w+:)", ": ").replaceAll("\\s+", " ").strip();
        return "\"" + plain.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    // ── Showing ───────────────────────────────────────────────────────────

    /** Throttled to one re-render per 2 ticks while streaming (the wall types the text in anyway). */
    void requestShow(boolean force) {
        if (disposed) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastShow < 100) {
            if (!showQueued) {
                showQueued = true;
                plugin.after(player, () -> { showQueued = false; show(); }, 2);
            }
            return;
        }
        show();
    }

    void show() {
        if (disposed || !player.isOnline()) return;
        lastShow = System.currentTimeMillis();
        List<OuiError> errors = new ArrayList<>();
        tree = runtime.render(errors);
        // Runtime errors (a bad value, a cycle): each once in the log, not every render; none mid-stream.
        if (!streaming) for (OuiError e : errors) if (logged.size() < 50 && logged.add(e.code() + "@" + e.statementId() + ":" + e.message()))
            plugin.getLogger().info("[" + source + "] " + e.code() + " @" + e.statementId() + ": " + e.message());
        screen.render(this, tree, streaming);
    }

    // ── Fields ────────────────────────────────────────────────────────────

    Object fieldValue(String form, String name) {
        return "$".equals(form) ? runtime.get(name) : runtime.field(form, name);
    }

    Map<String, String> fieldErrors() { return fieldErrors; }

    void writeField(Ui.Field f, Object value) {
        fieldErrors.remove(f.id());
        if (f.binding() != null) runtime.write(f.binding(), value);
        else runtime.setField(f.form(), f.name(), componentType(f.kind()), value);
        show();
    }

    /** A value typed into a text field: stored, then checked against the field's rules right away. */
    void input(Ui.Field f, String text) {
        writeField(f, text);
        String err = f.rules().isEmpty() ? null : Rules.check(text, f.rules());
        if (err != null) {
            fieldErrors.put(f.id(), err);
            show();
        }
    }

    private static String componentType(String kind) {
        return switch (kind) {
            case "Checkbox" -> "checkbox";
            case "Slider" -> "slider";
            case "Select" -> "select";
            default -> "input";
        };
    }

    /** A link clicked on a wall: maps cannot open URLs, so it goes to chat as a clickable line. */
    void openUrl(String url) {
        // Programs may be written by a model: only web links, and no § codes in what chat shows.
        if (url == null || !url.matches("(?i)https?://[^\\s§]+")) return;
        player.sendMessage(Component.text("↗ " + url, NamedTextColor.AQUA, TextDecoration.UNDERLINED).clickEvent(ClickEvent.openUrl(url)));
    }

    // ── Actions ───────────────────────────────────────────────────────────

    /** Validate the button's form, then run its action plan; a button without one asks the assistant. */
    void perform(Object action, String form, String label, List<Ui.Field> fields) {
        busy = true;
        if (action == null) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("type", "continue_conversation");
            s.put("message", label);
            action = Evaluator.plan(new ArrayList<>(List.of(s)));
        }
        if (needsValidation(action) && !validate(form, fields)) {
            busy = false;
            player.playSound(Sound.sound(Key.key("block.note_block.bass"), Sound.Source.MASTER, 0.6f, 0.7f));
            show();
            return;
        }
        java.util.concurrent.CompletableFuture<Void> run;
        try {
            run = runtime.run(action, form);
        } catch (RuntimeException e) {
            run = java.util.concurrent.CompletableFuture.failedFuture(e); // else busy stays set and the wall stops updating
        }
        run.whenComplete((v, err) -> plugin.run(player, () -> {
            busy = false;
            if (err != null) plugin.getLogger().warning("action failed: " + err);
            drainEvents();
        }));
    }

    private static boolean needsValidation(Object action) {
        if (!Evaluator.isPlan(action)) return false;
        for (var s : Evaluator.steps(action)) {
            String t = String.valueOf(s.get("type"));
            // (A Close in a form is a Cancel: it must work with fields still empty.)
            if (t.equals("continue_conversation") || t.equals("run") || t.equals("custom_action") && !"Close".equals(s.get("name"))) return true;
        }
        return false;
    }

    private boolean validate(String form, List<Ui.Field> fields) {
        fieldErrors.clear();
        for (Ui.Field f : fields) {
            if (f.rules().isEmpty() || !java.util.Objects.equals(f.form(), form)) continue;
            Object value = f.binding() != null ? runtime.get(f.binding().target()) : runtime.field(f.form(), f.name());
            if (value == null) value = f.initial(); // an untouched field holds the value it shows (its default)
            String err = Rules.check(value, f.rules());
            if (err != null) fieldErrors.put(f.id(), err);
        }
        return fieldErrors.isEmpty();
    }

    /** Deliver host events after the action plan finished, then show the result. */
    private void drainEvents() {
        boolean handedOff = false, close = false;
        for (Map<String, Object> ev : new ArrayList<>(pendingEvents)) {
            String type = String.valueOf(ev.get("type"));
            Map<?, ?> params = ev.get("params") instanceof Map<?, ?> m ? m : Map.of();
            // An action that finished after its wall closed or moved on: nothing may act on the wall any more.
            if (disposed && (type.equals("continue_conversation") || type.equals("Close") || type.equals("Open"))) continue;
            switch (type) {
                case "continue_conversation" -> {
                    plugin.getLogger().info("[" + source + "] " + player.getName() + " → " + ev.get("humanFriendlyMessage") + " " + ev.get("formState"));
                    Consumer<Map<String, Object>> to = onAssistant != null ? onAssistant : asksAssistant() ? e -> plugin.toAssistant(player, e, screen) : null;
                    if (to != null) { to.accept(ev); handedOff = disposed; } // not taken over (no assistant): keep showing
                    else player.sendMessage(Component.text("» ", NamedTextColor.GOLD).append(Component.text(DisplayBackend.plain(Js.toStr(ev.get("humanFriendlyMessage"))), NamedTextColor.WHITE)));
                }
                case "open_url" -> openUrl(Js.toStr(params.get("url")));
                case "RunCommand" -> {
                    String cmd = Js.toStr(params.get("command"));
                    if (cmd.startsWith("/")) cmd = cmd.substring(1);
                    // On a board or an NPC's wall, opening a screen navigates that wall (for this
                    // player only) instead of hanging a second, personal one. Shortcuts (/menu) are
                    // no registered commands (performCommand skips the event that opens them): opened here.
                    String next = plugin.screenOf(cmd);
                    if (next != null && (screen.board != null ? plugin.openOn(screen, next) : plugin.openScreen(player, next, false, 0))) handedOff = true;
                    else player.performCommand(cmd);
                }
                case "Sound" -> {
                    try {
                        player.playSound(Sound.sound(Key.key(Js.toStr(params.get("sound"))), Sound.Source.MASTER, 1f, 1f));
                    } catch (RuntimeException ignored) {}
                }
                case "Close" -> close = true;
                case "Open" -> {
                    // On a board or an NPC's wall it navigates that wall; else the personal one.
                    String next = Js.toStr(params.get("screen"));
                    if (screen.board != null ? plugin.openOn(screen, next) : plugin.openScreen(player, next, false, 0, true)) handedOff = true;
                    else plugin.getLogger().warning("[" + source + "] Open: no screen " + next + ".oui");
                }
                case "Toast" -> plugin.toast(player, Js.toStr(params.get("title")), params.get("text") == null ? "" : Js.toStr(params.get("text")), params.get("icon") == null ? null : Js.toStr(params.get("icon")));
                default -> plugin.getLogger().info("[" + source + "] custom action " + type + " " + params);
            }
        }
        pendingEvents.clear();
        if (close) { screen.closeRequested(); return; }
        if (!handedOff) show();
    }

    /** Screen option assistant: true: the screen's buttons ask the assistant (a prompt screen like the terminal). */
    private boolean asksAssistant() {
        return tree != null && "Screen".equals(tree.typeName) && tree.props.get("options") instanceof Map<?, ?> o && Js.truthy(o.get("assistant"));
    }

    boolean disposed() { return disposed; }

    void dispose() {
        disposed = true;
        runtime.dispose();
    }
}
