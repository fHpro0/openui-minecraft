package dev.oui.lang;

import dev.oui.lang.Library.CallDef;
import dev.oui.lang.Library.ComponentDef;
import dev.oui.lang.Library.Param;
import dev.oui.lang.Node.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Schema-aware lowering in one pass: resolves references, maps positional args to named props,
 * validates them against the library (language.md, section 8), and keeps runtime expressions as AST.
 */
public final class Materializer {

    /** A value that failed validation and has no default. */
    public static final Object INVALID = new Object() { public String toString() { return "INVALID"; } };
    /** "Leave this prop out". */
    public static final Object OMIT = new Object() { public String toString() { return "OMIT"; } };

    /** Per-parse state. */
    public static final class Ctx {
        final Map<String, Node> syms;
        final Library lib;
        final List<OuiError> errors;
        final List<String> unres;
        final Set<String> visited = new HashSet<>();
        final boolean partial;
        String currentStatementId;
        final Set<String> unreached;
        final Map<String, Object> memo = new HashMap<>();

        Ctx(Map<String, Node> syms, Library lib, List<OuiError> errors, List<String> unres, boolean partial,
            String currentStatementId, Set<String> unreached) {
            this.syms = syms;
            this.lib = lib;
            this.errors = errors;
            this.unres = unres;
            this.partial = partial;
            this.currentStatementId = currentStatementId;
            this.unreached = unreached;
        }

        /** A context for checking a runtime value against a schema (no parse state). */
        static Ctx forRuntime(Library lib) {
            return new Ctx(Map.of(), lib, new ArrayList<>(), new ArrayList<>(), false, null, null);
        }

        Map<String, CallDef> callDefs() { return lib != null ? lib.callDefs : Builtins.CALLS; }
    }

    private Materializer() {}

    // ── Issues ────────────────────────────────────────────────────────────

    static void issue(Ctx ctx, String component, String path, String code, String message, String hint, boolean warning) {
        ctx.errors.add(OuiError.parser(code, ctx.currentStatementId, component, path, message, hint, warning));
    }

    static void issue(Ctx ctx, String component, String path, String code, String message, String hint) {
        issue(ctx, component, path, code, message, hint, false);
    }

    static String signature(String name, List<Param> params) {
        StringBuilder sb = new StringBuilder(name).append('(');
        for (int i = 0; i < params.size(); i++) {
            Param p = params.get(i);
            if (i > 0) sb.append(", ");
            sb.append(p.name());
            if (p.required()) sb.append('*');
            String type = typeHint(p.schema());
            if (type != null) sb.append(": ").append(type);
        }
        return sb.append(')').toString();
    }

    private static String typeHint(Object schema) {
        if (!(schema instanceof Map<?, ?> s)) return null;
        if (s.get("$ref") instanceof String ref) return ref.substring(ref.lastIndexOf('/') + 1);
        if (s.get("enum") instanceof List<?> e) {
            List<String> parts = new ArrayList<>();
            for (Object o : e) parts.add(o instanceof String str ? "\"" + str + "\"" : Js.toStr(o));
            return String.join("|", parts);
        }
        return s.get("type") instanceof String t ? (t.equals("integer") ? "number" : t) : null;
    }

    private static String sigHint(String name, List<Param> params) {
        return "Signature: " + signature(name, params) + ". * marks required";
    }

    // ── References ────────────────────────────────────────────────────────

    static <R> R withStatement(Ctx ctx, String id, Supplier<R> fn) {
        String prev = ctx.currentStatementId;
        ctx.currentStatementId = id;
        try { return fn.get(); } finally { ctx.currentStatementId = prev; }
    }

    static Element withStatementId(Element el, String id) {
        if (el.statementId == null || el.statementId.equals(id)) {
            el.statementId = id;
            return el;
        }
        Element copy = el.copy();
        copy.statementId = id;
        return copy;
    }

