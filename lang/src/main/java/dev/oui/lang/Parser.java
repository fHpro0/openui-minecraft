package dev.oui.lang;

import dev.oui.lang.Lexer.T;
import dev.oui.lang.Node.*;
import dev.oui.lang.ParseResult.MutationStatement;
import dev.oui.lang.ParseResult.QueryStatement;
import dev.oui.lang.Statements.Closed;
import dev.oui.lang.Statements.RawStmt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses OpenUI Lang programs against a {@link Library}, in one pass or as a stream (language.md, sections 1, 2 and 4). */
public final class Parser {

    /** A typed statement. */
    sealed interface Stmt {
        String id();
        Node expr();
    }
    record ValueStmt(String id, Node expr) implements Stmt {}
    record StateStmt(String id, Node expr) implements Stmt {}
    record QueryStmt(String id, Comp expr) implements Stmt {}
    record MutationStmt(String id, Comp expr) implements Stmt {}

    private final Library lib;

    public Parser(Library lib) {
        this.lib = lib;
    }

    public Library library() { return lib; }

    // ── Source preparation (section 1.2) ──────────────────────────────────

    private static final Pattern STATEMENT_START = Pattern.compile("^\\s*\\$?[A-Za-z_]\\w*\\s*=(?!=)");
    private static final Pattern FENCE_LINE = Pattern.compile("^[ \\t]*```[ \\t]*([\\w.+-]*)[ \\t]*(.*?)[ \\t]*\\r?$");
    private static final Pattern LEADING_COMMENTS = Pattern.compile("^(\\s*(//|#)[^\\n]*\\n)+");
    private static final Pattern TAG_EQ = Pattern.compile("^=(?!=)");

    static boolean startsStatement(String s) {
        return STATEMENT_START.matcher(s).find();
    }

    private static String openerCode(String tag, String rest) {
        if (startsStatement(rest)) return rest;
        if (!tag.isEmpty() && TAG_EQ.matcher(rest).find()) return tag + " " + rest;
        return null;
    }

