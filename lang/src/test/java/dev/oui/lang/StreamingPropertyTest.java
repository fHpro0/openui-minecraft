package dev.oui.lang;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Streaming equals parsing (language.md, section 4): every real program, split at every index and in random
 * chunks, must never throw, give a renderable result after every chunk, and end equal to a batch parse.
 */
class StreamingPropertyTest {

    static final List<Path> DIRS = List.of(Path.of("../plugin/src/main/resources/screens"),
        Path.of("../plugin/src/main/resources/components"), Path.of("../demo/src/main/resources/screens"));

    /** Every program: the .oui files, the fixture programs, and model-shaped variants of a few of them. */
    static Map<String, String> corpus() throws IOException {
        Map<String, String> out = new TreeMap<>();
        for (Path dir : DIRS) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.list(dir)) {
                for (Path p : s.filter(f -> f.toString().endsWith(".oui")).toList()) {
                    String src = Files.readString(p), id = dir.getName(1) + "/" + dir.getFileName() + "/" + p.getFileName();
                    out.put(id, src);
                    out.put(id + " (CRLF)", src.replace("\r\n", "\n").replace("\n", "\r\n"));
                    out.put(id + " (fenced, prose)", "Sure! Here's the screen:\n\n```openui\n" + src + "\n```\n\nWant changes?");
                }
            }
        }
        for (Path c : ConformanceTest.cases()) {
            String id = ConformanceTest.FIXTURES.relativize(c).toString().replace('\\', '/');
            if (Files.exists(c.resolve("input.oui"))) out.put(id, Files.readString(c.resolve("input.oui")));
            if (Files.exists(c.resolve("chunks.json"))) out.put(id, String.join("", Json.parse(Files.readString(c.resolve("chunks.json"))) instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of()));
        }
        out.put("tricky", """
            root = Stack([t, n, Text(s), Text('it\\'s'), Text("tab\\tquote\\" slash\\\\ \\u00e9 \\ud83d\\ude00 😀 é")])
            t = Text("a // not a comment # nor this", "heading") // a comment
            n = Metric("n", -1.5e3 + 2 * -3 - -4)
            s = $flag
              ? "yes"
              : "no"
            $flag = true
            u = $flag ?
              "a" :
              "b"
            v = $flag ? "a" : ;
            w = Text("v")
            x = $flag ? 1 : 😀
            y = 2
            # trailing comment
            """);
        return out;
    }

    static final Library LIB = library();

    /** The fixture library plus every other component the corpus calls, with ten untyped optional params. */
    @SuppressWarnings("unchecked")
    static Library library() {
        Map<String, Object> spec = (Map<String, Object>) Json.parse(Json.stringify(ConformanceTest.SPEC));
        Map<String, Object> schema = (Map<String, Object>) spec.get("schema");
        Map<String, Object> defs = (Map<String, Object>) schema.get("$defs");
        Map<String, Object> props = (Map<String, Object>) schema.get("properties");
        Pattern call = Pattern.compile("(?<![@\\w])([A-Z]\\w*)\\(");
        try {
            for (String src : corpus().values()) {
                Matcher m = call.matcher(src);
                while (m.find()) {
                    String name = m.group(1);
                    if (defs.containsKey(name) || Builtins.isBuiltin(name) || Builtins.isReserved(name)) continue;
                    Map<String, Object> params = new LinkedHashMap<>();
                    for (int i = 0; i < 10; i++) params.put("p" + i, Map.of());
                    defs.put(name, Map.of("type", "object", "properties", params));
                    if (props != null) props.put(name, Map.of("$ref", "#/$defs/" + name));
                }
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return new Library(spec, Map.of("Upper", a -> Js.toStr(a.get("text")).toUpperCase()));
    }

    /** Everything section 4 says must match: statements, entry, tree, errors, metadata and state defaults. */
    static String canonical(ParseResult r) {
        Map<String, Object> c = new LinkedHashMap<>();
        Evaluator.Context ctx = ConformanceTest.context(r, new LinkedHashMap<>(r.stateDeclarations()));
        ctx.lib = LIB;
        ctx.functions = LIB.functions;
        ctx.actions = LIB.actions;
        List<OuiError> runtime = new ArrayList<>();
        c.put("tree", dump(Evaluator.evaluateRoot(r, ctx, runtime)));
        List<String> errors = new ArrayList<>();
        for (OuiError e : r.errors()) errors.add(Json.stringify(e.toJson()));
        for (OuiError e : runtime) errors.add(Json.stringify(e.toJson()));
        errors.sort(null);
        c.put("errors", errors);
        c.put("statements", new ArrayList<>(new TreeSet<>(r.statements().keySet())));
        c.put("unresolved", new ArrayList<>(new TreeSet<>(r.unresolved())));
        c.put("orphans", new ArrayList<>(new TreeSet<>(r.orphaned())));
        c.put("incomplete", r.incomplete());
        c.put("state", ConformanceTest.normalize(r.stateDeclarations()));
        c.put("queries", r.queries().stream().map(q -> q.statementId() + q.deps() + q.waitFor()).toList());
        c.put("mutations", r.mutations().stream().map(ParseResult.MutationStatement::statementId).toList());
        return Json.stringify(c);
    }

    static Object dump(Object v) {
        if (v instanceof Element el) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", el.typeName);
            m.put("statementId", el.statementId);
            m.put("componentId", el.componentId);
            Map<String, Object> props = new LinkedHashMap<>();
            for (var e : el.props.entrySet()) props.put(e.getKey(), dump(e.getValue()));
            m.put("props", props);
            return m;
        }
        if (v instanceof List<?> l) return l.stream().map(StreamingPropertyTest::dump).toList();
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (var e : m.entrySet()) out.put(String.valueOf(e.getKey()), dump(e.getValue()));
            return out;
        }
        if (v instanceof Evaluator.Binding b) return "$binding:" + b.target();
        if (v instanceof Node n) return "ast:" + Serializer.ast(n, LIB.callDefs);
        return v;
    }

    /** A valid render after a chunk: no parser crash, and the tree evaluates. */
    static void renderable(String name, ParseResult r, String sofar) {
        for (OuiError e : r.errors()) if (e.code().equals("parse-exception")) fail(name + ": parse-exception after " + Json.stringify(sofar) + ": " + e.message());
        canonical(r);
    }

    static Parser.Stream stream() { return new Parser(LIB).stream(); }

    @TestFactory
    Stream<DynamicTest> streamingEqualsParsing() throws IOException {
        return corpus().entrySet().stream().map(e -> DynamicTest.dynamicTest(e.getKey(), () -> {
            String name = e.getKey(), src = e.getValue();
            String batch = canonical(new Parser(LIB).parse(src));

            Parser.Stream s = stream();
            for (int i = 0; i < src.length(); i++) renderable(name, s.push(src.substring(i, i + 1)), src.substring(0, i + 1));
            assertEquals(batch, canonical(s.end()), name + ": one character at a time");

            for (int i = 1; i < src.length(); i++) {
                Parser.Stream t = stream();
                renderable(name, t.push(src.substring(0, i)), src.substring(0, i));
                t.push(src.substring(i));
                String got = canonical(t.end());
                if (!got.equals(batch)) assertEquals(batch, got, name + ": split at " + i + " " + Json.stringify(src.substring(Math.max(0, i - 20), i)) + " | ...");
            }

            Random rnd = new Random(42);
            for (int round = 0; round < 20; round++) {
                Parser.Stream t = stream();
                for (int i = 0; i < src.length(); ) {
                    int n = 1 + rnd.nextInt(rnd.nextBoolean() ? 8 : 80);
                    String chunk = src.substring(i, Math.min(src.length(), i + n));
                    i += chunk.length();
                    renderable(name, i == src.length() && rnd.nextBoolean() ? t.push(chunk, true) : t.push(chunk), src.substring(0, i));
                }
                assertEquals(batch, canonical(t.end()), name + ": random chunks, round " + round);
            }
        }));
    }
}