    private static Object resolveRef(String name, Ctx ctx, boolean exprMode) {
        if (ctx.visited.contains(name) || !ctx.syms.containsKey(name)) {
            ctx.unres.add(name);
            return exprMode ? new Ph(name) : null;
        }
        Node target = ctx.syms.get(name);
        if (ctx.unreached != null) ctx.unreached.remove(name);
        if (target instanceof Comp c && Builtins.isReserved(c.name)) {
            return new RuntimeRef(name, c.name.equals("Mutation") ? "mutation" : "query");
        }
        String key = (exprMode ? "expr:" : "value:") + name;
        if (ctx.memo.containsKey(key)) return ctx.memo.get(key);
        ctx.visited.add(name);
        try {
            return withStatement(ctx, name, () -> {
                int before = ctx.unres.size();
                Object value = exprMode ? materializeExpr(target, ctx) : materializeValue(target, ctx);
                if (!exprMode && value instanceof Element el) value = withStatementId(el, name);
                if (ctx.unres.size() == before) ctx.memo.put(key, value);
                return value;
            });
        } finally {
            ctx.visited.remove(name);
        }
    }

    private static boolean isRuntimeCall(String name, Ctx ctx) {
        return ctx.callDefs().containsKey(name) || Builtins.isReserved(name);
    }

    // ── Calls ─────────────────────────────────────────────────────────────

    static Map<String, Node> nameArgs(List<Node> args, List<Param> params) {
        Map<String, Node> named = new LinkedHashMap<>();
        for (int i = 0; i < params.size() && i < args.size(); i++) named.put(params.get(i).name(), args.get(i));
        return named;
    }

    /** Check literal args of a library function or action; null when the call is invalid. */
    static Map<String, Node> mapCallArgs(String name, List<Node> args, CallDef def, Ctx ctx) {
        List<Param> params = def.params();
        if (args.size() > params.size()) {
            issue(ctx, name, "", "excess-args", name + " takes " + params.size() + " arg(s), got " + args.size()
                + " (" + (args.size() - params.size()) + " excess dropped)", sigHint(name, params));
        }
        Map<String, Node> mapped = nameArgs(args, params);
        boolean invalid = false;
        int errorsBefore = ctx.errors.size();
        for (Param p : params) {
            Node arg = mapped.get(p.name());
            Object lit = arg == null ? null : Node.literalValue(arg);
            if (lit == Node.NOT_LITERAL) continue;
            if (lit == null) {
                if (!p.required() || p.hasDefault()) continue;
                String code = arg != null ? "null-required" : "missing-required";
                issue(ctx, name, "/" + p.name(), code, (arg != null ? "required field \"/" + p.name() + "\" cannot be null"
                    : "missing required field \"/" + p.name() + "\""), sigHint(name, params));
                invalid = true;
                continue;
            }
            Object next = validate(lit, p.schema(), name, "/" + p.name(), ctx);
            if (next == INVALID) next = resolveInvalid(p.required(), p.hasDefault(), p.defaultValue());
            if (next == INVALID) invalid = true;
            else if (next == OMIT) mapped.remove(p.name());
            else if (next != lit) mapped.put(p.name(), Node.literal(next));
        }
        // An action never runs with a value the model did not write.
        if (def.isAction() && ctx.errors.size() > errorsBefore) invalid = true;
        return invalid ? null : mapped;
    }

    private static Node materializeCall(Comp node, Ctx ctx, Function<Node, Node> arg) {
        List<Node> args = new ArrayList<>();
        for (Node a : node.args) args.add(arg.apply(a));
        CallDef def = ctx.callDefs().get(node.name);
        if (def == null || def.lazy()) return node.with(args, node.mappedProps);
        Map<String, Node> mapped = def.builtin() ? nameArgs(args, def.params()) : mapCallArgs(node.name, args, def, ctx);
        if (mapped != null) return node.with(args, mapped);
        // An invalid action is an empty plan, a no-op.
        return def.isAction() ? new Comp("Action", List.of(new Arr(List.of()))) : Null.INSTANCE;
    }

