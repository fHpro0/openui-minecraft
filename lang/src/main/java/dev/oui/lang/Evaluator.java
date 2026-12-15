package dev.oui.lang;

import dev.oui.lang.Library.CallDef;
import dev.oui.lang.Library.ComponentDef;
import dev.oui.lang.Library.FunctionDef;
import dev.oui.lang.Library.Param;
import dev.oui.lang.Node.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/** Resolves AST to runtime values (language.md, sections 3, 5 and 6). */
public final class Evaluator {
    private Evaluator() {}

    /** Where evaluation reads state and references. */
    public static final class Context {
        public Function<String, Object> getState = n -> null;
        public Function<String, Object> resolveRef = n -> null;
        public Map<String, Object> extraScope;
        /** Library functions with implementations; null when none may run. */
        public Map<String, FunctionDef> functions;
        /** Custom action schemas; null when none. */
        public Map<String, Map<String, Object>> actions;
        public Library lib;
        public Consumer<String> reportError;

        public Context copy() {
            Context c = new Context();
            c.getState = getState;
            c.resolveRef = resolveRef;
            c.extraScope = extraScope;
            c.functions = functions;
            c.actions = actions;
            c.lib = lib;
            c.reportError = reportError;
            return c;
        }
    }

    /** A two-way binding: the prop shows {@code target}'s value and writes user changes back to it. */
    public record Binding(String target, Node expr) {}

    /** A custom-action step made by a real call (data cannot pose as one). */
    static final class RealStep extends LinkedHashMap<String, Object> {}

    // ── Plans ─────────────────────────────────────────────────────────────

