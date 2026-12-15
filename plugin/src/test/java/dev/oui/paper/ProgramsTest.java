package dev.oui.paper;

import dev.oui.lang.Element;
import dev.oui.lang.Library;
import dev.oui.lang.OuiError;
import dev.oui.lang.ParseResult;
import dev.oui.lang.Parser;
import dev.oui.lang.Runtime;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every program a model-facing screen or the demo's Oracle ships parses with zero errors against
 * the real Minecraft library, streams to the same result, and renders without runtime errors on
 * live-like data, also in the states a player clicks into. Plus the prose filter of the assistant.
 */
class ProgramsTest {

    static final Library LIB = McLibrary.library();
    static final Path ROOT = Path.of(System.getProperty("oui.root", ".."));

    static List<Path> programs() throws IOException {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(ROOT.resolve("demo/src/main/resources/oracle"))) { s.filter(p -> p.toString().endsWith(".oui")).sorted().forEach(out::add); }
        try (Stream<Path> s = Files.list(ROOT.resolve("demo/src/main/resources/screens"))) { s.filter(p -> p.getFileName().toString().startsWith("oracle")).sorted().forEach(out::add); }
        out.add(ROOT.resolve("plugin/src/main/resources/screens/terminal.oui"));
        return out;
    }

    /** Sample answers of the tools the programs call, shaped like ServerTools and the demo's tools. */
    static final Map<String, Object> DATA = Map.of(
        "players", Map.of("count", 2.0, "max", 20.0, "players", List.of(
            Map.of("name", "Alex", "health", 6.5, "level", 3.0, "world", "world", "ping", 31.0, "gamemode", "survival"),
            Map.of("name", "Steve", "health", 20.0, "level", 12.0, "world", "skyblock", "ping", 12.0, "gamemode", "survival"))),
        "server", Map.of("version", "26.3", "tps", 19.8, "online", 2.0, "max", 20.0, "motd", "hi", "uptimeMinutes", 42.0),
        "world", Map.of("name", "world", "time", 6000.0, "day", 4.0, "isDay", true, "weather", "clear", "difficulty", "easy", "players", 2.0),
        "me", m("name", "Alex", "health", 6.5, "maxHealth", 20.0, "food", 17.0, "level", 3.0, "xp", 0.4, "gamemode", "survival", "world", "world", "x", 10.0, "y", 64.0, "z", -3.0, "biome", "plains"),
        "oracle_mode", Map.of("live", false, "model", "replay"),
        "sb_profile", m("name", "Alex", "coins", 140.0, "level", 2.0, "where", "hub", "hasIsland", true, "intro", true, "questNo", 2.0, "questCount", 5.0, "allDone", false,
            "quest", Map.of("title", "Stone age", "icon", "cobblestone", "story", "Build a generator.", "hint", "Mine 16 cobblestone", "praise", "Nice", "value", 5.0, "max", 16.0, "reward", 40.0, "done", false),
            "stats", List.of(Map.of("label", "Blocks mined", "value", 30.0, "icon", "iron_pickaxe"), Map.of("label", "Logs chopped", "value", 6.0, "icon", "oak_log")),
            "upgrades", List.of(Map.of("id", "border", "name", "Bigger island", "icon", "grass_block", "description", "", "level", 1.0, "max", 3.0, "cost", 100.0, "maxed", false, "affordable", true))),
        "sb_market", Map.of("coins", 140.0, "buy", List.of(Map.of("id", "oak_sapling", "name", "Oak saplings", "count", 4.0, "price", 20.0, "info", "Grow trees.", "affordable", true)),
            "offers", Map.of("oak_sapling", Map.of("id", "oak_sapling", "name", "Oak saplings", "count", 4.0, "price", 20.0, "info", "Grow trees.", "affordable", true))));

    static Map<String, Object> m(Object... kv) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], kv[i + 1]);
        return out;
    }

    static Runtime runtime(ParseResult r) {
        Runtime rt = new Runtime(LIB, new Runtime.Tools() {
            @Override public boolean has(String tool) { return true; }
            @Override public Set<String> names() { return DATA.keySet(); }
            @Override public CompletableFuture<Object> call(String tool, Map<String, Object> args) {
                return CompletableFuture.completedFuture(DATA.getOrDefault(tool, Map.of("ok", true, "message", "done")));
            }
        }, Runtime.events(ev -> {}, () -> {}), Runnable::run);
        rt.load(r);
        return rt;
    }

    static void rendersCleanly(String name, Runtime rt) {
        List<OuiError> errors = new ArrayList<>();
        Element root = rt.render(errors);
        assertNotNull(root, name + ": nothing rendered");
        assertEquals("Screen", root.typeName, name);
        assertTrue(errors.isEmpty(), name + ": " + errors);
        assertTrue(rt.errors().isEmpty(), name + ": " + rt.errors());
    }

    /** The states a player clicks a program into, per file: state name → value. */
    static final Map<String, List<Map<String, Object>>> STATES = Map.of(
        "quiz", List.of(Map.of("$q", 1.0, "$score", 1.0), Map.of("$q", 3.0, "$score", 2.0)),
        "shop", List.of(Map.of("$pick", "oak_sapling")),
        "rules", List.of(Map.of("$agree", true)),
        "dashboard-help", List.of(Map.of("$target", "Alex")));

    @Test
    void everyProgramParsesStreamsAndRenders() throws IOException {
        List<Path> files = programs();
        assertTrue(files.size() >= 13, "found " + files);
        for (Path f : files) {
            String name = f.getFileName().toString().replace(".oui", "");
            String text = Files.readString(f);
            ParseResult whole = new Parser(LIB).parse(text);
            assertTrue(whole.errors().isEmpty(), name + ": " + whole.errors());
            assertNotNull(whole.root(), name + ": no root");
            assertTrue(text.stripLeading().startsWith("root = ") || text.contains("\nroot = "), name + ": root first");

            // Streamed in token-sized chunks, as the replay does: every step renders, the end equals the whole.
            Parser.Stream stream = new Parser(LIB).stream();
            Random rnd = new Random(name.hashCode());
            for (int i = 0; i < text.length(); ) {
                int n = Math.min(text.length() - i, 1 + rnd.nextInt(12));
                stream.push(text.substring(i, i += n));
            }
            ParseResult end = stream.end();
            assertTrue(end.errors().isEmpty(), name + " streamed: " + end.errors());
            assertEquals(whole.statements().keySet(), end.statements().keySet(), name);

            rendersCleanly(name, runtime(whole));
            for (Map<String, Object> state : STATES.getOrDefault(name, List.of())) {
                Runtime rt = runtime(whole);
                state.forEach(rt::set);
                rendersCleanly(name + " " + state, rt);
            }
            if (f.getParent().getFileName().toString().equals("oracle")) assertTrue(text.startsWith("root = Screen(\"") && text.lines().findFirst().orElseThrow().contains("(replay)\""), name + ": replay answers say so in the title");
        }
    }

    // ── Prose around a program ────────────────────────────────────────────

    static final String PROGRAM = "root = Screen(\"Hi\", [Text(\"Hello\")])\n";

    static ParseResult viaPreamble(String answer, int chunk) {
        Assistant.Preamble pre = new Assistant.Preamble();
        Parser.Stream s = new Parser(LIB).stream();
        for (int i = 0; i < answer.length(); i += chunk) s.push(pre.feed(answer.substring(i, Math.min(answer.length(), i + chunk))));
        s.push(pre.end());
        return s.end();
    }

    @Test
    void proseBeforeAProgramIsDropped() {
        // The parser skips most prose, but an apostrophe opens a 'string' that swallows the program.
        String answer = "Sure! Here's your screen:\n\n" + PROGRAM;
        assertTrue(new Parser(LIB).parse(answer).errors().stream().anyMatch(OuiError::fatal));
        for (int chunk : new int[] {1, 3, 7, 200}) {
            ParseResult r = viaPreamble(answer, chunk);
            assertNotNull(r.root(), "chunk " + chunk);
            assertTrue(r.errors().isEmpty(), r.errors().toString());
        }
    }

    @Test
    void fencedProgramsStillParse() {
        for (String answer : List.of("```openui\n" + PROGRAM + "```\n", "Here you go:\n```\n" + PROGRAM + "```\nEnjoy!")) {
            ParseResult r = viaPreamble(answer, 5);
            assertNotNull(r.root(), answer);
            assertTrue(r.errors().isEmpty(), r.errors().toString());
        }
    }

    @Test
    void codeIsNotHeldBack() {
        Assistant.Preamble pre = new Assistant.Preamble();
        assertEquals("", pre.feed("roo"));
        assertEquals("root =", pre.feed("t ="));
        assertEquals(" Screen(", pre.feed(" Screen("));
    }

    @Test
    void onlyProseIsAFatalError() {
        ParseResult r = viaPreamble("I can't build that, sorry.\nMaybe something else?", 4);
        assertNull(r.root());
        assertTrue(r.errors().stream().anyMatch(OuiError::fatal), r.errors().toString());
        assertFalse(Session.notice("x", "a \"quoted\" **bold** :diamond: §cred", "said").contains("§"));
        assertTrue(new Parser(LIB).parse(Session.notice("No screen", "a \"quoted\" message\nwith lines", "x".repeat(400))).errors().isEmpty());
    }
}
