package dev.oui.lang;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * The client runtime of one rendered program (language.md, sections 5 and 6): the state store,
 * form state, query and mutation lifecycles, and action execution. Platform independent and
 * single threaded: every method runs on the owner's thread, and tool results come back through
 * {@code sync}.
 */
public final class Runtime {

    /** The host's tools. A missing tool returns null from {@link #has}. */
    public interface Tools {
        boolean has(String tool);
        Set<String> names();
        CompletableFuture<Object> call(String tool, Map<String, Object> args);
    }

    /** What the runtime tells its renderer and host. */
    public interface Host {
        /** A host event (section 6.3): continue_conversation, open_url, or a custom action. */
        void onEvent(Map<String, Object> event);
        /** Something the tree reads changed: render again. */
        default void onChange() {}
        /** A runtime error such as tool-not-found. */
        default void onError(OuiError error) {}
        /** Schedule a query refresh; return a handle that cancels it. */
        default Runnable schedule(Runnable task, long millis) { return () -> {}; }
    }

    public static final String PAGE = "";

    private final Library lib;
    private final Tools tools;
    private final Host host;
    private final Executor sync;

    private ParseResult result = ParseResult.empty(false);
    private final Map<String, Object> state = new LinkedHashMap<>();
    private final Set<String> pristine = new HashSet<>();
    /** Form name ("" for page level) → field name → {value, componentType}. */
    private final Map<String, Map<String, Map<String, Object>>> forms = new LinkedHashMap<>();
    private final Map<String, QueryState> queries = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> mutations = new LinkedHashMap<>();
    private final List<OuiError> errors = new ArrayList<>();
    private final Set<String> resolving = new HashSet<>();
    private boolean live;
    private boolean disposed;

    private static final class QueryState {
        String key;
        Object data;
        boolean hasData;
        boolean loading;
        String error;
        int generation;
        Runnable cancelRefresh = () -> {};
    }

    public Runtime(Library lib, Tools tools, Host host, Executor sync) {
        this.lib = lib;
        this.tools = tools;
        this.host = host;
        this.sync = sync;
    }

    public Library library() { return lib; }
    public ParseResult result() { return result; }
    public List<OuiError> errors() { return errors; }

    // ── Program ───────────────────────────────────────────────────────────

    /**
     * Apply a (re)parse. Defaults fill keys that have no value yet or still hold a pristine
     * default; user values are kept and keys are never deleted. Queries start once the
     * stream has ended (a result that is not {@link ParseResult#streaming()}), even mid-bracket.
     */
    public void load(ParseResult r) {
        this.result = r;
        for (var e : r.stateDeclarations().entrySet()) {
            String k = e.getKey();
            if (!state.containsKey(k) || (pristine.contains(k) && !Objects.equals(state.get(k), e.getValue()))) {
                state.put(k, Js.copyData(e.getValue()));
                pristine.add(k);
            }
        }
        live = !r.streaming();
        if (live) syncQueries();
    }

    /** Values the host persisted earlier, applied over the defaults. */
    public void restore(Map<String, Object> persistedState, Map<String, Map<String, Map<String, Object>>> persistedForms) {
        if (persistedState != null) for (var e : persistedState.entrySet()) { state.put(e.getKey(), e.getValue()); pristine.remove(e.getKey()); }
        if (persistedForms != null) for (var e : persistedForms.entrySet()) forms.computeIfAbsent(e.getKey(), k -> new LinkedHashMap<>()).putAll(e.getValue());
    }

    public void dispose() {
        disposed = true;
        for (QueryState q : queries.values()) q.cancelRefresh.run();
    }

    /** Evaluate the entry with the current state. Runtime errors go to {@code out}. */
    public Element render(List<OuiError> out) {
        return Evaluator.evaluateRoot(result, context(), out);
    }