    private static void scanCode(String line, int[] state) { // state[0]: open string, state[1]: depth
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (state[0] == 1) {
                if (c == '\\') i++;
                else if (c == '"') state[0] = 0;
            } else if (c == '"') state[0] = 1;
            else if (c == '(' || c == '[' || c == '{') state[1]++;
            else if ((c == ')' || c == ']' || c == '}') && state[1] > 0) state[1]--;
        }
    }

    private static boolean startsProgram(String block) {
        return startsStatement(LEADING_COMMENTS.matcher(block).replaceFirst(""));
    }

    /** Extract the program from markdown code fences, or return the input when no fence holds one. */
    public static String stripFences(String input) {
        if (!input.contains("```")) return input;
        List<String> blocks = new ArrayList<>();
        List<String> outside = new ArrayList<>();
        List<String> body = null;
        boolean script = false;
        int[] scan = {0, 0};
        for (String line : input.split("\n", -1)) {
            Matcher fence = scan[0] == 1 ? null : FENCE_LINE.matcher(line);
            if (fence == null || !fence.matches()) {
                if (script) continue;
                (body != null ? body : outside).add(line);
                if (scan[0] == 1 || scan[1] > 0 || body != null || startsStatement(line)) scanCode(line, scan);
                continue;
            }
            scan[1] = 0;
            String tag = fence.group(1) == null ? "" : fence.group(1);
            String rest = fence.group(2) == null ? "" : fence.group(2);
            if (body != null) {
                if (!script) blocks.add(String.join("\n", body));
                body = null;
                script = false;
                continue;
            }
            if (rest.contains("```")) continue;
            String code = openerCode(tag, rest);
            script = tag.equalsIgnoreCase("openui-js");
            body = new ArrayList<>();
            if (code != null) body.add(code);
        }
        if (body != null && !script) blocks.add(String.join("\n", body));
        for (String b : blocks) if (startsProgram(b)) return String.join("\n", blocks);
        boolean unfenced = false;
        for (String l : outside) if (startsStatement(l)) { unfenced = true; break; }
        boolean allBlank = true;
        for (String b : blocks) if (!b.trim().isEmpty()) { allBlank = false; break; }
        return unfenced || allBlank ? String.join("\n", outside) : String.join("\n", blocks);
    }

    /** Strip // and # comments outside strings. A string may span lines. */
    static String stripComments(String input) {
        char inStr = 0;
        String[] lines = input.split("\n", -1);
        StringBuilder out = new StringBuilder();
        for (int li = 0; li < lines.length; li++) {
            String line = lines[li];
            String kept = line;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (inStr != 0) {
                    if (c == '\\' && i + 1 < line.length()) { i++; continue; }
                    if (c == inStr) inStr = 0;
                    continue;
                }
                if (c == '"' || c == '\'') { inStr = c; continue; }
                if ((c == '/' && i + 1 < line.length() && line.charAt(i + 1) == '/') || c == '#') {
                    kept = trimEnd(line.substring(0, i));
                    break;
                }
            }
            if (li > 0) out.append('\n');
            out.append(kept);
        }
        return out.toString();
    }

    private static String trimEnd(String s) {
        int end = s.length();
        while (end > 0 && Character.isWhitespace(s.charAt(end - 1))) end--;
        return s.substring(0, end);
    }

    /** JavaScript String.prototype.trim (ASCII and Unicode whitespace, plus line terminators). */
    static String jsTrim(String s) {
        int a = 0, b = s.length();
        while (a < b && isJsSpace(s.charAt(a))) a++;
        while (b > a && isJsSpace(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    private static boolean isJsSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '﻿';
    }

    static String preprocess(String input) {
        return jsTrim(stripComments(stripFences(jsTrim(input))));
    }

    // ── Statements ────────────────────────────────────────────────────────

    private static Stmt classify(RawStmt raw, Node expr) {
        if (expr instanceof Comp c && c.name.equals("Query")) return new QueryStmt(raw.id(), c);
        if (expr instanceof Comp c && c.name.equals("Mutation")) return new MutationStmt(raw.id(), c);
        if (raw.idTokenType() == T.STATE_VAR) return new StateStmt(raw.id(), expr);
        return new ValueStmt(raw.id(), expr);
    }

    private static boolean isComponentCall(Node n) {
        return n instanceof Comp c && !c.fn && !Builtins.isBuiltin(c.name) && !Builtins.isReserved(c.name);
    }

    private record Entry(String id, boolean fallback) {}

    private Entry pickEntry(Map<String, Stmt> stmts) {
        if (stmts.containsKey("root")) return new Entry("root", false);
        for (Stmt s : stmts.values()) {
            if (s instanceof ValueStmt v && isComponentCall(v.expr()) && ((Comp) v.expr()).name.equals(lib.root)) {
                return new Entry(s.id(), true);
            }
        }
        return null;
    }

    private static boolean resolvesToComponentCall(Node node, Map<String, Node> syms) {
        Set<String> seen = new HashSet<>();
        while (node instanceof Ref r && seen.add(r.n())) node = syms.get(r.n());
        return isComponentCall(node);
    }

    private static boolean containsComponent(Node node) {
        boolean[] found = {false};
        Node.walk(node, n -> { if (isComponentCall(n)) found[0] = true; });
        return found[0];
    }

    static List<String> stateRefs(Node node) {
        if (node == null) return List.of();
        Set<String> refs = new LinkedHashSet<>();
        Node.walk(node, n -> { if (n instanceof StateRef s) refs.add(s.n()); });
        return new ArrayList<>(refs);
    }

    private static List<String> queryReads(Node... nodes) {
        Set<String> reads = new LinkedHashSet<>();
        for (Node node : nodes) {
            if (node == null) continue;
            Node.walk(node, n -> { if (n instanceof RuntimeRef r && r.refType().equals("query")) reads.add(r.n()); });
        }
        return new ArrayList<>(reads);
    }

    private static List<List<String>> findQueryCycles(List<QueryStatement> queries) {
        Map<String, Integer> order = new HashMap<>();
        Map<String, List<String>> reads = new LinkedHashMap<>();
        for (int i = 0; i < queries.size(); i++) {
            order.put(queries.get(i).statementId(), i);
            reads.put(queries.get(i).statementId(), queries.get(i).waitFor() == null ? List.of() : queries.get(i).waitFor());
        }
        Set<String> done = new HashSet<>();
        List<String> path = new ArrayList<>();
        List<List<String>> cycles = new ArrayList<>();
        class Visit {
            void run(String id) {
                path.add(id);
                for (String dep : reads.get(id)) {
                    int at = path.indexOf(dep);
                    if (at >= 0) {
                        List<String> cycle = new ArrayList<>(path.subList(at, path.size()));
                        cycle.sort((a, b) -> order.get(a) - order.get(b));
                        cycles.add(cycle);
                    } else if (reads.containsKey(dep) && !done.contains(dep)) run(dep);
                }
                path.remove(path.size() - 1);
                done.add(id);
            }
        }
        Visit v = new Visit();
        for (QueryStatement q : queries) if (!done.contains(q.statementId())) v.run(q.statementId());
        return cycles;
    }

    /** A state default, evaluated once with the defaults declared above it. */
    @SuppressWarnings("unchecked")
    private static Object stateDefault(Object value, Map<String, Object> declared) {
        if (value instanceof Node node) {
            if (!Evaluator.onlyBuiltinFunctions(node)) return null;
            Evaluator.Context ctx = new Evaluator.Context();
            ctx.getState = declared::get;
            ctx.resolveRef = n -> null;
            return Evaluator.evaluate(node, ctx);
        }
        if (value instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object o : l) out.add(stateDefault(o, declared));
            return out;
        }
        if (value instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (var e : ((Map<String, Object>) m).entrySet()) out.put(e.getKey(), stateDefault(e.getValue(), declared));
            return out;
        }
        return value;
    }

    private record PartialRef(String name, Set<Stmt> stmts) {}

    private ParseResult buildResult(Map<String, Stmt> stmtMap, boolean incomplete, int count, PartialRef partialRef, Set<Node> stamped) {
        Entry entry = pickEntry(stmtMap);
        Map<String, Node> syms = new LinkedHashMap<>();
        for (var e : stmtMap.entrySet()) {
            String id = e.getKey();
            Node expr = e.getValue().expr();
            syms.put(id, expr);
            if (stamped.add(expr)) {
                int[] n = {0};
                Node.walk(expr, node -> {
                    if (isComponentCall(node)) ((Comp) node).componentId = node == expr ? id : id + "." + n[0]++;
                });
            }
        }
        List<String> unres = new ArrayList<>();
        List<OuiError> errors = new ArrayList<>();
        Set<String> unreached = new LinkedHashSet<>();
        for (var e : stmtMap.entrySet()) {
            if (entry != null && e.getKey().equals(entry.id())) continue;
            if (e.getValue() instanceof ValueStmt) unreached.add(e.getKey());
        }
        Materializer.Ctx ctx = new Materializer.Ctx(syms, lib, errors, unres, incomplete, entry == null ? null : entry.id(), unreached);

        Element root = null;
        Node rootExpression = null;
        if (entry != null) {
            Object m = Materializer.materializeValue(syms.get(entry.id()), ctx);
            if (m instanceof Element el) root = Materializer.withStatementId(el, entry.id());
            else if (m instanceof Node n && containsComponent(n)) rootExpression = n;
        }

        // State defaults, queries, mutations.
        Map<String, Object> state = new LinkedHashMap<>();
        List<QueryStatement> queries = new ArrayList<>();
        List<MutationStatement> mutations = new ArrayList<>();
        for (Stmt s : stmtMap.values()) {
            switch (s) {
                case StateStmt st -> state.put(st.id(), stateDefault(Materializer.materializeValue(st.expr(), ctx), state));
                case QueryStmt q -> {
                    List<Node> args = Materializer.withStatement(ctx, q.id(), () -> {
                        List<Node> out = new ArrayList<>();
                        for (Node a : q.expr().args) out.add(Materializer.materializeExpr(a, ctx));
                        return out;
                    });
                    Node tool = args.size() > 0 ? args.get(0) : null, qargs = args.size() > 1 ? args.get(1) : null;
                    List<String> deps = stateRefs(qargs);
                    List<String> waitFor = queryReads(tool, qargs);
                    queries.add(new QueryStatement(q.id(), tool, qargs, args.size() > 2 ? args.get(2) : null,
                        args.size() > 3 ? args.get(3) : null, deps.isEmpty() ? null : deps, waitFor.isEmpty() ? null : waitFor));
                }
                case MutationStmt mu -> {
                    List<Node> args = Materializer.withStatement(ctx, mu.id(), () -> {
                        List<Node> out = new ArrayList<>();
                        for (Node a : mu.expr().args) out.add(Materializer.materializeExpr(a, ctx));
                        return out;
                    });
                    mutations.add(new MutationStatement(mu.id(), args.size() > 0 ? args.get(0) : null, args.size() > 1 ? args.get(1) : null));
                }
                default -> {}
            }
        }
        for (List<String> cycle : findQueryCycles(queries)) {
            Materializer.withStatement(ctx, cycle.get(0), () -> {
                Materializer.issue(ctx, "Query", "", "query-cycle", "Queries " + String.join(", ", cycle)
                    + " read each other's results, so none of them can run first. They do not run", null);
                return null;
            });
        }
        // An undeclared $name is declared with the default null.
        for (Stmt s : stmtMap.values()) {
            List<Node> nodes = s instanceof QueryStmt q ? q.expr().args : s instanceof MutationStmt m ? m.expr().args : List.of(s.expr());
            for (Node node : nodes) {
                for (String dep : stateRefs(node)) {
                    if (partialRef != null && dep.equals(partialRef.name()) && partialRef.stmts().contains(s)) continue;
                    if (!state.containsKey(dep)) state.put(dep, null);
                }
            }
        }

        ctx.currentStatementId = entry == null ? null : entry.id();
        String component = lib.root == null ? "" : lib.root;
        if (entry == null) {
            Materializer.issue(ctx, component, "", "no-root", component.isEmpty() ? "No root statement"
                : "No root statement, and no statement calls the root component " + component, "Name the entry statement root");
        } else if (root == null && rootExpression == null && !resolvesToComponentCall(syms.get(entry.id()), syms)) {
            Materializer.issue(ctx, component, "", "no-root", "root does not evaluate to a component", "root must be a component call");
        } else if (entry.fallback()) {
            Materializer.issue(ctx, component, "", "no-root", root != null
                ? "No root statement. Rendering the first statement that calls the root component " + component
                : "No root statement, and no statement calls the root component " + component, "Name the entry statement root", root != null);
        }
        List<String> orphaned = entry != null ? new ArrayList<>(unreached) : List.of();
        return new ParseResult(root, rootExpression, incomplete, unres, orphaned, count, errors, state, queries, mutations, syms, false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    /** Parse a complete (or partial) program in one pass. */
    public ParseResult parse(String input) {
        return failedIfText(input, parseText(input));
    }

    /** Section 8.2: text that yields no statements (prose, a refusal) is a fatal parse-failed, once the stream ended. */
    private ParseResult failedIfText(String input, ParseResult r) {
        if (r.statementCount() > 0 || !r.errors().isEmpty() || jsTrim(input).isEmpty()) return r;
        OuiError err = new OuiError("parser", "parse-failed", null, null, null, "Response could not be parsed as valid openui-lang",
            "The entire response must be openui-lang code starting with root = " + (lib.root == null ? "Root" : lib.root) + "(...)", null);
        return new ParseResult(null, null, r.incomplete(), List.of(), List.of(), 0, List.of(err), Map.of(), List.of(), List.of(), Map.of(), false);
    }

    private ParseResult parseText(String input) {
        try {
            String trimmed = preprocess(input);
            if (trimmed.isEmpty()) return ParseResult.empty(true);
            Closed closed = Statements.autoClose(trimmed);
            List<RawStmt> raws = Statements.split(Lexer.tokenize(closed.text()));
            if (raws.isEmpty()) return ParseResult.empty(closed.wasIncomplete());
            Map<String, Stmt> map = new LinkedHashMap<>();
            for (RawStmt r : raws) {
                map.put(r.id(), classify(r, ExprParser.parse(r.tokens())));
            }
            return buildResult(map, closed.wasIncomplete(), map.size(), null, Collections.newSetFromMap(new IdentityHashMap<>()));
        } catch (RuntimeException | StackOverflowError e) { // absurdly deep nesting must not crash the host
            return parseException(e);
        }
    }

    static ParseResult parseException(Throwable e) {
        OuiError err = new OuiError("parser", "parse-exception", null, null, null, "The parser failed: " + e, null, null);
        return new ParseResult(null, null, false, List.of(), List.of(), 0, List.of(err), Map.of(), List.of(), List.of(), Map.of(), false);
    }

    public Stream stream() {
        return new Stream();
    }

    /**
     * A streaming parser: push chunks, get a valid result after every chunk (section 4). Completed statements
     * are parsed once; the pending tail is re-parsed after implicit closing.
     */
    public final class Stream {
        private String buf = "";
        private String cleaned = "";
        private int completedEnd = 0;
        private final Map<String, Stmt> completed = new LinkedHashMap<>();
        private int completedCount = 0;
        private ParseResult last = ParseResult.empty(true);
        /** Statement expressions whose component calls already carry their componentId. */
        private final Set<Node> stamped = Collections.newSetFromMap(new IdentityHashMap<>());

        private void addStmt(String text) {
            String t = jsTrim(text);
            if (t.isEmpty()) return;
            for (RawStmt r : Statements.split(Lexer.tokenize(t))) {
                completed.put(r.id(), classify(r, ExprParser.parse(r.tokens())));
                completedCount++;
            }
        }

        private void refresh(boolean complete) {
            // A chunk may end between the halves of a surrogate pair; wait for the low half instead of showing a broken glyph.
            boolean split = !complete && !buf.isEmpty() && Character.isHighSurrogate(buf.charAt(buf.length() - 1));
            String next = preprocess(split ? buf.substring(0, buf.length() - 1) : buf);
            if (!next.startsWith(cleaned.substring(0, Math.min(completedEnd, cleaned.length())))) {
                completedEnd = 0;
                completed.clear();
                completedCount = 0;
            }
            cleaned = next;
        }

        private int scanCompleted() {
            int depth = 0, ternary = 0;
            char inStr = 0;
            boolean esc = false, elseEmpty = false; // as in Statements.split
            int stmtStart = completedEnd;
            for (int i = completedEnd; i < cleaned.length(); i++) {
                char c = cleaned.charAt(i);
                if (esc) { esc = false; continue; }
                if (c == '\\' && inStr != 0) { esc = true; continue; }
                if (inStr != 0) { if (c == inStr) inStr = 0; continue; }
                if (startsToken(cleaned, i)) elseEmpty = false;
                if (c == '"' || c == '\'') { inStr = c; continue; }
                if (c == '(' || c == '[' || c == '{') depth++;
                else if (c == ')' || c == ']' || c == '}') depth = Math.max(0, depth - 1);
                else if (c == '?' && depth == 0) ternary++;
                else if (c == ':' && depth == 0 && ternary > 0) { ternary--; elseEmpty = true; }
                else if (c == '\n' && depth <= 0 && ternary <= 0 && !elseEmpty) {
                    int peek = i + 1;
                    while (peek < cleaned.length() && " \t\r\n".indexOf(cleaned.charAt(peek)) >= 0) peek++;
                    if (peek < cleaned.length() && (cleaned.charAt(peek) == '?' || (cleaned.charAt(peek) == ':' && ternary > 0))) continue;
                    String t = jsTrim(cleaned.substring(stmtStart, i));
                    if (!t.isEmpty()) addStmt(t);
                    stmtStart = i + 1;
                    completedEnd = i + 1;
                }
            }
            return stmtStart;
        }

        private ParseResult current(boolean complete) {
            // Keep only completed statements stamped: pending ones are parsed anew on every chunk, so they would pile up.
            Set<Node> keep = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Stmt s : completed.values()) keep.add(s.expr());
            stamped.retainAll(keep);
            refresh(complete);
            int pendingStart = scanCompleted();
            String pending = jsTrim(cleaned.substring(Math.min(pendingStart, cleaned.length())));
            if (pending.isEmpty()) {
                if (completedCount == 0) return ParseResult.empty(true);
                return buildResult(new LinkedHashMap<>(completed), false, completedCount, null, stamped);
            }
            Closed closed = Statements.autoClose(pending);
            List<RawStmt> raws = Statements.split(Lexer.tokenize(closed.text()));
            if (raws.isEmpty()) {
                if (completedCount == 0) return ParseResult.empty(closed.wasIncomplete());
                return buildResult(new LinkedHashMap<>(completed), closed.wasIncomplete(), completedCount, null, stamped);
            }
            Map<String, Stmt> all = new LinkedHashMap<>(completed);
            Set<Stmt> pendingStmts = Collections.newSetFromMap(new IdentityHashMap<>());
            for (RawStmt r : raws) {
                if (completed.containsKey(r.id()) && closed.wasIncomplete()) continue;
                Stmt s = classify(r, ExprParser.parse(r.tokens()));
                all.put(r.id(), s);
                pendingStmts.add(s);
            }
            // A `$name` ending the raw text may still be growing ($d of $dishes).
            String tailName = null;
            if (!complete) {
                Matcher m = TAIL_STATE.matcher(buf);
                if (m.find()) {
                    String tail = m.group();
                    if (pending.endsWith(tail) && !Pattern.compile(Pattern.quote(tail) + "(?!\\w)")
                        .matcher(pending.substring(0, pending.length() - tail.length())).find()) tailName = tail;
                }
            }
            return buildResult(all, closed.wasIncomplete(), completedCount + raws.size(),
                tailName != null ? new PartialRef(tailName, pendingStmts) : null, stamped);
        }

        /** Feed the next chunk. Pass {@code complete} once the stream has ended. */
        public ParseResult push(String chunk, boolean complete) {
            buf += chunk;
            return last = safe(complete);
        }

        public ParseResult push(String chunk) { return push(chunk, false); }

        /** Set the full text so far; resets when the text was replaced rather than appended. */
        public ParseResult set(String full, boolean complete) {
            if (full.length() < buf.length() || !full.startsWith(buf)) reset();
            buf += full.substring(buf.length());
            return last = safe(complete);
        }

        /** End the stream: the pending tail is finalized. */
        public ParseResult end() { return last = safe(true); }

        public ParseResult result() { return last; }

        public String text() { return buf; }

        public void reset() {
            buf = "";
            cleaned = "";
            completedEnd = 0;
            completed.clear();
            completedCount = 0;
            stamped.clear();
            last = ParseResult.empty(true);
        }

        private ParseResult safe(boolean complete) {
            ParseResult r;
            try { r = current(complete); } catch (RuntimeException | StackOverflowError e) { r = parseException(e); }
            return complete ? failedIfText(buf, r) : r.asStreaming();
        }
    }

    /** True when the lexer makes a token from the character at {@code i} (it skips the rest, like {@code ;}). */
    private static boolean startsToken(String s, int i) {
        char c = s.charAt(i);
        if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || "_\"'()[]{},:=!<>&|.?+*/%-".indexOf(c) >= 0) return true;
        if (c != '@' && c != '$' || i + 1 >= s.length()) return false;
        char n = s.charAt(i + 1);
        return (n >= 'a' && n <= 'z') || (n >= 'A' && n <= 'Z') || n == '_';
    }

    private static final Pattern TAIL_STATE = Pattern.compile("\\$\\w+\\z"); // \z: Java's $ also matches before a final newline
}