    /** {@code @Each(arr, v, template)}: the loop variable is in scope inside the template. */
    private static Node materializeLazyBuiltin(Comp node, Ctx ctx, Set<String> scoped) {
        CallDef def = ctx.callDefs().get(node.name);
        if (def == null || !def.kind().equals("function") || !def.lazy() || node.args.size() < 3) return null;
        Node varArg = node.args.get(1);
        String varName = varArg instanceof Ref r ? r.n() : varArg instanceof Str s ? s.v() : null;
        if (varName == null) return null;
        Set<String> next = new HashSet<>(scoped);
        next.add(varName);
        List<Node> args = new ArrayList<>();
        for (int i = 0; i < node.args.size(); i++) {
            args.add(i == 1 ? node.args.get(i) : exprInternal(node.args.get(i), ctx, next));
        }
        return node.with(args, node.mappedProps);
    }

    // ── Expressions ───────────────────────────────────────────────────────

    public static Node materializeExpr(Node node, Ctx ctx) {
        return exprInternal(node, ctx, Set.of());
    }

    private static Node exprInternal(Node node, Ctx ctx, Set<String> scoped) {
        switch (node) {
            case Ref r -> { return scoped.contains(r.n()) ? r : (Node) resolveRef(r.n(), ctx, true); }
            case Comp c -> {
                if (c.fn && !isRuntimeCall(c.name, ctx)) {
                    issue(ctx, c.name, "", "unknown-function", "Unknown function \"@" + c.name
                        + "\": not a built-in or action step. The call evaluates to null", availableCalls(ctx));
                    return Null.INSTANCE;
                }
                Node lazy = materializeLazyBuiltin(c, ctx, scoped);
                if (lazy != null) return lazy;
                if (isRuntimeCall(c.name, ctx)) return materializeCall(c, ctx, a -> exprInternal(a, ctx, scoped));
                List<Node> args = new ArrayList<>();
                for (Node a : c.args) args.add(exprInternal(a, ctx, scoped));
                ComponentDef def = ctx.lib != null ? ctx.lib.components.get(c.name) : null;
                if (def != null) {
                    Map<String, Node> mapped = new LinkedHashMap<>();
                    for (int i = 0; i < def.params().size() && i < args.size(); i++) mapped.put(def.params().get(i).name(), args.get(i));
                    return c.with(args, mapped);
                }
                unknownComponent(ctx, c.name);
                return c.with(args, null);
            }
            case Arr a -> {
                List<Node> els = new ArrayList<>();
                for (Node e : a.els()) els.add(exprInternal(e, ctx, scoped));
                return new Arr(els);
            }
            case Obj o -> {
                List<Map.Entry<String, Node>> entries = new ArrayList<>();
                for (var e : o.entries()) entries.add(Map.entry(e.getKey(), exprInternal(e.getValue(), ctx, scoped)));
                return new Obj(entries);
            }
            case BinOp b -> { return new BinOp(b.op(), exprInternal(b.left(), ctx, scoped), exprInternal(b.right(), ctx, scoped)); }
            case UnaryOp u -> { return new UnaryOp(u.op(), exprInternal(u.operand(), ctx, scoped)); }
            case Ternary t -> {
                return new Ternary(exprInternal(t.cond(), ctx, scoped), exprInternal(t.then(), ctx, scoped),
                    exprInternal(t.otherwise(), ctx, scoped));
            }
            case Member m -> { return new Member(exprInternal(m.obj(), ctx, scoped), m.field()); }
            case Index i -> { return new Index(exprInternal(i.obj(), ctx, scoped), exprInternal(i.index(), ctx, scoped)); }
            case Assign a -> { return new Assign(a.target(), exprInternal(a.value(), ctx, scoped)); }
            default -> { return node; }
        }
    }

    private static void unknownComponent(Ctx ctx, String name) {
        String available = ctx.lib != null ? String.join(", ", ctx.lib.components.keySet()) : "";
        issue(ctx, name, "", "unknown-component", "Unknown component \"" + name + "\": not found in the library"
            + (available.isEmpty() ? "" : ". Available components: " + available), available.isEmpty() ? null : "Available: " + available);
    }

    private static String availableCalls(Ctx ctx) {
        List<String> names = new ArrayList<>();
        for (var e : ctx.callDefs().entrySet()) names.add("@" + e.getKey());
        return "Available: " + String.join(", ", names);
    }

    // ── Values ────────────────────────────────────────────────────────────