    public Evaluator.Context context() {
        Evaluator.Context ctx = new Evaluator.Context();
        ctx.lib = lib;
        ctx.functions = lib.functions;
        ctx.actions = lib.actions;
        ctx.getState = state::get;
        Evaluator.Context self = ctx;
        ctx.resolveRef = name -> resolve(name, self);
        return ctx;
    }

    private Object resolve(String name, Evaluator.Context ctx) {
        var q = result.query(name);
        if (q != null) {
            QueryState qs = queries.get(name);
            if (qs != null && qs.hasData) return qs.data;
            if (q.defaults() == null || !resolving.add(name)) return null; // defaults that read their own query close a cycle
            try { return Evaluator.evaluate(q.defaults(), ctx); } finally { resolving.remove(name); }
        }
        if (result.mutation(name) != null) return mutations.getOrDefault(name, idle());
        return null;
    }

    private static Map<String, Object> idle() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "idle");
        m.put("data", null);
        m.put("error", null);
        return m;
    }

    // ── State ─────────────────────────────────────────────────────────────

    public Object get(String name) { return state.get(name); }

    public Map<String, Object> state() { return state; }

    public void set(String name, Object value) {
        pristine.remove(name);
        if (Objects.equals(state.get(name), value) && state.containsKey(name)) return;
        state.put(name, value);
        changed();
    }

    /** A user change on a bound prop: evaluates the binding with {@code $value} and writes it. */
    public void write(Evaluator.Binding b, Object value) {
        Evaluator.Context ctx = context();
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("$value", value);
        ctx.extraScope = scope;
        set(b.target(), Evaluator.evaluate(b.expr(), ctx));
    }

    /** Read a field: a form field's value, or null. */
    public Object field(String form, String name) {
        Map<String, Map<String, Object>> f = forms.get(form == null ? PAGE : form);
        Map<String, Object> entry = f == null ? null : f.get(name);
        return entry == null ? null : entry.get("value");
    }

    /** A user change on an unbound input: stores {value, componentType} under its form. */
    public void setField(String form, String name, String componentType, Object value) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("value", value);
        entry.put("componentType", componentType);
        Map<String, Object> old = forms.computeIfAbsent(form == null ? PAGE : form, k -> new LinkedHashMap<>()).put(name, entry);
        if (!entry.equals(old)) changed();
    }

    public Map<String, Map<String, Map<String, Object>>> forms() { return forms; }

    private void changed() {
        if (live) syncQueries();
        host.onChange();
    }

    /** The form state an event carries (section 6.3). */
    public Map<String, Object> formState(String formName) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (formName != null) {
            Map<String, Object> fields = new LinkedHashMap<>(forms.getOrDefault(formName, Map.of()));
            out.put(formName, fields);
            return out;
        }
        for (var e : state.entrySet()) if (e.getKey().startsWith("$")) out.put(e.getKey(), e.getValue());
        out.putAll(forms.getOrDefault(PAGE, Map.of()));
        return out;
    }

    // ── Actions ───────────────────────────────────────────────────────────

    /** Run an action plan (or a plain list of one-action plans) from a component inside {@code formName}. */
    public CompletableFuture<Void> run(Object action, String formName) {
        List<Map<String, Object>> steps = new ArrayList<>();
        if (Evaluator.isPlan(action)) steps.addAll(Evaluator.steps(action));
        else if (action instanceof List<?> list) for (Object o : list) if (Evaluator.isPlan(o)) steps.addAll(Evaluator.steps(o));
        return runSteps(steps, 0, formName);
    }

    private CompletableFuture<Void> runSteps(List<Map<String, Object>> steps, int i, String formName) {
        for (; i < steps.size(); i++) {
            Map<String, Object> s = steps.get(i);
            String type = String.valueOf(s.get("type"));
            switch (type) {
                case "set" -> set((String) s.get("target"), Evaluator.evaluate((Node) s.get("valueAST"), context()));
                case "reset" -> {
                    @SuppressWarnings("unchecked") List<String> targets = (List<String>) s.get("targets");
                    for (String t : targets) set(t, Js.copyData(result.stateDeclarations().get(t)));
                }
                case "run" -> {
                    String id = (String) s.get("statementId");
                    if (result.mutation(id) != null) {
                        int next = i + 1;
                        return runMutation(id).thenCompose(ok -> ok ? runSteps(steps, next, formName) : CompletableFuture.completedFuture(null));
                    }
                    if (result.query(id) != null) refetch(id);
                }
                case "continue_conversation" -> {
                    Map<String, Object> ev = event(type, Js.toStr(s.get("message")), formName);
                    if (s.containsKey("context")) {
                        Map<String, Object> params = new LinkedHashMap<>();
                        params.put("context", s.get("context"));
                        ev.put("params", params);
                    }
                    host.onEvent(ev);
                }
                case "open_url" -> {
                    Map<String, Object> ev = event(type, "", formName);
                    Map<String, Object> params = new LinkedHashMap<>();
                    params.put("url", s.get("url"));
                    ev.put("params", params);
                    host.onEvent(ev);
                }
                case "custom_action" -> {
                    Map<String, Object> ev = event((String) s.get("name"), "", formName);
                    ev.put("params", s.get("params"));
                    host.onEvent(ev);
                }
                default -> {}
            }
        }
        return CompletableFuture.completedFuture(null);
    }

    private Map<String, Object> event(String type, String message, String formName) {
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", type);
        ev.put("humanFriendlyMessage", message);
        if (formName != null) ev.put("formName", formName);
        ev.put("formState", formState(formName));
        return ev;
    }

    // ── Mutations ─────────────────────────────────────────────────────────

    private CompletableFuture<Boolean> runMutation(String id) {
        Map<String, Object> cur = mutations.getOrDefault(id, idle());
        if ("loading".equals(cur.get("status"))) return CompletableFuture.completedFuture(false);
        var m = result.mutation(id);
        Evaluator.Context ctx = context();
        String tool = m.tool() == null ? null : Js.toStr(Evaluator.evaluate(m.tool(), ctx));
        Map<String, Object> args = asArgs(m.args() == null ? null : Evaluator.evaluate(m.args(), ctx));
        if (tool == null || !tools.has(tool)) {
            toolNotFound(id, "Mutation", tool);
            mutations.put(id, status("error", null, "tool-not-found"));
            host.onChange();
            return CompletableFuture.completedFuture(false);
        }
        mutations.put(id, status("loading", cur.get("data"), null));
        host.onChange();
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        call(tool, args).whenComplete((data, err) -> sync.execute(() -> {
            if (disposed) { done.complete(false); return; }
            if (err != null) {
                mutations.put(id, status("error", null, message(err)));
                errors.add(OuiError.runtime("tool-error", id, "Mutation", "Tool \"" + tool + "\" failed: " + message(err), null));
                host.onError(errors.getLast());
            } else {
                mutations.put(id, status("success", data, null));
            }
            changed();
            done.complete(err == null);
        }));
        return done;
    }

    private static Map<String, Object> status(String status, Object data, Object error) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status);
        m.put("data", data);
        m.put("error", error);
        return m;
    }

    // ── Queries ───────────────────────────────────────────────────────────

    /** Run every query whose inputs changed and whose upstream queries have results. */
    private void syncQueries() {
        if (disposed) return;
        Evaluator.Context ctx = context();
        for (var q : result.queries()) {
            QueryState qs = queries.computeIfAbsent(q.statementId(), k -> new QueryState());
            if (q.waitFor() != null) {
                boolean ready = true;
                for (String up : q.waitFor()) {
                    QueryState u = queries.get(up);
                    if (u == null || !u.hasData) { ready = false; break; }
                }
                if (!ready) continue;
            }
            String tool = q.tool() == null ? null : Js.toStr(Evaluator.evaluate(q.tool(), ctx));
            Map<String, Object> args = asArgs(q.args() == null ? null : Evaluator.evaluate(q.args(), ctx));
            String key = tool + "\u0000" + canonical(args);
            if (key.equals(qs.key)) continue;
            qs.key = key;
            fetch(q.statementId(), qs, tool, args, q.refresh());
        }
    }

    /** {@code @Run(query)}: fetch again with the current arguments. */
    public void refetch(String id) {
        var q = result.query(id);
        QueryState qs = queries.get(id);
        if (q == null || qs == null || qs.key == null) { syncQueries(); return; }
        Evaluator.Context ctx = context();
        String tool = q.tool() == null ? null : Js.toStr(Evaluator.evaluate(q.tool(), ctx));
        Map<String, Object> args = asArgs(q.args() == null ? null : Evaluator.evaluate(q.args(), ctx));
        qs.key = tool + "\u0000" + canonical(args);
        fetch(id, qs, tool, args, q.refresh());
    }

    private void fetch(String id, QueryState qs, String tool, Map<String, Object> args, Node refresh) {
        qs.cancelRefresh.run();
        if (tool == null || !tools.has(tool)) {
            qs.error = "tool-not-found";
            toolNotFound(id, "Query", tool);
            return;
        }
        int gen = ++qs.generation;
        qs.loading = true;
        call(tool, args).whenComplete((data, err) -> sync.execute(() -> {
            if (disposed || gen != qs.generation) return; // stale arguments
            qs.loading = false;
            if (err != null) {
                qs.error = message(err);
                errors.add(OuiError.runtime("tool-error", id, "Query", "Tool \"" + tool + "\" failed: " + qs.error, null));
                host.onError(errors.getLast());
            } else {
                qs.error = null;
                qs.data = data;
                qs.hasData = true;
            }
            double secs = refresh == null ? 0 : Js.toNumber(Evaluator.evaluate(refresh, context()));
            if (secs > 0) {
                qs.cancelRefresh = host.schedule(() -> { if (gen == qs.generation) refetch(id); }, (long) (secs * 1000));
            }
            changed();
        }));
    }

    /** Fetch state for the host: {@code __openui_loading} and {@code __openui_errors}. */
    public boolean loading(String id) {
        QueryState qs = queries.get(id);
        return qs != null && qs.loading;
    }

    private CompletableFuture<Object> call(String tool, Map<String, Object> args) {
        try {
            return tools.call(tool, args);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private void toolNotFound(String id, String component, String tool) {
        OuiError e = OuiError.runtime("tool-not-found", id, component,
            "Tool \"" + tool + "\" not found", "Available tools: " + String.join(", ", tools.names()));
        errors.add(e);
        host.onError(e);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asArgs(Object v) {
        return v instanceof Map<?, ?> m ? (Map<String, Object>) m : new LinkedHashMap<>();
    }

    private static String canonical(Object v) {
        if (v instanceof Map<?, ?> m) {
            StringBuilder sb = new StringBuilder("{");
            for (var e : m.entrySet()) sb.append(e.getKey()).append(':').append(canonical(e.getValue())).append(',');
            return sb.append('}').toString();
        }
        if (v instanceof List<?> l) {
            StringBuilder sb = new StringBuilder("[");
            for (Object o : l) sb.append(canonical(o)).append(',');
            return sb.append(']').toString();
        }
        if (v instanceof String s) return '"' + s + '"';
        return String.valueOf(v);
    }

    private static String message(Throwable t) {
        while (t.getCause() != null && (t instanceof java.util.concurrent.CompletionException)) t = t.getCause();
        return t.getMessage() == null ? t.toString() : t.getMessage();
    }

    /** Convenience for hosts: a {@link Host} that only takes events. */
    public static Host events(Consumer<Map<String, Object>> onEvent, Runnable onChange) {
        return new Host() {
            @Override public void onEvent(Map<String, Object> event) { onEvent.accept(event); }
            @Override public void onChange() { onChange.run(); }
        };
    }
}
