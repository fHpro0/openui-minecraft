package dev.oui.lang;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Bugs found by the spec audit, each with the input that triggered it. */
class RegressionTest {

    static Object text(String program) {
        return text(ConformanceTest.parse(program));
    }

    /** The evaluated text of the root's first child. */
    static Object text(ParseResult r) {
        Element root = Evaluator.evaluateRoot(r, ConformanceTest.context(r, new HashMap<>(r.stateDeclarations())), new ArrayList<>());
        assertNotNull(root);
        return ((Element) ((List<?>) root.props.get("children")).get(0)).props.get("text");
    }

    @Test
    void deepNestingIsAParseExceptionNotAStackOverflow() {
        for (String src : List.of(
            "root = Stack([Text(\"\" + " + "(".repeat(50_000) + "1" + ")".repeat(50_000) + ")])",
            "root = " + "Card(\"t\", [".repeat(20_000) + "])".repeat(20_000),
            "root = Stack([Text(\"\" + " + "[".repeat(50_000))) {
            ParseResult r = ConformanceTest.parse(src);
            assertEquals("parse-exception", r.errors().getFirst().code());
            assertTrue(r.errors().getFirst().fatal());
            Parser.Stream s = new Parser(ConformanceTest.LIB).stream();
            s.push(src.substring(0, src.length() / 2));
            assertEquals("parse-exception", s.end().errors().getFirst().code());
        }
    }

    @Test
    void aThrowingPropBecomesNullWithARuntimeError() {
        ParseResult r = ConformanceTest.parse("q = Query(\"x\", {}, {})\nroot = Stack([Text(\"x\" + q.a, \"heading\")])");
        Evaluator.Context ctx = ConformanceTest.context(r, new HashMap<>());
        ctx.resolveRef = n -> { throw new StackOverflowError(); };
        List<OuiError> errors = new ArrayList<>();
        Element text = (Element) ((List<?>) Evaluator.evaluateRoot(r, ctx, errors).props.get("children")).getFirst();
        assertNull(text.props.get("text"), "section 8.2: the prop whose evaluation threw becomes null");
        assertEquals("heading", text.props.get("variant"));
        assertEquals("runtime-error", errors.getFirst().code());
    }

    @Test
    void streamingKeepsOnlyCompletedStatementsStamped() throws Exception {
        String big = "root = Stack([Text(\"" + "x".repeat(20_000) + "\")])";
        Parser.Stream s = new Parser(ConformanceTest.LIB).stream();
        for (int i = 0; i < big.length(); i += 10) s.push(big.substring(i, Math.min(big.length(), i + 10)));
        var f = Parser.Stream.class.getDeclaredField("stamped");
        f.setAccessible(true);
        assertTrue(((Set<?>) f.get(s)).size() <= 1, "pending statements leak into the stamped set");
        assertEquals("Stack", s.end().root().typeName);
    }

    @Test
    void stringsIndexLikeJavaScript() {
        assertEquals("b", text("root = Stack([Text(\"abc\"[1])])"));
        assertEquals("a", text("root = Stack([Text(\"abc\".0)])"));
        assertEquals("ac", text("root = Stack([Text(\"\" + [\"ab\", \"cd\"].0)])").toString().replace(",", ""));
        assertEquals("d", text("root = Stack([Text({n: \"cd\"}.n[1])])"));
        assertEquals("1", text("root = Stack([Text(\"\" + @Count(@Filter([\"ab\", \"cd\"], \"1\", \"==\", \"d\")))])"));
        assertNull(text("root = Stack([Text({a: 1}.b)])"));
    }

    @Test
    void aStringWithARawNewlineStillDecodesItsEscapes() {
        assertEquals("line one\nsays \"hi\" \u00e9", text("root = Stack([Text(\"line one\nsays \\\"hi\\\" \\u00e9\")])"));
        assertEquals("a\tb \"q\"", text("root = Stack([Text(\"a\tb \\\"q\\\"\")])"));
        assertEquals("bad \\q", text("root = Stack([Text(\"bad \\q\")])"));
    }

    @Test
    void keysWithDollarOrKeywordNamesRoundTrip() {
        String src = Serializer.toSource((Element) ConformanceTest.parse("root = Stack([Button(\"b\", @ToAssistant(\"m\", {\"a$b\": 1, \"null\": 2, \"$c\": 3, ok: 4}))])").root(),
            ConformanceTest.LIB, null);
        ParseResult again = ConformanceTest.parse(src);
        Element button = (Element) ((List<?>) again.root().props.get("children")).getFirst();
        Map<?, ?> context = (Map<?, ?>) Evaluator.steps(Evaluator.evaluate((Node) button.props.get("action"), new Evaluator.Context())).getFirst().get("context");
        assertEquals(Map.of("a$b", 1.0, "null", 2.0, "$c", 3.0, "ok", 4.0), context, src);
    }

    @Test
    void textWithoutStatementsIsAFatalParseFailedAtStreamEnd() {
        for (String prose : List.of("Sorry, I can't build that.", "```openui-js\nconst x = 1\n```", "# just a comment")) {
            ParseResult r = ConformanceTest.parse(prose);
            assertEquals("parse-failed", r.errors().getFirst().code(), prose);
            assertTrue(r.errors().getFirst().fatal());
            Parser.Stream s = new Parser(ConformanceTest.LIB).stream();
            assertTrue(s.push(prose).errors().isEmpty(), "no parse-failed while streaming");
            assertEquals("parse-failed", s.end().errors().getFirst().code());
        }
        assertTrue(ConformanceTest.parse("  \n ").errors().isEmpty());
        assertTrue(ConformanceTest.parse("root = Stack([])").errors().isEmpty());
    }