    public static boolean containsDynamic(Object v) {
        if (v == null) return false;
        if (v instanceof Node) return true;
        if (v instanceof List<?> l) {
            for (Object o : l) if (containsDynamic(o)) return true;
            return false;
        }
        if (v instanceof Element el) {
            if (el.hasDynamicProps != null) return el.hasDynamicProps;
            for (Object o : el.props.values()) if (containsDynamic(o)) return true;
            return false;
        }
        if (v instanceof Map<?, ?> m) {
            if (m.get("steps") instanceof List) return true; // data cannot pose as an action plan
            for (Object o : m.values()) if (containsDynamic(o)) return true;
        }
        return false;
    }

    /**
     * Materialize a statement value: an {@link Element} for components, AST for runtime expressions and calls,
     * plain values for literals, null for unresolved references.
     */
    public static Object materializeValue(Node node, Ctx ctx) {
        switch (node) {
            case Ref r -> { return resolveRef(r.n(), ctx, false); }
            case Str s -> { return s.v(); }
            case Num n -> { return n.v(); }
            case Bool b -> { return b.v(); }
            case Null x -> { return null; }
            case Ph p -> { return null; }
            case Arr a -> {
                List<Object> items = new ArrayList<>();
                for (Node e : a.els()) {
                    if (e instanceof Ph) continue;
                    Object value = materializeValue(e, ctx);
                    if (value == null && (e instanceof Comp || e instanceof Ref)) continue;
                    items.add(value);
                }
                return items;
            }
            case Obj o -> {
                Map<String, Object> out = new LinkedHashMap<>();
                for (var e : o.entries()) out.put(e.getKey(), materializeValue(e.getValue(), ctx));
                return out;
            }
            case Comp c -> { return materializeComp(c, ctx); }
            default -> { return Node.isRuntimeExpr(node) ? materializeExpr(node, ctx) : node; }
        }
    }

    private static Object materializeComp(Comp node, Ctx ctx) {
        String name = node.name;
        if (node.fn && !isRuntimeCall(name, ctx)) {
            issue(ctx, name, "", "unknown-function", "Unknown function \"@" + name
                + "\": not a built-in or action step. The call evaluates to null", availableCalls(ctx));
            return null;
        }
        if (Builtins.isReserved(name)) {
            issue(ctx, name, "", "inline-reserved", name + "() must be declared as a top-level statement, not used inline as a value",
                "Write it as its own statement: data = " + name + "(...)");
            return null;
        }
        if (isRuntimeCall(name, ctx)) {
            Node lazy = materializeLazyBuiltin(node, ctx, Set.of());
            if (lazy != null) return lazy;
            return materializeCall(node, ctx, a -> materializeExpr(a, ctx));
        }
        ComponentDef def = ctx.lib != null ? ctx.lib.components.get(name) : null;
        if (def == null) {
            unknownComponent(ctx, name);
            return null;
        }
        Map<String, Object> props = new LinkedHashMap<>();
        boolean drop = false;
        List<Param> params = def.params();
        for (int i = 0; i < params.size() && i < node.args.size(); i++) {
            Param p = params.get(i);
            Object value = materializeValue(node.args.get(i), ctx);
            props.put(p.name(), value);
            if (p.schema() == null) continue;
            Object next = validate(value, p.schema(), name, "/" + p.name(), ctx);
            if (next == INVALID) {
                next = resolveInvalid(p.required(), p.hasDefault(), p.defaultValue());
                if (next == INVALID) drop = true;
                else if (next == OMIT) props.remove(p.name());
            }
            if (next != INVALID && next != OMIT) props.put(p.name(), next);
        }
        if (node.args.size() > params.size()) {
            issue(ctx, name, "", "excess-args", name + " takes " + params.size() + " arg(s), got " + node.args.size()
                + " (" + (node.args.size() - params.size()) + " excess dropped)", sigHint(name, params));
        }
        List<Param> stillMissing = new ArrayList<>();
        for (Param p : params) {
            if (!p.required() || (props.containsKey(p.name()) && props.get(p.name()) != null)) continue;
            if (p.hasDefault()) props.put(p.name(), p.defaultValue());
            else stillMissing.add(p);
        }
        if (!stillMissing.isEmpty()) {
            for (Param p : stillMissing) {
                boolean present = props.containsKey(p.name());
                issue(ctx, name, "/" + p.name(), present ? "null-required" : "missing-required",
                    present ? "required field \"/" + p.name() + "\" cannot be null" : "missing required field \"/" + p.name() + "\"",
                    sigHint(name, params));
            }
            return null;
        }
        if (drop) return null;
        boolean dynamic = false;
        for (Object v : props.values()) if (containsDynamic(v)) { dynamic = true; break; }
        Element el = new Element(name, props);
        el.partial = ctx.partial;
        el.hasDynamicProps = dynamic;
        el.componentId = node.componentId;
        return el;
    }

