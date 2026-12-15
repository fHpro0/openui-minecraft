package dev.oui.lang;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.fail;

/** Level 2 conformance: replay {@code interactions.json} against the runtime with test Form/Input/Button renderers. */
class InteractionTest {

    static final Map<String, String> RESULTS = new TreeMap<>();

    @TestFactory
    List<DynamicTest> interactions() throws IOException {
        List<DynamicTest> tests = new ArrayList<>();
        for (Path dir : ConformanceTest.cases()) {
            if (!Files.exists(dir.resolve("interactions.json"))) continue;
            String name = ConformanceTest.FIXTURES.relativize(dir).toString().replace('\\', '/');
            tests.add(DynamicTest.dynamicTest(name, () -> {
                List<String> diffs = run(dir);
                RESULTS.put(name, diffs.isEmpty() ? "pass" : String.join("; ", diffs));
                if (!diffs.isEmpty()) fail(String.join("\n", diffs));
            }));
        }
        return tests;
    }

    @AfterAll
    static void report() {
        long pass = RESULTS.values().stream().filter("pass"::equals).count();
        System.out.println("OpenUI conformance (level 2): " + pass + "/" + RESULTS.size() + " cases pass");
        RESULTS.forEach((k, v) -> { if (!v.equals("pass")) System.out.println("  FAIL " + k + ": " + v); });
    }

    @SuppressWarnings("unchecked")
    static List<String> run(Path dir) throws IOException {
        Map<String, Object> spec = (Map<String, Object>) Json.parse(Files.readString(dir.resolve("interactions.json")));
        List<Map<String, Object>> steps = (List<Map<String, Object>>) spec.get("interactions");
        Map<String, Object> expected = (Map<String, Object>) spec.get("expected");

        Map<String, Object> toolResults = new HashMap<>();
        List<Map<String, Object>> toolCalls = new ArrayList<>();
        List<Map<String, Object>> events = new ArrayList<>();
        Runtime.Tools tools = new Runtime.Tools() {
            @Override public boolean has(String tool) { return toolResults.containsKey(tool); }
            @Override public Set<String> names() { return toolResults.keySet(); }
            @Override public CompletableFuture<Object> call(String tool, Map<String, Object> args) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("tool", tool);
                c.put("args", ConformanceTest.normalize(args));
                if (toolCalls.isEmpty() || !toolCalls.getLast().equals(c)) toolCalls.add(c);
                return CompletableFuture.completedFuture(Js.copyData(toolResults.get(tool)));
            }
        };
        Runtime rt = new Runtime(ConformanceTest.LIB, tools, Runtime.events(events::add, () -> {}), Runnable::run);

        int i = 0;
        for (; i < steps.size() && steps.get(i).containsKey("tool"); i++) toolResults.put((String) steps.get(i).get("tool"), steps.get(i).get("result"));
        String src = Files.readString(dir.resolve("input.oui"));
        rt.load(new Parser(ConformanceTest.LIB).parse(src));

        List<String> diffs = new ArrayList<>();
        for (; i < steps.size(); i++) {
            Map<String, Object> step = steps.get(i);
            if (step.containsKey("tool")) { toolResults.put((String) step.get("tool"), step.get("result")); continue; }
            Element tree = rt.render(new ArrayList<>());
            if (step.get("click") instanceof String id) {
                Found f = find(tree, id, null);
                if (f == null) { diffs.add("no component " + id); continue; }
                Object action = f.el.props.get("action");
                if (action == null && "Button".equals(f.el.typeName)) {
                    Map<String, Object> s = new LinkedHashMap<>();
                    s.put("type", "continue_conversation");
                    s.put("message", f.el.props.get("label"));
                    action = Evaluator.plan(new ArrayList<>(List.of(s)));
                }
                rt.run(action, f.form).join();
            } else if (step.get("type") instanceof List<?> t) {
                Found f = find(tree, (String) t.get(0), null);
                if (f == null) { diffs.add("no component " + t.get(0)); continue; }
                Object text = t.get(1);
                if (f.el.props.get("value") instanceof Evaluator.Binding b) rt.write(b, text);
                else rt.setField(f.form, Js.toStr(f.el.props.get("name")), "input", text);
            }
        }

        List<Object> want = (List<Object>) expected.getOrDefault("events", List.of());
        if (want.size() != events.size()) diffs.add("events: want " + Json.stringify(want) + " got " + Json.stringify(ConformanceTest.normalize(events)));
        else for (int k = 0; k < want.size(); k++) {
            Map<String, Object> w = (Map<String, Object>) want.get(k);
            Map<String, Object> g = (Map<String, Object>) ConformanceTest.normalize(events.get(k));
            for (var e : w.entrySet()) {
                Object got = g.get(e.getKey());
                if (!Objects.equals(e.getValue(), got)) diffs.add("event " + k + "." + e.getKey() + ": want " + Json.stringify(e.getValue()) + " got " + Json.stringify(got));
            }
        }
        if (expected.get("state") instanceof Map<?, ?> st) {
            for (var e : st.entrySet()) {
                Object got = ConformanceTest.normalize(rt.get((String) e.getKey()));
                if (!Objects.equals(e.getValue(), got)) diffs.add("state " + e.getKey() + ": want " + Json.stringify(e.getValue()) + " got " + Json.stringify(got));
            }
        }
        if (expected.get("toolCalls") instanceof List<?> tc && !tc.equals(toolCalls)) {
            diffs.add("toolCalls: want " + Json.stringify(tc) + " got " + Json.stringify(toolCalls));
        }
        return diffs;
    }

    record Found(Element el, String form) {}

    /** Find the component a statement made, with its nearest enclosing Form name. */
    static Found find(Object node, String id, String form) {
        if (node instanceof Element el) {
            if (id.equals(el.statementId)) return new Found(el, form);
            String inner = "Form".equals(el.typeName) && el.props.get("name") != null ? Js.toStr(el.props.get("name")) : form;
            for (Object v : el.props.values()) {
                Found f = find(v, id, inner);
                if (f != null) return f;
            }
        } else if (node instanceof List<?> l) {
            for (Object o : l) {
                Found f = find(o, id, form);
                if (f != null) return f;
            }
        }
        return null;
    }
}