    public static Map<String, Object> plan(List<Map<String, Object>> steps) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("steps", steps);
        return p;
    }

    public static boolean isPlan(Object v) {
        return v instanceof Map<?, ?> m && m.get("steps") instanceof List;
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> steps(Object plan) {
        return (List<Map<String, Object>>) ((Map<?, ?>) plan).get("steps");
    }

    /** Drop the custom steps no real call made. */
    @SuppressWarnings("unchecked")
    static Object ownSteps(Object plan) {
        List<Object> steps = (List<Object>) ((Map<?, ?>) plan).get("steps");
        boolean all = true;
        for (Object s : steps) if (!own(s)) { all = false; break; }
        if (all) return plan;
        List<Map<String, Object>> kept = new ArrayList<>();
        for (Object s : steps) if (own(s)) kept.add((Map<String, Object>) s);
        Map<String, Object> copy = new LinkedHashMap<>((Map<String, Object>) plan);
        copy.put("steps", kept);
        return copy;
    }

    private static boolean own(Object s) {
        return !(s instanceof Map<?, ?> m) || !"custom_action".equals(m.get("type")) || s instanceof RealStep;
    }

    @SuppressWarnings("unchecked")
    private static Object flattenPlans(List<?> values) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object v : values) {
            if (isPlan(v)) out.addAll(steps(v));
            else if (v instanceof Map<?, ?> m && m.containsKey("type")) out.add((Map<String, Object>) m);
        }
        return ownSteps(plan(out));
    }

    // ── Evaluation ────────────────────────────────────────────────────────

    public static Object evaluate(Node node, Context ctx) {
        return evaluate(node, ctx, false);
    }

    /** @param schemaAware evaluate nested elements and bindings with the library's bindable props */
    public static Object evaluate(Node node, Context ctx, boolean schemaAware) {
        switch (node) {
            case Str s -> { return s.v(); }
            case Num n -> { return n.v(); }
            case Bool b -> { return b.v(); }
            case Null x -> { return null; }
            case Ph p -> { return null; }
            case StateRef s -> {
                Object scoped = ctx.extraScope != null ? ctx.extraScope.get(s.n()) : null;
                return scoped != null ? scoped : ctx.getState.apply(s.n());
            }
            case Ref r -> { return ctx.resolveRef.apply(r.n()); }
            case RuntimeRef r -> { return ctx.resolveRef.apply(r.n()); }
            case Arr a -> {
                List<Object> out = new ArrayList<>();
                for (Node e : a.els()) out.add(evaluate(e, ctx));
                return out;
            }
            case Obj o -> {
                Map<String, Object> out = new LinkedHashMap<>();
                for (var e : o.entries()) out.put(e.getKey(), evaluate(e.getValue(), ctx));
                return out;
            }
            case Comp c -> { return evaluateComp(c, ctx, schemaAware); }
            case BinOp b -> { return binOp(b, ctx); }
            case UnaryOp u -> {
                if (u.op().equals("!")) return !Js.truthy(evaluate(u.operand(), ctx));
                if (u.op().equals("-")) return -Js.toNumber(evaluate(u.operand(), ctx));
                return null;
            }
            case Ternary t -> { return Js.truthy(evaluate(t.cond(), ctx)) ? evaluate(t.then(), ctx) : evaluate(t.otherwise(), ctx); }
            case Member m -> {
                Object obj = evaluate(m.obj(), ctx);
                if (obj == null) return null;
                if (obj instanceof List<?> list) {
                    if (m.field().equals("length")) return (double) list.size();
                    List<Object> out = new ArrayList<>();
                    for (Object item : list) out.add(item == null ? null : Builtins.member(item, m.field()));
                    return out;
                }
                return Builtins.member(obj, m.field());
            }
            case Index i -> {
                Object obj = evaluate(i.obj(), ctx);
                Object idx = evaluate(i.index(), ctx);
                if (obj == null || idx == null) return null;
                if (obj instanceof List<?> list) {
                    double d = Js.toNumber(idx);
                    if (d != Math.floor(d) || d < 0 || d >= list.size()) return null;
                    return list.get((int) d);
                }
                return Builtins.member(obj, Js.toStr(idx));
            }
            case Assign a -> { return new Binding(a.target(), a.value()); }
        }
    }

    private static Object binOp(BinOp b, Context ctx) {
        if (b.op().equals("&&")) {
            Object l = evaluate(b.left(), ctx);
            return Js.truthy(l) ? evaluate(b.right(), ctx) : l;
        }
        if (b.op().equals("||")) {
            Object l = evaluate(b.left(), ctx);
            return Js.truthy(l) ? l : evaluate(b.right(), ctx);
        }
        Object l = evaluate(b.left(), ctx), r = evaluate(b.right(), ctx);
        return switch (b.op()) {
            case "+" -> (l instanceof String || r instanceof String)
                ? (l == null ? "" : Js.toStr(l)) + (r == null ? "" : Js.toStr(r))
                : Js.toNumber(l) + Js.toNumber(r);
            case "-" -> Js.toNumber(l) - Js.toNumber(r);
            case "*" -> Js.toNumber(l) * Js.toNumber(r);
            case "/" -> Js.toNumber(r) == 0 ? 0.0 : Js.toNumber(l) / Js.toNumber(r);
            case "%" -> Js.toNumber(r) == 0 ? 0.0 : Js.toNumber(l) % Js.toNumber(r);
            case "==" -> Js.looseEquals(l, r);
            case "!=" -> !Js.looseEquals(l, r);
            case ">" -> Js.toNumber(l) > Js.toNumber(r);
            case "<" -> Js.toNumber(l) < Js.toNumber(r);
            case ">=" -> Js.toNumber(l) >= Js.toNumber(r);
            case "<=" -> Js.toNumber(l) <= Js.toNumber(r);
            default -> null;
        };
    }

    private static Object evaluateComp(Comp c, Context ctx, boolean schemaAware) {
        var builtin = Builtins.FUNCTIONS.get(c.name);
        if (builtin != null) return builtin.apply(evaluateArgs(c, ctx, Builtins.CALLS.get(c.name).params()));
        if (c.name.equals("Each")) return evaluateEach(c.args, ctx, schemaAware);
        if (Builtins.isStep(c.name)) return evaluateActionCall(c, ctx);
        if (ctx.functions != null && ctx.functions.containsKey(c.name)) return callFunction(c.name, ctx.functions.get(c.name), c, ctx);
        if (ctx.actions != null && ctx.actions.containsKey(c.name)) return customAction(c, ctx);
        if (c.mappedProps != null) {
            ComponentDef def = schemaAware && ctx.lib != null ? ctx.lib.components.get(c.name) : null;
            Map<String, Object> props = new LinkedHashMap<>();
            for (var e : c.mappedProps.entrySet()) {
                Node val = e.getValue();
                boolean bindable = def != null && def.bindable().contains(e.getKey());
                if (val instanceof StateRef s && bindable) props.put(e.getKey(), new Binding(s.n(), new StateRef("$value")));
                else if (val instanceof StateRef s) props.put(e.getKey(), schemaAware ? ctx.getState.apply(s.n()) : val);
                else props.put(e.getKey(), evaluate(val, ctx, schemaAware));
            }
            Element el = new Element(c.name, props);
            el.hasDynamicProps = true;
            el.componentId = c.componentId;
            if (schemaAware) {
                for (var e : props.entrySet()) {
                    if (e.getValue() instanceof Element child) e.setValue(evaluateElementInline(child, ctx));
                    else if (e.getValue() instanceof List<?> list) {
                        List<Object> out = new ArrayList<>();
                        for (Object item : list) out.add(item instanceof Element ce ? evaluateElementInline(ce, ctx) : item);
                        e.setValue(out);
                    }
                }
            }
            return el;
        }
        return null;
    }

    private static Map<String, Object> evaluateArgs(Comp c, Context ctx, List<Param> params) {
        Map<String, Node> named = c.mappedProps != null ? c.mappedProps : Materializer.nameArgs(c.args, params);
        Map<String, Object> args = new LinkedHashMap<>();
        for (var e : named.entrySet()) args.put(e.getKey(), evaluate(e.getValue(), ctx));
        return args;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> callArgs(Comp c, Context ctx, Map<String, Object> paramsSchema) {
        Map<String, Object> props = (Map<String, Object>) paramsSchema.getOrDefault("properties", Map.of());
        List<Object> required = (List<Object>) paramsSchema.getOrDefault("required", List.of());
        List<Param> params = new ArrayList<>();
        for (String k : props.keySet()) params.add(Param.plain(k));
        Map<String, Object> args = evaluateArgs(c, ctx, params);
        args.entrySet().removeIf(e -> e.getValue() == null && !required.contains(e.getKey()));
        return args;
    }

    @SuppressWarnings("unchecked")
    private static boolean missesRequired(Map<String, Object> args, Map<String, Object> paramsSchema) {
        Map<String, Object> props = (Map<String, Object>) paramsSchema.getOrDefault("properties", Map.of());
        for (Object k : (List<Object>) paramsSchema.getOrDefault("required", List.of())) {
            boolean hasDefault = props.get(k) instanceof Map<?, ?> m && m.containsKey("default");
            if (args.get(k) == null && !hasDefault) return true;
        }
        return false;
    }

    private static Object checkValue(Object value, Object schema, String name, String path, Context ctx, boolean strict) {
        Materializer.Ctx mctx = Materializer.Ctx.forRuntime(ctx.lib);
        Object checked = Materializer.validate(value, schema, name, path, mctx);
        for (OuiError e : mctx.errors) if (ctx.reportError != null) ctx.reportError.accept("@" + name + ": " + e.message());
        return strict && !mctx.errors.isEmpty() ? Materializer.INVALID : checked;
    }

    @SuppressWarnings("unchecked")
    private static Object callFunction(String name, FunctionDef def, Comp c, Context ctx) {
        Map<String, Object> raw = callArgs(c, ctx, def.params());
        if (missesRequired(raw, def.params())) return null;
        Object args = checkValue(raw, def.params(), name, "", ctx, false);
        if (args == Materializer.INVALID) return null;
        Object result;
        try {
            result = def.fn().apply((Map<String, Object>) args);
        } catch (Exception e) {
            if (ctx.reportError != null) ctx.reportError.accept("@" + name + " threw: " + e.getMessage());
            return null;
        }
        if (def.returns() == null) return result;
        Object checked = checkValue(result, def.returns(), name, "/returns", ctx, false);
        return checked == Materializer.INVALID ? null : checked;
    }

    @SuppressWarnings("unchecked")
    private static Object customAction(Comp c, Context ctx) {
        Map<String, Object> def = ctx.actions.get(c.name);
        Map<String, Object> params = (Map<String, Object>) def.getOrDefault("params", Map.of());
        Map<String, Object> args = callArgs(c, ctx, params);
        if (missesRequired(args, params)) return plan(new ArrayList<>());
        Object checked = checkValue(args, params, c.name, "", ctx, true);
        if (checked == Materializer.INVALID) return plan(new ArrayList<>());
        RealStep step = new RealStep();
        step.put("type", "custom_action");
        step.put("name", c.name);
        step.put("params", checked);
        List<Map<String, Object>> steps = new ArrayList<>();
        steps.add(step);
        return plan(steps);
    }

    private static Object evaluateActionCall(Comp c, Context ctx) {
        if (c.name.equals("Action")) {
            Object list = c.args.isEmpty() ? List.of() : evaluate(c.args.get(0), ctx);
            return flattenPlans(list instanceof List<?> l ? l : List.of());
        }
        Map<String, Object> step = null;
        switch (c.name) {
            case "ToAssistant" -> {
                Map<String, Object> a = evaluateArgs(c, ctx, Builtins.CALLS.get("ToAssistant").params());
                step = new LinkedHashMap<>();
                step.put("type", "continue_conversation");
                step.put("message", a.get("message") == null ? "" : Js.toStr(a.get("message")));
                if (a.get("context") != null) step.put("context", a.get("context"));
            }
            case "OpenUrl" -> {
                Map<String, Object> a = evaluateArgs(c, ctx, Builtins.CALLS.get("OpenUrl").params());
                step = new LinkedHashMap<>();
                step.put("type", "open_url");
                step.put("url", a.get("url") == null ? "" : Js.toStr(a.get("url")));
            }
            case "Run" -> {
                if (!c.args.isEmpty() && c.args.get(0) instanceof RuntimeRef r) {
                    step = new LinkedHashMap<>();
                    step.put("type", "run");
                    step.put("statementId", r.n());
                    step.put("refType", r.refType());
                }
            }
            case "Set" -> {
                if (c.args.size() >= 2 && c.args.get(0) instanceof StateRef s) {
                    step = new LinkedHashMap<>();
                    step.put("type", "set");
                    step.put("target", s.n());
                    step.put("valueAST", c.args.get(1));
                }
            }
            case "Reset" -> {
                List<String> targets = new ArrayList<>();
                for (Node a : c.args) if (a instanceof StateRef s) targets.add(s.n());
                if (!targets.isEmpty()) {
                    step = new LinkedHashMap<>();
                    step.put("type", "reset");
                    step.put("targets", targets);
                }
            }
            default -> {}
        }
        List<Map<String, Object>> steps = new ArrayList<>();
        if (step != null) steps.add(step);
        return plan(steps);
    }

    // ── @Each ─────────────────────────────────────────────────────────────

    private static Object evaluateEach(List<Node> args, Context ctx, boolean schemaAware) {
        if (args.size() < 3) return new ArrayList<>();
        Object arr = evaluate(args.get(0), ctx);
        if (!(arr instanceof List<?> list)) return new ArrayList<>();
        String varName = args.get(1) instanceof Ref r ? r.n() : args.get(1) instanceof Str s ? s.v() : null;
        if (varName == null) return new ArrayList<>();
        Node template = args.get(2);
        List<Object> out = new ArrayList<>();
        for (Object item : list) {
            Node substituted = substituteRef(template, varName, item);
            Context child = ctx.copy();
            Function<String, Object> parent = ctx.resolveRef;
            child.resolveRef = n -> n.equals(varName) ? item : parent.apply(n);
            Object result = evaluate(substituted, child, schemaAware);
            out.add(schemaAware && result instanceof Element el ? evaluateElementInline(el, child) : result);
        }
        return out;
    }

    /** Put the loop element into the template before any deferred evaluation (actions capture it). */
    private static Node substituteRef(Node node, String var, Object value) {
        switch (node) {
            case Ref r -> { return r.n().equals(var) ? Node.literal(value) : r; }
            case Member m -> {
                Node obj = substituteRef(m.obj(), var, value);
                if (obj instanceof Obj o) {
                    for (var e : o.entries()) if (e.getKey().equals(m.field())) return e.getValue();
                }
                return new Member(obj, m.field());
            }
            case Index i -> { return new Index(substituteRef(i.obj(), var, value), substituteRef(i.index(), var, value)); }
            case BinOp b -> { return new BinOp(b.op(), substituteRef(b.left(), var, value), substituteRef(b.right(), var, value)); }
            case UnaryOp u -> { return new UnaryOp(u.op(), substituteRef(u.operand(), var, value)); }
            case Ternary t -> {
                return new Ternary(substituteRef(t.cond(), var, value), substituteRef(t.then(), var, value),
                    substituteRef(t.otherwise(), var, value));
            }
            case Arr a -> {
                List<Node> els = new ArrayList<>();
                for (Node e : a.els()) els.add(substituteRef(e, var, value));
                return new Arr(els);
            }
            case Obj o -> {
                List<Map.Entry<String, Node>> entries = new ArrayList<>();
                for (var e : o.entries()) entries.add(Map.entry(e.getKey(), substituteRef(e.getValue(), var, value)));
                return new Obj(entries);
            }
            case Comp c -> {
                List<Node> args = new ArrayList<>();
                for (Node a : c.args) args.add(substituteRef(a, var, value));
                Map<String, Node> mapped = null;
                if (c.mappedProps != null) {
                    mapped = new LinkedHashMap<>();
                    for (var e : c.mappedProps.entrySet()) mapped.put(e.getKey(), substituteRef(e.getValue(), var, value));
                }
                return c.with(args, mapped);
            }
            case Assign a -> { return new Assign(a.target(), substituteRef(a.value(), var, value)); }
            default -> { return node; }
        }
    }

    // ── Element props ─────────────────────────────────────────────────────

    private static boolean bindable(Context ctx, String type, String prop) {
        if (ctx.lib == null) return false;
        ComponentDef def = ctx.lib.components.get(type);
        return def != null && def.bindable().contains(prop);
    }

    private static Element evaluateElementInline(Element el, Context ctx) {
        if (Boolean.FALSE.equals(el.hasDynamicProps)) return el;
        Map<String, Object> out = new LinkedHashMap<>();
        for (var e : el.props.entrySet()) {
            boolean b = bindable(ctx, el.typeName, e.getKey());
            out.put(e.getKey(), propCore(e.getValue(), ctx, b, x -> evaluateElementInline(x, ctx)));
        }
        return el.withProps(out);
    }

    /** Evaluate a prop value; an action plan read from data loses its custom steps. */
    static Object propCore(Object value, Context ctx, boolean bindable, Function<Element, Element> recurseElement) {
        Object result = propValue(value, ctx, bindable, recurseElement);
        return isPlan(result) ? ownSteps(result) : result;
    }

    @SuppressWarnings("unchecked")
    private static Object propValue(Object value, Context ctx, boolean bindable, Function<Element, Element> recurseElement) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) return value;
        if (value instanceof Binding b) return bindable ? b : ctx.getState.apply(b.target());
        if (value instanceof Node node) {
            if (node instanceof StateRef s && bindable) return new Binding(s.n(), new StateRef("$value"));
            Object result = evaluate(node, ctx, true);
            if (result instanceof Element el) return recurseElement.apply(el);
            if (result instanceof List<?> list) {
                List<Object> out = new ArrayList<>();
                for (Object item : list) out.add(item instanceof Element el ? recurseElement.apply(el) : item);
                return out;
            }
            if (result instanceof Binding b && !bindable) return ctx.getState.apply(b.target());
            return result;
        }
        if (value instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            for (Object v : list) out.add(propCore(v, ctx, bindable, recurseElement));
            return out;
        }
        if (value instanceof Element el) return recurseElement.apply(el);
        if (isPlan(value)) return value;
        if (value instanceof Map<?, ?> m) {
            boolean nested = false;
            for (Object v : m.values()) if (v != null && !(v instanceof String || v instanceof Number || v instanceof Boolean)) { nested = true; break; }
            if (!nested) return value;
            Map<String, Object> out = new LinkedHashMap<>();
            for (var e : ((Map<String, Object>) m).entrySet()) out.put(e.getKey(), propCore(e.getValue(), ctx, bindable, recurseElement));
            return out;
        }
        return value;
    }

    /** Evaluate every prop of an element tree; a throwing prop keeps its raw value and reports. */
    public static Element evaluateElementProps(Element el, Context ctx, List<OuiError> errors) {
        if (Boolean.FALSE.equals(el.hasDynamicProps)) return el;
        Map<String, Object> out = new LinkedHashMap<>();
        String[] key = {""};
        Context propCtx = ctx;
        if (ctx.functions != null || ctx.actions != null) {
            propCtx = ctx.copy();
            propCtx.reportError = msg -> errors.add(OuiError.runtime("runtime-error", el.statementId, el.typeName,
                "Evaluating prop \"" + key[0] + "\" on " + el.typeName + " failed: " + msg, "Check the expression used for prop \"" + key[0] + "\""));
        }
        Context pc = propCtx;
        for (var e : el.props.entrySet()) {
            key[0] = e.getKey();
            try {
                out.put(e.getKey(), propCore(e.getValue(), pc, bindable(ctx, el.typeName, e.getKey()), x -> evaluateElementProps(x, ctx, errors)));
            } catch (RuntimeException | StackOverflowError ex) {
                out.put(e.getKey(), null); // section 8.2: the prop whose evaluation threw becomes null
                errors.add(OuiError.runtime("runtime-error", el.statementId, el.typeName,
                    "Evaluating prop \"" + e.getKey() + "\" on " + el.typeName + " failed: " + ex, "Check the expression used for prop \"" + e.getKey() + "\""));
            }
        }
        return el.withProps(out);
    }

    /** Evaluate the entry: {@code root}, or the component a runtime entry picks. Null when nothing renders. */
    public static Element evaluateRoot(ParseResult result, Context ctx, List<OuiError> errors) {
        if (result.root() != null) return evaluateElementProps(result.root(), ctx, errors);
        if (result.rootExpression() == null) return null;
        Object value;
        try {
            value = evaluate(result.rootExpression(), ctx, true);
        } catch (RuntimeException | StackOverflowError ex) {
            errors.add(OuiError.runtime("runtime-error", "root", null, "Evaluating root failed: " + ex, null));
            return null;
        }
        if (value instanceof Element el) return evaluateElementProps(el, ctx, errors);
        errors.add(OuiError.runtime("no-root", "root", null, "root does not evaluate to a component", null));
        return null;
    }

    /** True when every call in the expression is a built-in function such as @Count or @Round. */
    static boolean onlyBuiltinFunctions(Node node) {
        boolean[] ok = {true};
        Node.walk(node, n -> {
            if (n instanceof Comp c) {
                CallDef d = Builtins.CALLS.get(c.name);
                if (d == null || !d.kind().equals("function")) ok[0] = false;
            }
        });
        return ok[0];
    }
}
