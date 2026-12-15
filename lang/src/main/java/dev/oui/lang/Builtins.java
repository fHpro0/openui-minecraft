package dev.oui.lang;

import dev.oui.lang.Library.CallDef;
import dev.oui.lang.Library.Param;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Function;

/** Built-in functions and actions (language.md, sections 3.4 and 6.3). */
public final class Builtins {
    private Builtins() {}

    /** Parser-level action names to runtime step types. */
    public static final Map<String, String> ACTION_STEPS = Map.of(
        "Run", "run", "ToAssistant", "continue_conversation", "OpenUrl", "open_url", "Set", "set", "Reset", "reset");

    /** Names of the built-in action $defs every library has. */
    public static final Set<String> ACTION_DEFS = Set.of("ActionExpression", "OpenUrl", "ToAssistant");

    public static final Set<String> RESERVED = Set.of("Query", "Mutation");

    /** The base call registry: built-in functions, then built-in actions, then Action. */
    public static final Map<String, CallDef> CALLS;
    /** Eager built-in functions, applied to evaluated args. */
    public static final Map<String, Function<Map<String, Object>, Object>> FUNCTIONS = new LinkedHashMap<>();

    static {
        Map<String, CallDef> calls = new LinkedHashMap<>();
        fn(calls, "Count", a -> a.get("array") instanceof List<?> l ? (double) l.size() : 0.0, "array");
        fn(calls, "First", a -> a.get("array") instanceof List<?> l && !l.isEmpty() ? l.get(0) : null, "array");
        fn(calls, "Last", a -> a.get("array") instanceof List<?> l && !l.isEmpty() ? l.get(l.size() - 1) : null, "array");
        fn(calls, "Sum", a -> a.get("numbers") instanceof List<?> l ? sum(l) : 0.0, "numbers");
        fn(calls, "Avg", a -> a.get("numbers") instanceof List<?> l && !l.isEmpty() ? sum(l) / l.size() : 0.0, "numbers");
        fn(calls, "Min", a -> minMax(a.get("numbers"), true), "numbers");
        fn(calls, "Max", a -> minMax(a.get("numbers"), false), "numbers");
        fn(calls, "Sort", Builtins::sort, "array", "field", "direction");
        fn(calls, "Filter", Builtins::filter, "array", "field", "operator", "value");
        fn(calls, "Round", a -> {
            double d = a.get("decimals") != null ? Js.toNumber(a.get("decimals")) : 0;
            double factor = Math.pow(10, d);
            return elementwise(a.get("number"), n -> Js.round(n * factor) / factor);
        }, "number", "decimals");
        fn(calls, "Abs", a -> elementwise(a.get("number"), Math::abs), "number");
        fn(calls, "Floor", a -> elementwise(a.get("number"), Math::floor), "number");
        fn(calls, "Ceil", a -> elementwise(a.get("number"), Math::ceil), "number");
        calls.put("Each", new CallDef("function", params("array", "varName", "template"), true, true));

        calls.put("Run", new CallDef("action", params("ref"), true, true));
        calls.put("ToAssistant", new CallDef("action", params("message", "context"), true, false));
        calls.put("OpenUrl", new CallDef("action", params("url"), true, false));
        calls.put("Set", new CallDef("action", params("variable", "value"), true, true));
        calls.put("Reset", new CallDef("action", params("variable"), true, true));
        calls.put("Action", new CallDef("action", List.of(new Param("steps", true, false, null, null)), true, true));
        CALLS = Collections.unmodifiableMap(calls);
    }

    private static void fn(Map<String, CallDef> calls, String name, Function<Map<String, Object>, Object> f, String... params) {
        calls.put(name, new CallDef("function", params(params), true, false));
        FUNCTIONS.put(name, f);
    }

    private static List<Param> params(String... names) {
        List<Param> out = new ArrayList<>();
        for (String n : names) out.add(Param.plain(n));
        return out;
    }

    public static boolean isBuiltin(String name) { return CALLS.containsKey(name); }
    public static boolean isReserved(String name) { return RESERVED.contains(name); }

    /** True for a step call: a built-in action, Action, or one of the library's actions. */
    public static boolean isStep(String name) {
        CallDef d = CALLS.get(name);
        return d != null && d.isAction();
    }

    private static double sum(List<?> l) {
        double s = 0;
        for (Object o : l) s += Js.toNumber(o);
        return s;
    }