    // ── Schema validation (language.md, sections 8.2 and 8.4) ──────────────

    static Object resolveInvalid(boolean required, boolean hasDefault, Object dflt) {
        if (hasDefault) return dflt;
        return required ? INVALID : OMIT;
    }

    private static String refName(Map<?, ?> s) {
        return s.get("$ref") instanceof String ref ? ref.substring(ref.lastIndexOf('/') + 1) : null;
    }

    private static boolean isComposite(Map<?, ?> s) {
        return s.containsKey("$ref") || s.containsKey("anyOf") || s.containsKey("oneOf") || s.containsKey("allOf");
    }

    private static List<String> slotRefNames(Map<?, ?> s) {
        Object opts = s.get("anyOf") != null ? s.get("anyOf") : s.get("oneOf");
        List<String> out = new ArrayList<>();
        if (opts instanceof List<?> l) { for (Object o : l) out.add(o instanceof Map<?, ?> m ? refName(m) : null); }
        else out.add(refName(s));
        return out;
    }

    private static boolean onlyComponentSlot(Map<?, ?> s, Ctx ctx) {
        List<String> names = slotRefNames(s);
        if (names.isEmpty()) return false;
        for (String n : names) if (n == null || ctx.lib == null || !ctx.lib.hasComponent(n)) return false;
        return true;
    }

