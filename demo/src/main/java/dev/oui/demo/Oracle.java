package dev.oui.demo;

import com.google.gson.JsonParser;
import dev.oui.paper.Model;
import dev.oui.paper.OpenUIPlugin;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Orin the Oracle: generative UI in the world. His screen (oracle.oui) takes a prompt or one of
 * six ideas and the assistant streams the answer onto his wall. With a model (an Anthropic key,
 * or one another plugin set) that is a live answer. Without one the Oracle registers a scripted
 * {@link Model} that replays hand-written programs (resources oracle/*.oui), streamed like a
 * model's tokens, so the demo shows streaming and follow-up turns with no key at all. Replayed
 * answers say so in their title.
 */
final class Oracle {

    static final List<String> SCREENS = List.of("oracle");

    /**
     * The written answers, first match wins: follow-ups (clicks on an earlier answer) before the
     * ideas. fill: statements set from the click's values (statement → field or context key).
     */
    private record Answer(String file, Pattern when, Map<String, String> fill) {
        Answer(String file, String when) { this(file, Pattern.compile(when), Map.of()); }
    }

    private static final List<Answer> ANSWERS = List.of(
        new Answer("rules-welcome", "i accept the server rules"),
        new Answer("quiz-result", Pattern.compile("quiz finished"), Map.of("score", "score")),
        new Answer("contest-done", Pattern.compile("sign me up"), Map.of("team", "name", "theme", "theme", "size", "team", "plot", "plot")),
        new Answer("me-next", "what should i do next"),
        new Answer("dashboard-help", "who needs help"),
        new Answer("dashboard", "dashboard|who is online|\\bonline\\b|\\btps\\b|\\blag|server status|\\bping\\b|\\bhealth\\b"),
        new Answer("rules", "\\brules?\\b|code of conduct"),
        new Answer("quiz", "quiz|trivia|question|\\bmobs?\\b"),
        new Answer("shop", "\\bshop|trad(e|ing)|market|\\bbuy|\\bsell|store|diamond|emerald|\\bcoins?\\b"),
        new Answer("me", "island|my stats|about me|profile|\\bquests?\\b|upgrade|progress|skyblock"),
        new Answer("contest", "contest|\\bevent|sign.?up|tournament|competition|register"));

    private final DemoPlugin plugin;
    private final OpenUIPlugin oui;
    private final Map<String, String> programs = new LinkedHashMap<>();
    private Replay replay;

    Oracle(DemoPlugin plugin, OpenUIPlugin oui) {
        this.plugin = plugin;
        this.oui = oui;
    }

    void enable() {
        oui.registerTool("oracle_mode", "Query. {} → {live: boolean, model: string} whether the Oracle answers with a live model or replays written answers",
            (p, a) -> Map.of("live", replay == null && oui.hasModel(), "model", String.valueOf(oui.modelName())));
        if (oui.hasModel()) {
            plugin.getLogger().info("The Oracle answers live with " + oui.modelName());
            return;
        }
        for (Answer a : ANSWERS) load(a.file());
        load("replay");
        replay = new Replay();
        oui.setModel(replay);
        plugin.getLogger().info("The Oracle replays written answers (no model: set anthropic-api-key in plugins/OpenUI/config.yml for live ones)");
    }

    void disable() {
        if (replay != null) oui.setModel(null);
        replay = null;
    }

    private void load(String name) {
        try (InputStream in = plugin.getResource("oracle/" + name + ".oui")) {
            if (in != null) programs.put(name, new String(in.readAllBytes(), StandardCharsets.UTF_8));
            else plugin.getLogger().warning("missing oracle/" + name + ".oui");
        } catch (IOException e) {
            plugin.getLogger().warning("could not read oracle/" + name + ".oui: " + e);
        }
    }

    // ── Replay ────────────────────────────────────────────────────────────

    /** Prefix of the click turns the assistant writes; the rest is JSON: [message, form values, context?]. */
    private static final String VALUES = "\ncontext and form values = ";

    /** The written answer for the player's last turn, with the values of their click filled in. */
    String answer(String turn) {
        int cut = turn.indexOf(VALUES);
        String message = cut < 0 ? turn : turn.substring(0, cut);
        Object values = null;
        if (cut >= 0) {
            try {
                values = plain(JsonParser.parseString(turn.substring(cut + VALUES.length())));
            } catch (RuntimeException ignored) {}
        }
        // What the player wrote or picked: the message and the typed values, not the JSON around them.
        StringBuilder said = new StringBuilder(message);
        for (Object v : leaves(values)) if (v instanceof String s) said.append(' ').append(s);
        String text = said.toString().toLowerCase(Locale.ROOT);
        for (Answer a : ANSWERS) {
            if (!a.when().matcher(text).find() || !programs.containsKey(a.file())) continue;
            String program = programs.get(a.file());
            for (var f : a.fill().entrySet()) {
                Object v = find(values, f.getValue());
                if (v != null) program = Pattern.compile("(?m)^" + f.getKey() + " = .*$").matcher(program).replaceFirst(Matcher.quoteReplacement(f.getKey() + " = " + literal(v)));
            }
            return program;
        }
        return programs.getOrDefault("replay", "root = Screen(\"The Oracle\", [Text(\"Replay mode: no written answer.\")])");
    }

    /** A scripted model: picks a written answer and streams it in token-sized chunks, as a model would. */
    private final class Replay implements Model {
        @Override public String name() { return "replay"; }

        @Override
        public void respond(Player player, List<Turn> conversation, String systemPrompt, Reply reply) {
            String program = answer(conversation.getLast().text());
            List<String> tokens = new ArrayList<>();
            Matcher m = TOKEN.matcher(program);
            while (m.find()) tokens.add(m.group());
            int[] next = {0};
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            // A moment to "think", then a few tokens a tick, with the odd pause.
            player.getScheduler().runAtFixedRate(plugin, task -> {
                if (reply.cancelled()) { task.cancel(); return; }
                if (ThreadLocalRandom.current().nextInt(8) == 0) return;
                StringBuilder chunk = new StringBuilder();
                for (int n = ThreadLocalRandom.current().nextInt(2, 6); n > 0 && next[0] < tokens.size(); n--) chunk.append(tokens.get(next[0]++));
                if (!chunk.isEmpty()) reply.push(chunk.toString());
                if (next[0] >= tokens.size()) { reply.end(); task.cancel(); }
            }, null, rnd.nextInt(12, 24), 1);
        }
    }

    /** Roughly a model's tokens: a word piece of up to 5 letters, or a symbol, with the space before it. */
    private static final Pattern TOKEN = Pattern.compile("\\s*(\\w{1,5}|[^\\w\\s])|\\s+$");

    // ── Click values ──────────────────────────────────────────────────────

    private static Object plain(com.google.gson.JsonElement e) {
        if (e == null || e.isJsonNull()) return null;
        if (e.isJsonArray()) { List<Object> out = new ArrayList<>(); for (var x : e.getAsJsonArray()) out.add(plain(x)); return out; }
        if (e.isJsonObject()) { Map<String, Object> out = new LinkedHashMap<>(); for (var x : e.getAsJsonObject().entrySet()) out.put(x.getKey(), plain(x.getValue())); return out; }
        var p = e.getAsJsonPrimitive();
        return p.isBoolean() ? p.getAsBoolean() : p.isNumber() ? p.getAsDouble() : p.getAsString();
    }

    /** The first value under key (or $key) anywhere in the click, a form field's {value} unwrapped. */
    private static Object find(Object tree, String key) {
        if (tree instanceof Map<?, ?> m) {
            for (String k : List.of(key, "$" + key)) {
                if (!m.containsKey(k)) continue;
                Object v = m.get(k);
                return v instanceof Map<?, ?> f && f.containsKey("value") ? f.get("value") : v;
            }
            for (Object v : m.values()) { Object r = find(v, key); if (r != null) return r; }
        } else if (tree instanceof List<?> l) {
            for (Object v : l) { Object r = find(v, key); if (r != null) return r; }
        }
        return null;
    }

    private static List<Object> leaves(Object tree) {
        List<Object> out = new ArrayList<>();
        if (tree instanceof Map<?, ?> m) for (var e : m.entrySet()) { if (!e.getKey().equals("componentType")) out.addAll(leaves(e.getValue())); }
        else if (tree instanceof List<?> l) for (Object v : l) out.addAll(leaves(v));
        else if (tree != null) out.add(tree);
        return out;
    }

    /** An OpenUI Lang literal of a value the player typed or picked. */
    private static String literal(Object v) {
        if (v instanceof Double d) return d == Math.rint(d) ? String.valueOf(d.longValue()) : String.valueOf(d);
        if (v instanceof Boolean b) return b.toString();
        String s = String.valueOf(v).replaceAll("[§\\p{Cntrl}]", "");
        if (s.length() > 40) s = s.substring(0, 40);
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
