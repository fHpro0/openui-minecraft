package dev.oui.lang;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** An OpenUI Lang expression (language.md, section 1.5). Nodes that survive parsing are evaluated at runtime. */
public sealed interface Node {

    /** A component call, a built-in or library function call, an action, or a reserved call. */
    final class Comp implements Node {
        public final String name;
        public final List<Node> args;
        /** Args by param name, once the materializer mapped them. */
        public Map<String, Node> mappedProps;
        /** An {@code @Name(...)} call that is not a built-in. */
        public boolean fn;
        /** The statement's name for its own call, {@code stmt.n} for the nth call inside it. */
        public String componentId;

        public Comp(String name, List<Node> args) {
            this.name = name;
            this.args = args;
        }

        public Comp with(List<Node> newArgs, Map<String, Node> newMapped) {
            Comp c = new Comp(name, newArgs);
            c.mappedProps = newMapped;
            c.fn = fn;
            c.componentId = componentId;
            return c;
        }
    }

    record Str(String v) implements Node {}
    record Num(double v) implements Node {}
    record Bool(boolean v) implements Node {}
    record Null() implements Node { public static final Null INSTANCE = new Null(); }
    record Arr(List<Node> els) implements Node {}
    record Obj(List<Map.Entry<String, Node>> entries) implements Node {}
    /** A reference to another statement. */
    record Ref(String n) implements Node {}
    /** A reference that could not be resolved (missing statement or cycle). */
    record Ph(String n) implements Node {}
    record StateRef(String n) implements Node {}
    /** A reference to a Query or Mutation statement, resolved to its result at runtime. */
    record RuntimeRef(String n, String refType) implements Node {}
    record BinOp(String op, Node left, Node right) implements Node {}
    record UnaryOp(String op, Node operand) implements Node {}
    record Ternary(Node cond, Node then, Node otherwise) implements Node {}
    record Member(Node obj, String field) implements Node {}
    record Index(Node obj, Node index) implements Node {}
    /** {@code $name = expr} inside an expression: a two-way binding assignment. */
    record Assign(String target, Node value) implements Node {}

    /** True for the nodes the evaluator resolves at runtime. */
    static boolean isRuntimeExpr(Node n) {
        return n instanceof StateRef || n instanceof RuntimeRef || n instanceof BinOp || n instanceof UnaryOp
            || n instanceof Ternary || n instanceof Member || n instanceof Index || n instanceof Assign;
    }

    static void walk(Node node, Consumer<Node> visit) {
        visit.accept(node);
        switch (node) {
            case Comp c -> {
                for (Node a : c.args) walk(a, visit);
                if (c.mappedProps != null) for (Node a : c.mappedProps.values()) walk(a, visit);
            }
            case Arr a -> { for (Node e : a.els()) walk(e, visit); }
            case Obj o -> { for (var e : o.entries()) walk(e.getValue(), visit); }
            case BinOp b -> { walk(b.left(), visit); walk(b.right(), visit); }
            case UnaryOp u -> walk(u.operand(), visit);
            case Ternary t -> { walk(t.cond(), visit); walk(t.then(), visit); walk(t.otherwise(), visit); }
            case Member m -> walk(m.obj(), visit);
            case Index i -> { walk(i.obj(), visit); walk(i.index(), visit); }
            case Assign a -> walk(a.value(), visit);
            default -> {}
        }
    }

    /** Plain data as a literal AST: {@code {n: [1]}} becomes an Obj holding an Arr. */
    @SuppressWarnings("unchecked")
    static Node literal(Object value) {
        if (value == null) return Null.INSTANCE;
        if (value instanceof String s) return new Str(s);
        if (value instanceof Number n) return new Num(n.doubleValue());
        if (value instanceof Boolean b) return new Bool(b);
        if (value instanceof List<?> l) {
            List<Node> els = new ArrayList<>();
            for (Object o : l) els.add(literal(o));
            return new Arr(els);
        }
        if (value instanceof Map<?, ?> m) {
            List<Map.Entry<String, Node>> entries = new ArrayList<>();
            for (var e : ((Map<String, Object>) m).entrySet()) entries.add(Map.entry(e.getKey(), literal(e.getValue())));
            return new Obj(entries);
        }
        return Null.INSTANCE;
    }

    /** Sentinel for "not a literal". */
    Object NOT_LITERAL = new Object();

    /** The plain value of a literal AST, or {@link #NOT_LITERAL} for refs, calls and operators. */
    static Object literalValue(Node node) {
        switch (node) {
            case Str s -> { return s.v(); }
            case Num n -> { return n.v(); }
            case Bool b -> { return b.v(); }
            case Null x -> { return null; }
            case Arr a -> {
                List<Object> out = new ArrayList<>();
                for (Node e : a.els()) {
                    Object v = literalValue(e);
                    if (v == NOT_LITERAL) return NOT_LITERAL;
                    out.add(v);
                }
                return out;
            }
            case Obj o -> {
                Map<String, Object> out = new LinkedHashMap<>();
                for (var e : o.entries()) {
                    Object v = literalValue(e.getValue());
                    if (v == NOT_LITERAL) return NOT_LITERAL;
                    out.put(e.getKey(), v);
                }
                return out;
            }
            default -> { return NOT_LITERAL; }
        }
    }
}