    @Test
    void aRefreshIntervalWrittenAsTextStillRefreshes() {
        List<Long> scheduled = new ArrayList<>();
        Runtime.Tools tools = new Runtime.Tools() {
            @Override public boolean has(String tool) { return true; }
            @Override public Set<String> names() { return Set.of("t"); }
            @Override public CompletableFuture<Object> call(String tool, Map<String, Object> args) { return CompletableFuture.completedFuture(Map.of()); }
        };
        Runtime rt = new Runtime(ConformanceTest.LIB, tools, new Runtime.Host() {
            @Override public void onEvent(Map<String, Object> event) {}
            @Override public Runnable schedule(Runnable task, long millis) { scheduled.add(millis); return () -> {}; }
        }, Runnable::run);
        rt.load(ConformanceTest.parse("$s = \"30\"\nq = Query(\"t\", {}, {}, $s)\nroot = Stack([Text(\"x\")])"));
        assertEquals(List.of(30_000L), scheduled);
    }

    @Test
    void queryDefaultsThatReadTheirOwnQueryAreNullNotARecursion() {
        Runtime.Tools none = new Runtime.Tools() {
            @Override public boolean has(String tool) { return false; }
            @Override public Set<String> names() { return Set.of(); }
            @Override public CompletableFuture<Object> call(String tool, Map<String, Object> args) { return CompletableFuture.completedFuture(null); }
        };
        Runtime rt = new Runtime(ConformanceTest.LIB, none, Runtime.events(e -> {}, () -> {}), Runnable::run);
        rt.load(ConformanceTest.parse("q = Query(\"t\", {}, {a: q.b, n: 2})\nr = Query(\"t\", {}, s)\ns = r\n$v = 0\n"
            + "root = Stack([Text(\"\" + q.n + q.a), Button(\"go\", @Set($v, r))])"));
        List<OuiError> errors = new ArrayList<>();
        Element root = rt.render(errors);
        assertEquals("2", ((Element) ((List<?>) root.props.get("children")).getFirst()).props.get("text"));
        assertEquals(List.of(), errors.stream().filter(e -> e.code().equals("runtime-error")).toList());
        rt.run(((Element) ((List<?>) root.props.get("children")).get(1)).props.get("action"), null).join();
        assertNull(rt.get("$v"));
    }

    /** Section 1.4, rule 3: a newline while a ternary branch is still empty continues the statement. */
    @Test
    void aTernaryWithOperatorsAtLineEndsKeepsItsElseBranch() {
        String src = "$n = 0\nroot = Stack([Text(s)])\ns = $n > 0 ?\n  \"some\" :\n  \"none\"\nt = Text(\"after\")";
        assertEquals("none", text(src));
        Parser.Stream s = new Parser(ConformanceTest.LIB).stream();
        for (int i = 0; i < src.length(); i++) s.push(src.substring(i, i + 1));
        assertEquals("none", text(s.end()));
        assertTrue(ConformanceTest.parse(src).orphaned().contains("t"), "the next statement still starts after the else branch");
        assertTrue(Merge.merge(src, "t = Text(\"new\")").contains("s = $n > 0 ?\n  \"some\" :\n  \"none\""));
    }

    static Object streamedText(ParseResult r) {
        return ((Element) ((List<?>) r.root().props.get("children")).getFirst()).props.get("text");
    }

    @Test
    void aStateNameFollowedByANewlineIsNotStillGrowing() {
        Parser.Stream s = new Parser(ConformanceTest.LIB).stream();
        assertTrue(s.push("root = Stack([Text(\"x\")])\n$e = $later\n").stateDeclarations().containsKey("$later"));
        assertTrue(!new Parser(ConformanceTest.LIB).stream().push("root = Stack([Text(\"x\")])\n$e = $lat").stateDeclarations().containsKey("$lat"));
    }

    @Test
    void aChunkEndingInsideASurrogatePairShowsNoBrokenGlyph() {
        Parser.Stream s = new Parser(ConformanceTest.LIB).stream();
        assertEquals("a", streamedText(s.push("root = Stack([Text(\"a\uD83D")));
        assertEquals("a😀", streamedText(s.push("\uDE00\")])")));
        assertEquals("a\uD83D", streamedText(new Parser(ConformanceTest.LIB).stream().push("root = Stack([Text(\"a\uD83D", true)));
    }

    /** Language.md section 4, rule 6: queries wait for the end of the stream, then run even if it ended mid-bracket. */
    @Test
    void queriesWaitForTheEndOfTheStream() {
        List<String> calls = new ArrayList<>();
        Runtime.Tools tools = new Runtime.Tools() {
            @Override public boolean has(String tool) { return true; }
            @Override public Set<String> names() { return Set.of("list"); }
            @Override public CompletableFuture<Object> call(String tool, Map<String, Object> args) {
                calls.add(tool);
                return CompletableFuture.completedFuture(Map.of("rows", List.of()));
            }
        };
        Runtime rt = new Runtime(ConformanceTest.LIB, tools, Runtime.events(e -> {}, () -> {}), Runnable::run);
        Parser.Stream s = new Parser(ConformanceTest.LIB).stream();
        rt.load(s.push("t = Query(\"list\", {}, {rows: []})\nroot = Stack([Text(\"a\")])\n"));
        rt.load(s.push("x = Stack([Text(\"b\""));
        assertEquals(List.of(), calls, "a query ran while streaming");
        rt.load(s.end());
        assertEquals(List.of("list"), calls);

        s.reset();
        rt.load(s.push("u = Query(\"list\", {v: 1}, {})\nroot = Stack([Text(\"c\")])\n"));
        assertEquals(List.of("list"), calls, "a second stream on the same runtime ran its query early");
        rt.load(s.end());
        assertEquals(List.of("list", "list"), calls);
    }
}
