package dev.oui.lang;

import dev.oui.lang.Node.Null;
import dev.oui.lang.Node.Ref;
import dev.oui.lang.Node.RuntimeRef;
import dev.oui.lang.Statements.RawStmt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Incremental editing (language.md, section 7): merge a patch into a program by statement name. */
public final class Merge {
    private Merge() {}

    private record Parsed(String id, Node ast, String raw) {}

    private static List<Parsed> statements(String input) {
        List<Parsed> out = new ArrayList<>();
        for (RawStmt s : Statements.split(Lexer.tokenize(input))) {
            int end = s.end() < 0 ? input.length() : s.end();
            out.add(new Parsed(s.id(), ExprParser.parse(s.tokens()), input.substring(s.start(), end).stripTrailing()));
        }
        return out;
    }

    public static String merge(String existing, String patch) {
        return merge(existing, patch, "root");
    }

    public static String merge(String existing, String patch, String rootId) {
        List<Parsed> current = statements(existing);
        List<Parsed> changes = statements(Parser.stripFences(patch));
        if (current.isEmpty()) {
            List<String> raws = new ArrayList<>();
            for (Parsed p : changes) raws.add(p.raw());
            return String.join("\n", raws);
        }
        if (changes.isEmpty()) return existing;
        Map<String, String> merged = new HashMap<>();
        Map<String, Node> asts = new HashMap<>();
        List<String> order = new ArrayList<>();
        for (Parsed p : current) {
            if (!merged.containsKey(p.id())) order.add(p.id());
            merged.put(p.id(), p.raw());
            asts.put(p.id(), p.ast());
        }
        for (Parsed p : changes) {
            if (p.ast() instanceof Null) {
                merged.remove(p.id());
                asts.remove(p.id());
                order.remove(p.id());
                continue;
            }
            if (!merged.containsKey(p.id())) order.add(p.id());
            merged.put(p.id(), p.raw());
            asts.put(p.id(), p.ast());
        }
        collect(order, merged, asts, rootId);
        List<String> out = new ArrayList<>();
        for (String id : order) if (merged.containsKey(id)) out.add(merged.get(id));
        return String.join("\n", out);
    }

    /** Remove statements root cannot reach; state declarations are always kept. */
    private static void collect(List<String> order, Map<String, String> merged, Map<String, Node> asts, String rootId) {
        if (!asts.containsKey(rootId)) return;
        Set<String> reachable = new HashSet<>(List.of(rootId));
        Deque<String> queue = new ArrayDeque<>(List.of(rootId));
        while (!queue.isEmpty()) {
            Node ast = asts.get(queue.pop());
            if (ast == null) continue;
            Set<String> refs = new HashSet<>();
            Node.walk(ast, n -> {
                if (n instanceof Ref r) refs.add(r.n());
                if (n instanceof RuntimeRef r) refs.add(r.n());
            });
            for (String ref : refs) {
                if (!reachable.contains(ref) && asts.containsKey(ref)) {
                    reachable.add(ref);
                    queue.push(ref);
                }
            }
        }
        for (String id : order) if (id.startsWith("$")) reachable.add(id);
        for (int i = order.size() - 1; i >= 0; i--) {
            if (!reachable.contains(order.get(i))) {
                merged.remove(order.get(i));
                order.remove(i);
            }
        }
    }

}