    private static Object minMax(Object v, boolean min) {
        if (!(v instanceof List<?> l) || l.isEmpty()) return 0.0;
        double acc = Js.toNumber(l.get(0));
        for (Object o : l) acc = min ? Math.min(acc, Js.toNumber(o)) : Math.max(acc, Js.toNumber(o));
        return acc;
    }

    private static Object elementwise(Object value, DoubleUnaryOperator f) {
        if (value instanceof List<?> l) {
            List<Object> out = new ArrayList<>(l.size());
            for (Object o : l) out.add(elementwise(o, f));
            return out;
        }
        return f.applyAsDouble(Js.toNumber(value));
    }

    /** A field path on an object: "customer.name". Missing gives null. */
    public static Object resolveField(Object obj, String path) {
        if (path == null || path.isEmpty() || obj == null) return null;
        Object cur = obj;
        for (String p : path.split("\\.", -1)) {
            if (cur == null) return null;
            cur = member(cur, p);
        }
        return cur;
    }

    /** {@code obj[key]} for a map, list or string (index as text, as in JavaScript). */
    public static Object member(Object obj, String key) {
        if (obj instanceof Map<?, ?> m) return m.get(key);
        if (obj instanceof List<?> l) {
            if (key.equals("length")) return (double) l.size();
            int i = index(key);
            return i < l.size() ? l.get(i) : null;
        }
        if (obj instanceof String s) {
            if (key.equals("length")) return (double) s.length();
            int i = index(key);
            return i < s.length() ? String.valueOf(s.charAt(i)) : null;
        }
        return null;
    }

    /** A canonical array index ("0", "12", not "01" or "+1"), or MAX_VALUE. */
    private static int index(String key) {
        if (key.isEmpty() || key.length() > 9 || (key.length() > 1 && key.charAt(0) == '0')) return Integer.MAX_VALUE;
        for (int i = 0; i < key.length(); i++) if (key.charAt(i) < '0' || key.charAt(i) > '9') return Integer.MAX_VALUE;
        return Integer.parseInt(key);
    }

    private static boolean isNumeric(Object v) {
        return v instanceof Number || (v instanceof String s && !s.isEmpty() && !Double.isNaN(Js.parseNumber(s)));
    }

    private static final Collator COLLATOR = Collator.getInstance(Locale.ROOT);

    private static Object sort(Map<String, Object> a) {
        if (!(a.get("array") instanceof List<?> list)) return a.get("array");
        String f = a.get("field") == null ? "" : Js.toStr(a.get("field"));
        boolean desc = a.get("direction") != null && Js.toStr(a.get("direction")).equals("desc");
        List<Object> out = new ArrayList<>(list);
        out.sort((x, y) -> { // List.sort is stable
            Object av = f.isEmpty() ? x : resolveField(x, f);
            Object bv = f.isEmpty() ? y : resolveField(y, f);
            int cmp;
            if (isNumeric(av) && isNumeric(bv)) cmp = Double.compare(Js.toNumber(av), Js.toNumber(bv));
            else cmp = COLLATOR.compare(av == null ? "" : Js.toStr(av), bv == null ? "" : Js.toStr(bv));
            return desc ? -cmp : cmp;
        });
        return out;
    }

    private static Object filter(Map<String, Object> a) {
        if (!(a.get("array") instanceof List<?> list)) return new ArrayList<>();
        String f = a.get("field") == null ? "" : Js.toStr(a.get("field"));
        String op = a.get("operator") == null ? "==" : Js.toStr(a.get("operator"));
        Object value = a.get("value");
        List<Object> out = new ArrayList<>();
        for (Object item : list) {
            Object v = f.isEmpty() ? item : resolveField(item, f);
            boolean keep = switch (op) {
                case "==" -> Js.looseEquals(v, value);
                case "!=" -> !Js.looseEquals(v, value);
                case ">" -> Js.toNumber(v) > Js.toNumber(value);
                case "<" -> Js.toNumber(v) < Js.toNumber(value);
                case ">=" -> Js.toNumber(v) >= Js.toNumber(value);
                case "<=" -> Js.toNumber(v) <= Js.toNumber(value);
                case "contains" -> (v == null ? "" : Js.toStr(v)).contains(value == null ? "" : Js.toStr(value));
                default -> false;
            };
            if (keep) out.add(item);
        }
        return out;
    }
}
