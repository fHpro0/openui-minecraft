package dev.oui.paper;

import dev.oui.lang.Element;
import dev.oui.lang.Evaluator;
import dev.oui.lang.Js;
import dev.oui.lang.Rules;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Small helpers shared by the painter, the wall and the session. */
final class Ui {

    private Ui() {}

    /** A form control on screen and where its value goes (state for bound inputs, form state otherwise). */
    record Field(String kind, String form, String name, Evaluator.Binding binding,
                 List<Rules.Rule> rules, List<String> optionValues, String label, Object initial) {

        /** Identity across repaints: "form/name". */
        String id() { return (form == null ? "" : form) + "/" + name; }
    }

    /** Reads the current value of a field: (form, name) → value; form "$" means a state variable. */
    interface Values { Object apply(String form, String name); }

    /** Item ids that have an icon even though they are not items. */
    static final Set<String> EXTRA_ICONS = Set.of("heart", "hunger", "armor", "head", "player_head");

    static List<Element> elements(Object v) {
        List<Element> out = new ArrayList<>();
        if (v instanceof List<?> l) for (Object o : l) if (o instanceof Element e) out.add(e);
        return out;
    }

    static String str(Object v, String fallback) {
        return v == null ? fallback : Js.toStr(v);
    }

    static String cell(List<?> column, int row) {
        return row < column.size() ? format(column.get(row)) : "";
    }

    static String format(Object v) {
        if (v instanceof Double d) {
            if (Math.abs(d) >= 1000 || d == Math.rint(d)) return Js.numberToString(Math.rint(d * 10) / 10);
            return Js.numberToString(Math.round(d * 100) / 100.0);
        }
        if (v instanceof List<?> l) {
            List<String> parts = new ArrayList<>();
            for (Object o : l) parts.add(format(o));
            return String.join(", ", parts);
        }
        if (v instanceof Map<?, ?> m) return m.toString();
        return v == null ? "—" : Js.toStr(v);
    }

    /** End index of a ":item_id:" shortcode that names a real item, or -1. */
    static int shortcode(String s, int i) {
        int end = s.indexOf(':', i + 1);
        if (end < 0 || end - i < 3 || end - i > 40) return -1;
        String id = s.substring(i + 1, end);
        if (!id.matches("[a-z0-9_]+")) return -1;
        Material m = Material.matchMaterial(id);
        return m != null && m.isItem() || EXTRA_ICONS.contains(id) ? end : -1;
    }
}
