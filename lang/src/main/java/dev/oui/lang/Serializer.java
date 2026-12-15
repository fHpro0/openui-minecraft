package dev.oui.lang;

import dev.oui.lang.Library.CallDef;
import dev.oui.lang.Library.ComponentDef;
import dev.oui.lang.Library.Param;
import dev.oui.lang.Node.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Serializes a rendered tree back to OpenUI Lang (language.md, section 9.2). */
public final class Serializer {
    private Serializer() {}

    private static final Map<String, Integer> PRECEDENCE = Map.ofEntries(
        Map.entry("||", 2), Map.entry("&&", 3), Map.entry("==", 4), Map.entry("!=", 4), Map.entry(">", 5),
        Map.entry("<", 5), Map.entry(">=", 5), Map.entry("<=", 5), Map.entry("+", 6), Map.entry("-", 6),
        Map.entry("*", 7), Map.entry("/", 7), Map.entry("%", 7));
    /** A key that parses back as itself unquoted: not a $name (the $ is dropped) and not a keyword. */
    private static final Pattern NAME = Pattern.compile("^(?!(?:true|false|null)$)[A-Za-z_]\\w*$");

    public static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }

    public static String ast(Node node, Map<String, CallDef> calls) {
        return switch (node) {
            case Str s -> quote(s.v());
            case Num n -> Js.numberToString(n.v());
            case Bool b -> b.v() ? "true" : "false";
            case Null x -> "null";
            case Ph p -> p.n();
            case StateRef s -> s.n();
            case RuntimeRef r -> r.n();
            case Ref r -> r.n();
            case Arr a -> {
                List<String> els = new ArrayList<>();
                for (Node e : a.els()) els.add(ast(e, calls));
                yield "[" + String.join(", ", els) + "]";
            }
            case Obj o -> {
                List<String> parts = new ArrayList<>();
                for (var e : o.entries()) parts.add((NAME.matcher(e.getKey()).matches() ? e.getKey() : quote(e.getKey())) + ": " + ast(e.getValue(), calls));
                yield "{" + String.join(", ", parts) + "}";
            }
            case BinOp b -> {
                int prec = PRECEDENCE.getOrDefault(b.op(), 0);
                yield operand(b.left(), prec, calls) + " " + b.op() + " " + operand(b.right(), prec + 1, calls);
            }
            case UnaryOp u -> u.op() + operand(u.operand(), 8, calls);
            case Ternary t -> operand(t.cond(), 2, calls) + " ? " + operand(t.then(), 2, calls) + " : " + operand(t.otherwise(), 2, calls);
            case Member m -> operand(m.obj(), 9, calls) + "." + m.field();
            case Index i -> operand(i.obj(), 9, calls) + "[" + ast(i.index(), calls) + "]";
            case Assign a -> a.target() + " = " + ast(a.value(), calls);
            case Comp c -> {
                List<String> args = new ArrayList<>();
                for (Node a : c.args) args.add(ast(a, calls));
                String prefix = calls.containsKey(c.name) && !c.name.equals("Action") ? "@" : "";
                yield prefix + c.name + "(" + String.join(", ", args) + ")";
            }
        };
    }

    private static String operand(Node node, int min, Map<String, CallDef> calls) {
        String inner = ast(node, calls);
        int prec = node instanceof Ternary ? 1 : node instanceof BinOp b ? PRECEDENCE.getOrDefault(b.op(), 0) : node instanceof UnaryOp ? 8 : 10;
        return prec < min ? "(" + inner + ")" : inner;
    }

    private static final class Collector {
        final Map<String, String> statements = new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static String value(Object v, Library lib, Collector col) {
        if (v == null) return "null";
        if (v instanceof String s) return quote(s);
        if (v instanceof Number n) return Js.numberToString(n.doubleValue());
        if (v instanceof Boolean b) return b ? "true" : "false";
        if (v instanceof Element el) return element(el, lib, col);
        if (v instanceof Node n) return ast(n, lib.callDefs);
        if (v instanceof Evaluator.Binding b) return b.target();
        if (Evaluator.isPlan(v)) return plan(Evaluator.steps(v), lib, col);
        if (v instanceof List<?> l) {
            List<String> items = new ArrayList<>();
            for (Object o : l) items.add(value(o, lib, col));
            return "[" + String.join(", ", items) + "]";
        }
        if (v instanceof Map<?, ?> m) {
            List<String> parts = new ArrayList<>();
            for (var e : ((Map<String, Object>) m).entrySet()) {
                parts.add((NAME.matcher(e.getKey()).matches() ? e.getKey() : quote(e.getKey())) + ": " + value(e.getValue(), lib, col));
            }
            return "{" + String.join(", ", parts) + "}";
        }
        return "null";
    }

    @SuppressWarnings("unchecked")
    private static String plan(List<Map<String, Object>> steps, Library lib, Collector col) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> s : steps) {
            String type = (String) s.get("type");
            out.add(switch (type) {
                case "continue_conversation" -> "@ToAssistant(" + quote(Js.toStr(s.get("message")))
                    + (s.containsKey("context") ? ", " + value(s.get("context"), lib, col) : "") + ")";
                case "open_url" -> "@OpenUrl(" + quote(Js.toStr(s.get("url"))) + ")";
                case "set" -> "@Set(" + s.get("target") + ", " + ast((Node) s.get("valueAST"), lib.callDefs) + ")";
                case "reset" -> "@Reset(" + String.join(", ", (List<String>) s.get("targets")) + ")";
                case "run" -> "@Run(" + s.get("statementId") + ")";
                case "custom_action" -> {
                    String name = (String) s.get("name");
                    Map<String, Object> params = (Map<String, Object>) s.get("params");
                    CallDef def = lib.callDefs.get(name);
                    List<String> args = new ArrayList<>();
                    if (def != null) for (Param p : def.params()) args.add(value(params.get(p.name()), lib, col));
                    yield "@" + name + "(" + String.join(", ", args) + ")";
                }
                default -> "null";
            });
        }
        return out.size() == 1 ? out.get(0) : "Action([" + String.join(", ", out) + "])";
    }

    private static String element(Element el, Library lib, Collector col) {
        if (el.statementId != null) {
            if (!col.statements.containsKey(el.statementId)) {
                String expr = elementExpr(el, lib, col); // children register first
                col.statements.putIfAbsent(el.statementId, el.statementId + " = " + expr);
            }
            return el.statementId;
        }
        return elementExpr(el, lib, col);
    }

    private static String elementExpr(Element el, Library lib, Collector col) {
        ComponentDef def = lib.components.get(el.typeName);
        List<String> args = new ArrayList<>();
        if (def == null) {
            for (Object v : el.props.values()) args.add(value(v, lib, col));
            return el.typeName + "(" + String.join(", ", args) + ")";
        }
        for (Param p : def.params()) args.add(value(el.props.get(p.name()), lib, col));
        while (!args.isEmpty() && args.get(args.size() - 1).equals("null") && !def.params().get(args.size() - 1).required()) {
            args.remove(args.size() - 1);
        }
        return el.typeName + "(" + String.join(", ", args) + ")";
    }

    /** A tree to source: the entry statement first, then every other named component. */
    public static String toSource(Element tree, Library lib, Map<String, Object> state) {
        Collector col = new Collector();
        String rootExpr = elementExpr(tree, lib, col);
        String rootId = tree.statementId != null ? tree.statementId : "root";
        List<String> lines = new ArrayList<>();
        lines.add(rootId + " = " + rootExpr);
        for (var e : col.statements.entrySet()) if (!e.getKey().equals(rootId) && e.getValue() != null) lines.add(e.getValue());
        if (state != null) {
            for (var e : state.entrySet()) if (e.getValue() != null) lines.add(e.getKey() + " = " + value(e.getValue(), lib, col));
        }
        return String.join("\n", lines);
    }
}
