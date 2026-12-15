package dev.oui.lang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A compiled LibrarySpec (prompt.md, section 2): the components with their positional params, the root
 * component, and the call registry (built-ins plus the library's functions and actions).
 */
public final class Library {

    /** One positional parameter. Order is the key order of the schema's {@code properties}. */
    public record Param(String name, boolean required, boolean hasDefault, Object defaultValue, Object schema) {
        public static Param plain(String name) { return new Param(name, false, false, null, null); }
    }

    public record CallDef(String kind, List<Param> params, boolean builtin, boolean lazy) {
        public boolean isAction() { return kind.equals("action"); }
    }

    public record ComponentDef(String name, List<Param> params, Set<String> bindable, String description) {}

    /** A library function the host implements. */
    @FunctionalInterface
    public interface Fn {
        Object apply(Map<String, Object> args) throws Exception;
    }

    public record FunctionDef(Map<String, Object> params, Object returns, Fn fn) {}

    public final String root;
    public final Map<String, ComponentDef> components = new LinkedHashMap<>();
    public final Map<String, CallDef> callDefs = new LinkedHashMap<>(Builtins.CALLS);
    /** Library functions as the evaluator runs them (schema plus implementation). */
    public final Map<String, FunctionDef> functions = new LinkedHashMap<>();
    /** Custom actions: their JSON schemas. */
    public final Map<String, Map<String, Object>> actions = new LinkedHashMap<>();
    /** The raw LibrarySpec, for prompt generation. */
    public final Map<String, Object> spec;

    private static final Pattern BINDING = Pattern.compile("(\\w+)\\??: \\$binding<");
    private static final Pattern ZOD_HOISTED = Pattern.compile("^__schema\\d+$");

    /** Compile a LibrarySpec document: {@code {root, schema, components}}. */
    @SuppressWarnings("unchecked")
    public Library(Map<String, Object> spec, Map<String, Fn> implementations) {
        this.spec = spec;
        this.root = (String) spec.get("root");
        Map<String, Object> schema = (Map<String, Object>) spec.getOrDefault("schema", Map.of());
        Map<String, Object> signatures = (Map<String, Object>) spec.getOrDefault("components", Map.of());

        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        Set<String> componentNames = properties == null ? null : new LinkedHashSet<>(properties.keySet());
        Map<String, Object> defsJson = (Map<String, Object>) schema.getOrDefault("$defs", Map.of());
        Map<String, Object> actionsJson = (Map<String, Object>) schema.getOrDefault("actions", Map.of());
        Map<String, Object> functionsJson = (Map<String, Object>) schema.getOrDefault("functions", Map.of());

        Set<String> actionNames = new HashSet<>(Builtins.ACTION_DEFS);
        actionNames.addAll(actionsJson.keySet());
        Map<String, Object> dataDefs = new HashMap<>();
        for (var e : defsJson.entrySet()) {
            if (ZOD_HOISTED.matcher(e.getKey()).matches()) continue;
            boolean isData = componentNames != null ? !componentNames.contains(e.getKey()) : actionNames.contains(e.getKey());
            if (isData) dataDefs.put("#/$defs/" + e.getKey(), e.getValue());
        }
        for (var e : defsJson.entrySet()) {
            String name = e.getKey();
            if (componentNames != null ? !componentNames.contains(name) : dataDefs.containsKey("#/$defs/" + name)) continue;
            Map<String, Object> def = (Map<String, Object>) e.getValue();
            Set<String> bindable = new HashSet<>();
            String description = (String) def.get("description");
            if (signatures.get(name) instanceof Map<?, ?> sig) {
                if (sig.get("signature") instanceof String s) {
                    Matcher m = BINDING.matcher(s);
                    while (m.find()) bindable.add(m.group(1));
                }
                if (sig.get("description") instanceof String d) description = d;
            }
            components.put(name, new ComponentDef(name, compileParams(def, dataDefs), bindable, description));
        }
        for (var e : functionsJson.entrySet()) {
            Map<String, Object> fn = (Map<String, Object>) e.getValue();
            Map<String, Object> params = (Map<String, Object>) fn.getOrDefault("params", Map.of());
            callDefs.put(e.getKey(), new CallDef("function", compileParams(params, dataDefs), false, false));
            Fn impl = implementations.get(e.getKey());
            if (impl != null) functions.put(e.getKey(), new FunctionDef(params, fn.get("returns"), impl));
        }
        for (var e : actionsJson.entrySet()) {
            Map<String, Object> action = (Map<String, Object>) e.getValue();
            Map<String, Object> params = (Map<String, Object>) action.getOrDefault("params", Map.of());
            callDefs.put(e.getKey(), new CallDef("action", compileParams(params, dataDefs), false, false));
            actions.put(e.getKey(), action);
        }
    }

    public Library(Map<String, Object> spec) {
        this(spec, Map.of());
    }

    public boolean hasComponent(String name) { return components.containsKey(name); }

    @SuppressWarnings("unchecked")
    private static List<Param> compileParams(Map<String, Object> def, Map<String, Object> dataDefs) {
        Map<String, Object> props = (Map<String, Object>) def.getOrDefault("properties", Map.of());
        List<Object> required = (List<Object>) def.getOrDefault("required", List.of());
        List<Param> out = new ArrayList<>();
        for (var e : props.entrySet()) {
            Object schema = dataDefs.isEmpty() ? e.getValue() : inlineDataRefs(e.getValue(), dataDefs, Set.of());
            boolean hasDefault = schema instanceof Map<?, ?> m && m.containsKey("default");
            Object dflt = hasDefault ? ((Map<?, ?>) schema).get("default") : null;
            out.add(new Param(e.getKey(), required.contains(e.getKey()), hasDefault, dflt, schema));
        }
        return out;
    }

    /** Inline {@code $ref}s to data defs (actions, named prop types); a self-referencing type stays a ref. */
    @SuppressWarnings("unchecked")
    private static Object inlineDataRefs(Object node, Map<String, Object> defs, Set<String> inlining) {
        if (node instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            for (Object o : list) out.add(inlineDataRefs(o, defs, inlining));
            return out;
        }
        if (!(node instanceof Map<?, ?>)) return node;
        Map<String, Object> map = (Map<String, Object>) node;
        if (map.get("$ref") instanceof String ref) {
            if (!defs.containsKey(ref) || inlining.contains(ref)) return node;
            Set<String> next = new HashSet<>(inlining);
            next.add(ref);
            Object body = inlineDataRefs(defs.get(ref), defs, next);
            Map<String, Object> out = new LinkedHashMap<>();
            if (body instanceof Map<?, ?> b) out.putAll((Map<String, Object>) b);
            for (var e : map.entrySet()) if (!e.getKey().equals("$ref")) out.put(e.getKey(), e.getValue());
            return out;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (var e : map.entrySet()) out.put(e.getKey(), inlineDataRefs(e.getValue(), defs, inlining));
        return out;
    }
}
