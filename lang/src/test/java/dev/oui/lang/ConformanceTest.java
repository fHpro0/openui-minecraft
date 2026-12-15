package dev.oui.lang;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * The spec/fixtures/1.0 conformance suite (language.md, Appendix B; rules in spec/fixtures/1.0/README.md).
 * Level 1 (program) here; level 2 (interactions) in {@link InteractionTest}.
 */
class ConformanceTest {

    static final Path FIXTURES = Path.of(System.getProperty("oui.fixtures", "src/test/resources/fixtures/1.0"));
    static final Map<String, Object> SPEC = load();
    static final Library LIB = new Library(SPEC, Map.of("Upper", a -> a.get("text") == null ? "" : Js.toStr(a.get("text")).toUpperCase()));
    static final Map<String, String> RESULTS = new TreeMap<>();

    @SuppressWarnings("unchecked")
    static Map<String, Object> load() {
        try {
            return (Map<String, Object>) Json.parse(Files.readString(FIXTURES.resolve("library.json")));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    static Map<String, String> files(Path dir) throws IOException {
        Map<String, String> out = new HashMap<>();
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : s.toList()) out.put(p.getFileName().toString(), Files.readString(p));
        }
        return out;
    }

    static List<Path> cases() throws IOException {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> areas = Files.list(FIXTURES)) {
            for (Path area : areas.filter(Files::isDirectory).sorted().toList()) {
                try (Stream<Path> cs = Files.list(area)) {
                    out.addAll(cs.filter(Files::isDirectory).sorted(Comparator.comparing(Path::toString)).toList());
                }
            }
        }
        return out;
    }

    @TestFactory
    Stream<DynamicTest> fixtures() throws IOException {
        return cases().stream().map(dir -> {
            String id = FIXTURES.relativize(dir).toString().replace('\\', '/');
            return DynamicTest.dynamicTest(id, () -> {
                Map<String, String> f = files(dir);
                List<String> diffs;
                try {
                    diffs = f.containsKey("validation.json") ? runValidation(f) : runProgram(id, f);
                } catch (Throwable t) {
                    diffs = List.of("threw " + t);
                    t.printStackTrace();
                }
                RESULTS.put(id, diffs.isEmpty() ? "pass" : "FAIL");
                if (!diffs.isEmpty()) fail(id + "\n  " + String.join("\n  ", diffs));
            });
        });
    }

    @AfterAll
    static void report() {
        long pass = RESULTS.values().stream().filter("pass"::equals).count();
        System.out.println("OpenUI conformance (level 1): " + pass + "/" + RESULTS.size() + " cases pass");
        RESULTS.forEach((k, v) -> { if (!v.equals("pass")) System.out.println("  FAIL " + k); });
    }

    // ── Running a case ──

    static ParseResult parse(String text) {
        return new Parser(LIB).parse(text);
    }

    static final Pattern STMT_LINE = Pattern.compile("^(\\$?\\w+)\\s*=(?!=)");

    @SuppressWarnings("unchecked")
    static List<String> runProgram(String id, Map<String, String> f) {
        Map<String, Object> expected = (Map<String, Object>) Json.parse(f.get("expected.json"));
        if (f.containsKey("chunks.json")) {
            List<Object> chunks = (List<Object>) Json.parse(f.get("chunks.json"));
            Parser.Stream stream = new Parser(LIB).stream();
            for (int i = 0; i < chunks.size(); i++) stream.push((String) chunks.get(i), i == chunks.size() - 1);
            List<String> diffs = new ArrayList<>();
            for (String d : check(id, expected, stream.end(), null)) diffs.add("streamed " + d);
            StringBuilder joined = new StringBuilder();
            for (Object c : chunks) joined.append((String) c);
            for (String d : check(id, expected, parse(joined.toString()), null)) diffs.add("batch " + d);
            return diffs;
        }
        String patch = f.get("patch.oui");
        if (patch == null) return check(id, expected, parse(f.get("input.oui")), null);
        String merged = Merge.merge(f.get("input.oui"), patch);
        List<String> statements = new ArrayList<>();
        for (String line : merged.split("\n", -1)) {
            Matcher m = STMT_LINE.matcher(line);
            if (m.find()) statements.add(m.group(1));
        }
        return check(id, expected, parse(merged), statements);
    }

    @SuppressWarnings("unchecked")
    static List<String> runValidation(Map<String, String> f) {
        Map<String, Object> v = (Map<String, Object>) Json.parse(f.get("validation.json"));
        List<String> diffs = new ArrayList<>();
        List<Object> cases = (List<Object>) v.get("cases");
        for (int i = 0; i < cases.size(); i++) {
            Map<String, Object> c = (Map<String, Object>) cases.get(i);
            String err = Rules.check(c.get("value"), Rules.parse(c.get("rules")));
            if ((err == null) != Boolean.TRUE.equals(c.get("valid"))) {
                diffs.add("case " + i + " " + Json.stringify(c.get("rules")) + " " + Json.stringify(c.get("value")) + ": got " + err);
            }
        }
        return diffs;
    }

    // ── Evaluation and summary (README, "How the tree is summarized") ──

    record Evaluated(Element tree, Map<String, Object> actual) {}

    static Evaluator.Context context(ParseResult result, Map<String, Object> store) {
        Evaluator.Context ctx = new Evaluator.Context();
        ctx.lib = LIB;
        ctx.functions = LIB.functions;
        ctx.actions = LIB.actions;
        ctx.getState = store::get;
        Evaluator.Context self = ctx;
        ctx.resolveRef = name -> {
            var q = result.query(name);
            if (q != null) return q.defaults() != null ? Evaluator.evaluate(q.defaults(), self) : null;
            if (result.mutation(name) != null) {
                Map<String, Object> idle = new LinkedHashMap<>();
                idle.put("status", "idle");
                idle.put("data", null);
                idle.put("error", null);
                return idle;
            }
            return null;
        };
        return ctx;
    }

    static Evaluated evaluate(ParseResult result) {
        Map<String, Object> store = new LinkedHashMap<>(result.stateDeclarations());
        Evaluator.Context ctx = context(result, store);
        List<OuiError> runtime = new ArrayList<>();
        Element tree = Evaluator.evaluateRoot(result, ctx, runtime);
        List<OuiError> all = new ArrayList<>(result.errors());
        all.addAll(runtime);
        List<Object> errors = new ArrayList<>();
        List<Object> errorObjects = new ArrayList<>();
        for (OuiError e : all) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", e.code());
            m.put("statementId", e.statementId());
            errors.add(m);
            errorObjects.add(e.toJson());
        }
        Map<String, Object> actual = new LinkedHashMap<>();
        actual.put("root", summarize(tree, ctx));
        actual.put("errors", errors);
        actual.put("errorObjects", errorObjects);
        actual.put("unresolved", new ArrayList<Object>(result.unresolved()));
        actual.put("orphans", new ArrayList<Object>(result.orphaned()));
        actual.put("incomplete", result.incomplete());
        actual.put("state", normalize(result.stateDeclarations()));
        return new Evaluated(tree, actual);
    }

    @SuppressWarnings("unchecked")
    static Object summarize(Object v, Evaluator.Context ctx) {
        if (v == null) return null;
        if (v instanceof Double d) return d == 0 ? 0.0 : d;
        if (v instanceof String || v instanceof Boolean) return v;
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object o : l) out.add(summarize(o, ctx));
            return out;
        }
        if (v instanceof Element el) {
            Map<String, Object> props = new LinkedHashMap<>();
            for (var e : el.props.entrySet()) {
                Object s = summarize(e.getValue(), ctx);
                if (s != null) props.put(e.getKey(), s);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("type", el.typeName);
            out.put("props", props);
            return out;
        }
        if (Evaluator.isPlan(v)) {
            List<Object> actions = new ArrayList<>();
            for (Map<String, Object> s : Evaluator.steps(v)) actions.add(summarizeAction(s, ctx));
            return Map.of("actions", actions);
        }
        if (v instanceof Evaluator.Binding b) return Map.of("$binding", b.target());
        if (v instanceof Node n) return summarize(Evaluator.evaluate(n, ctx), ctx);
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (var e : ((Map<String, Object>) m).entrySet()) out.put(e.getKey(), summarize(e.getValue(), ctx));
            return out;
        }
        return String.valueOf(v);
    }

    @SuppressWarnings("unchecked")
    static Object summarizeAction(Map<String, Object> s, Evaluator.Context ctx) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Object> args = new ArrayList<>();
        switch (String.valueOf(s.get("type"))) {
            case "continue_conversation" -> {
                out.put("action", "ToAssistant");
                args.add(s.get("message"));
                if (s.get("context") != null) args.add(summarize(s.get("context"), ctx));
            }
            case "open_url" -> { out.put("action", "OpenUrl"); args.add(s.get("url")); }
            case "set" -> {
                out.put("action", "Set");
                args.add(s.get("target"));
                args.add(summarize(Evaluator.evaluate((Node) s.get("valueAST"), ctx), ctx));
            }
            case "reset" -> { out.put("action", "Reset"); args.addAll((List<Object>) s.get("targets")); }
            case "run" -> { out.put("action", "Run"); args.add(s.get("statementId")); }
            default -> {
                String name = (String) s.get("name");
                out.put("action", name);
                Map<String, Object> params = s.get("params") instanceof Map<?, ?> p ? (Map<String, Object>) p : Map.of();
                var def = LIB.callDefs.get(name);
                if (def != null) for (var p : def.params()) args.add(summarize(params.get(p.name()), ctx));
                else for (Object o : params.values()) args.add(summarize(o, ctx));
            }
        }
        out.put("args", args);
        return out;
    }

    /** JSON round trip: numbers to Double, -0 to 0, unknown objects to text. */
    static Object normalize(Object v) {
        return Json.parse(Json.stringify(v));
    }

    // ── Comparison (README, "Comparison") ──

    static boolean same(Object a, Object b) {
        return Objects.equals(normalize(a), normalize(b));
    }

    @SuppressWarnings("unchecked")
    static boolean claims(List<Object> expected, List<Object> actual) {
        List<Map<String, Object>> pool = new ArrayList<>();
        for (Object a : actual) pool.add((Map<String, Object>) a);
        List<Map<String, Object>> want = new ArrayList<>();
        for (Object e : expected) want.add((Map<String, Object>) e);
        want.sort((x, y) -> y.size() - x.size());
        for (Map<String, Object> e : want) {
            int found = -1;
            for (int i = 0; i < pool.size() && found < 0; i++) {
                Map<String, Object> a = pool.get(i);
                boolean ok = true;
                for (var kv : e.entrySet()) if (!same(kv.getValue(), a.get(kv.getKey()))) { ok = false; break; }
                if (ok) found = i;
            }
            if (found < 0) return false;
            pool.remove(found);
        }
        return true;
    }

    static Object asSet(Object xs) {
        if (!(xs instanceof List<?> l)) return xs;
        TreeSet<String> s = new TreeSet<>();
        for (Object o : l) s.add(String.valueOf(o));
        return new ArrayList<>(s);
    }

    @SuppressWarnings("unchecked")
    static List<String> check(String id, Map<String, Object> expected, ParseResult result, List<String> statements) {
        Evaluated ev = evaluate(result);
        Map<String, Object> actual = ev.actual();
        if (statements != null) actual.put("statements", new ArrayList<Object>(statements));
        List<String> diffs = new ArrayList<>();
        for (String k : List.of("root", "errors", "unresolved", "orphans", "incomplete", "state", "statements", "errorObjects")) {
            boolean optional = List.of("state", "statements", "errorObjects").contains(k);
            if (optional && !expected.containsKey(k)) continue;
            Object w = expected.get(k), g = actual.get(k);
            boolean ok = switch (k) {
                case "errors" -> ((List<Object>) w).size() == ((List<Object>) g).size() && claims((List<Object>) w, (List<Object>) g);
                case "errorObjects" -> claims((List<Object>) w, (List<Object>) g);
                case "unresolved", "orphans" -> same(asSet(w), asSet(g));
                default -> same(w, g);
            };
            if (!ok) diffs.add(k + ": expected " + Json.stringify(w) + ", got " + Json.stringify(normalize(g)));
        }
        if (id.contains("-roundtrip-") && ev.tree() != null) {
            String text = Serializer.toSource(ev.tree(), LIB, null);
            Object again = evaluate(parse(text)).actual().get("root");
            if (!same(again, expected.get("root"))) diffs.add("roundtrip: " + Json.stringify(text) + " parses to " + Json.stringify(again));
        }
        return diffs;
    }
}
