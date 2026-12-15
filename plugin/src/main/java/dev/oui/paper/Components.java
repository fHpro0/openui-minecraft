package dev.oui.paper;

import dev.oui.lang.Element;
import dev.oui.lang.Evaluator;
import dev.oui.lang.Library;
import dev.oui.lang.OuiError;
import dev.oui.lang.ParseResult;
import dev.oui.lang.Parser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Components beyond (or replacing) the built-in ones. Each has a signature the model and the
 * parser learn (it is added to the library and the system prompt) and a renderer.
 *
 * <p>Two ways to add one:
 * <ul>
 *   <li>A template file plugins/OpenUI/components/Name.oui: its {@code $variables} are the props
 *       (in order, with their defaults), {@code root} is what it renders, built from other
 *       components. No code needed.</li>
 *   <li>From another plugin: {@link #register} with a {@link Renderer} that draws through the
 *       painter's {@link Painter.Ctx} (blocks, text, items, hits) on any backend.</li>
 * </ul>
 */
public final class Components {

    /** Draws one element of a custom component. */
    public interface Renderer { void render(Element element, Painter.Ctx ctx); }

    /** A prop of a custom component: name, type ("string", "number", "boolean", "array", "any"), required. */
    public record Prop(String name, String type, boolean required) {}

    private record Entry(McLibrary.C spec, Renderer renderer, boolean card) {}

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Supplier<Library> library;
    private final Logger log;

    Components(Supplier<Library> library, Logger log) {
        this.library = library;
        this.log = log;
    }

    Renderer renderer(String type) {
        Entry e = entries.get(type);
        return e == null ? null : e.renderer;
    }

    /** True for components that render as a card of their own (they are not gathered onto a shared card). */
    boolean isCard(String type) {
        Entry e = entries.get(type);
        return e != null && e.card;
    }

    /** Signatures of all custom components, for the library and the system prompt. */
    List<McLibrary.C> specs() {
        List<McLibrary.C> out = new ArrayList<>();
        for (Entry e : entries.values()) out.add(e.spec);
        return out;
    }

    /** Adds (or replaces) a component. card: it draws its own card, so top-level uses are not wrapped. */
    public void register(String name, String description, List<Prop> props, boolean card, Renderer renderer) {
        List<McLibrary.P> ps = new ArrayList<>();
        for (Prop p : props) ps.add(new McLibrary.P(p.name, type(p.type), p.required, false));
        entries.put(name, new Entry(new McLibrary.C(name, description, ps), renderer, card));
    }

    public void unregister(String name) { entries.remove(name); }

    private static McLibrary.T type(String t) {
        return switch (t == null ? "any" : t) {
            case "string" -> McLibrary.STR;
            case "number" -> McLibrary.NUM;
            case "boolean" -> McLibrary.BOOL;
            case "array" -> McLibrary.arr(McLibrary.ANY);
            default -> McLibrary.ANY;
        };
    }

    // ── Templates ─────────────────────────────────────────────────────────

    private static final Pattern STATE = Pattern.compile("^\\s*\\$([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(.*)$");

    /** Loads every components/*.oui template; returns how many. Old templates are dropped first. */
    int loadTemplates(Path dir) {
        entries.values().removeIf(e -> e.renderer instanceof Template);
        int n = 0;
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".oui")).sorted().toList()) {
                String name = f.getFileName().toString().replace(".oui", "");
                if (!name.matches("[A-Z][A-Za-z0-9]*")) {
                    log.warning("component " + f.getFileName() + ": the file name must be the component name (e.g. QuestCard.oui)");
                    continue;
                }
                template(name, Files.readString(f, StandardCharsets.UTF_8));
                n++;
            }
        } catch (IOException e) {
            log.warning("cannot read components: " + e);
        }
        return n;
    }

    /** Registers a template component from its source (see the class comment). */
    void template(String name, String source) {
        StringBuilder description = new StringBuilder(), body = new StringBuilder();
        List<Prop> props = new ArrayList<>();
        for (String line : source.split("\n")) {
            String l = line.strip();
            if (l.startsWith("#") || l.startsWith("//")) {
                if (!description.isEmpty()) description.append(' ');
                description.append(l.replaceFirst("^(#|//)\\s*", ""));
                continue;
            }
            Matcher m = STATE.matcher(l);
            if (m.matches()) props.add(new Prop(m.group(1), typeOf(m.group(2).strip()), false));
            body.append(line).append('\n');
        }
        // A template that does not parse is not offered to the model (it would only draw nothing).
        Library lib = library.get() != null ? library.get() : McLibrary.library();
        ParseResult check = new Parser(lib).parse(body.toString());
        OuiError broken = check.errors().stream().filter(OuiError::fatal).findFirst().orElse(null);
        if (broken != null || check.incomplete() || check.root() == null && check.rootExpression() == null) {
            log.warning("component " + name + " left out: " + (broken != null ? broken.code() + ": " + broken.message()
                : check.incomplete() ? "it does not parse to its end (a syntax error?)" : "no root = ..."));
            return;
        }
        boolean card = Pattern.compile("(?m)^\\s*root\\s*=\\s*Card\\(").matcher(body).find();
        String desc = description.isEmpty() ? "A custom component" : description.toString();
        register(name, desc, props, card, new Template(name, body.toString()));
    }

    private static String typeOf(String literal) {
        if (literal.startsWith("\"")) return "string";
        if (literal.equals("true") || literal.equals("false")) return "boolean";
        if (literal.matches("-?[0-9.]+")) return "number";
        if (literal.startsWith("[")) return "array";
        return "any";
    }

    /** A component written in OpenUI Lang: evaluated with the element's props as its $variables. */
    private final class Template implements Renderer {
        private final String name, source;
        private ParseResult parsed;
        private Library parsedWith;

        Template(String name, String source) {
            this.name = name;
            this.source = source;
        }

        @Override
        public void render(Element element, Painter.Ctx ctx) {
            Library lib = library.get();
            if (parsed == null || parsedWith != lib) {
                parsed = new Parser(lib).parse(source);
                parsedWith = lib;
                for (OuiError e : parsed.errors()) log.info("[component " + name + "] " + e.code() + ": " + e.message());
            }
            Map<String, Object> scope = new LinkedHashMap<>(parsed.stateDeclarations());
            // State keys carry the $ ($title); the element's props do not (title).
            for (var e : element.props.entrySet()) if (e.getValue() != null) scope.put("$" + e.getKey(), e.getValue());
            Evaluator.Context c = new Evaluator.Context();
            c.lib = lib;
            c.functions = lib.functions;
            c.actions = lib.actions;
            c.getState = scope::get;
            c.extraScope = scope;
            List<OuiError> errors = new ArrayList<>();
            Element out = Evaluator.evaluateRoot(parsed, c, errors);
            for (OuiError e : errors) log.fine("[component " + name + "] " + e.message());
            if (out != null) ctx.render(out);
        }
    }
}