    /** Equality for enum membership (numbers by value). */
    private static boolean sameValue(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) return x.doubleValue() == y.doubleValue();
        return a == null ? b == null : a.equals(b);
    }

    private static String json(Object v) {
        return v instanceof String s ? "\"" + s + "\"" : Js.toStr(v);
    }

    /**
     * Validate a materialized value against a JSON Schema fragment. Returns the value itself when nothing
     * changes, a cleaned copy when something does, or {@link #INVALID} (after reporting).
     */
    @SuppressWarnings("unchecked")
    public static Object validate(Object value, Object schema, String component, String path, Ctx ctx) {
        if (!(schema instanceof Map<?, ?> s)) return value;
        if (value == null) return null;
        if (value instanceof Node) return value; // runtime expressions resolve later
        if (value instanceof Element el) {
            if (isComposite(s)) return value;
            if (s.get("type") instanceof String || s.get("enum") instanceof List || s.containsKey("const")) {
                issue(ctx, component, path, "type-mismatch", "field \"" + path + "\" expects "
                    + (s.get("type") instanceof String t ? t : "a literal value") + " but got component \"" + el.typeName + "\"", null);
                return INVALID;
            }
            return value;
        }
        if (isComposite(s)) {
            if (!onlyComponentSlot(s, ctx)) return value;
            String actual = value instanceof List ? "array" : value instanceof Map ? "plain object" : Js.typeOf(value);
            issue(ctx, component, path, "type-mismatch", "field \"" + path + "\" expects " + String.join(" | ",
                slotRefNames(s).stream().map(String::valueOf).toList()) + " but got " + actual, null);
            return INVALID;
        }
        Object type = s.get("type");
        if ("object".equals(type)) return validateObject(value, (Map<String, Object>) s, component, path, ctx);
        if ("array".equals(type)) return validateArray(value, (Map<String, Object>) s, component, path, ctx);
        return validateLeaf(value, s, component, path, ctx) ? INVALID : value;
    }

    private static boolean validateLeaf(Object value, Map<?, ?> s, String component, String path, Ctx ctx) {
        List<?> enumValues = null;
        String expected = null;
        if (s.get("enum") instanceof List<?> e) enumValues = e;
        else if (s.containsKey("const")) enumValues = java.util.Collections.singletonList(s.get("const"));
        else if (s.get("type") instanceof String t) {
            expected = switch (t) {
                case "string" -> "string";
                case "number", "integer" -> "number";
                case "boolean" -> "boolean";
                default -> null;
            };
        }
        if (enumValues == null && expected == null) return false;
        if (enumValues != null && ctx.partial) return false;
        String actual = Js.typeOf(value);
        if (enumValues != null) {
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) return false;
            for (Object o : enumValues) if (sameValue(o, value)) return false;
            List<String> opts = new ArrayList<>();
            for (Object o : enumValues) opts.add(json(o));
            issue(ctx, component, path, "type-mismatch", "field \"" + path + "\" expects one of [" + String.join(", ", opts)
                + "] but got " + json(value), null);
            return true;
        }
        if (!expected.equals(actual)) {
            issue(ctx, component, path, "type-mismatch", "field \"" + path + "\" expects " + expected + " but got " + Js.jsType(value), null);
            return true;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static Object validateObject(Object value, Map<String, Object> s, String component, String path, Ctx ctx) {
        if (!(value instanceof Map<?, ?>)) {
            issue(ctx, component, path, "type-mismatch", "field \"" + path + "\" expects object but got " + Js.jsType(value), null);
            return INVALID;
        }
        Map<String, Object> obj = (Map<String, Object>) value;
        Map<String, Object> out = null;
        Map<String, Object> props = s.get("properties") instanceof Map<?, ?> p ? (Map<String, Object>) p : Map.of();
        List<Object> required = s.get("required") instanceof List<?> r ? (List<Object>) r : List.of();
        boolean invalid = false;
        if (!ctx.partial) {
            for (Object k : required) {
                String key = (String) k;
                boolean present = obj.containsKey(key);
                if (!present || obj.get(key) == null) {
                    if (props.get(key) instanceof Map<?, ?> sub && sub.containsKey("default")) {
                        if (out == null) out = new LinkedHashMap<>(obj);
                        out.put(key, sub.get("default"));
                        continue;
                    }
                    issue(ctx, component, path + "/" + key, present ? "null-required" : "missing-required",
                        present ? "required field \"" + path + "/" + key + "\" cannot be null" : "missing required field \"" + path + "/" + key + "\"", null);
                    invalid = true;
                }
            }
        }
        for (var e : props.entrySet()) {
            String key = e.getKey();
            if (!obj.containsKey(key)) continue;
            Object sub = e.getValue();
            Object cur = obj.get(key);
            Object next = validate(cur, sub, component, path + "/" + key, ctx);
            if (next == INVALID) {
                boolean hasDefault = sub instanceof Map<?, ?> m && m.containsKey("default");
                next = resolveInvalid(required.contains(key), hasDefault, hasDefault ? ((Map<?, ?>) sub).get("default") : null);
                if (next == INVALID) { invalid = true; continue; }
            }
            if (next == cur) continue;
            if (out == null) out = new LinkedHashMap<>(obj);
            if (next == OMIT) out.remove(key);
            else out.put(key, next);
        }
        return invalid ? INVALID : (out != null ? out : obj);
    }

    private static Object validateArray(Object value, Map<String, Object> s, String component, String path, Ctx ctx) {
        if (!(value instanceof List<?> list)) {
            issue(ctx, component, path, "type-mismatch", "field \"" + path + "\" expects array but got " + Js.jsType(value), null);
            return INVALID;
        }
        if (!(s.get("items") instanceof Map<?, ?> items)) return value;
        List<Object> out = null;
        for (int i = 0; i < list.size(); i++) {
            Object cur = list.get(i);
            Object next = validate(cur, items, component, path + "/" + i, ctx);
            if (next != cur && out == null) out = new ArrayList<>(list.subList(0, i));
            if (out != null && next != INVALID) out.add(next);
        }
        return out != null ? out : value;
    }
}
