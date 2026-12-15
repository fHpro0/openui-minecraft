package dev.oui.lang;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Validation rules on input components (language.md, section 5.4). */
public final class Rules {
    private Rules() {}

    public record Rule(String type, Object arg) {}

    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    /** {@code {required: true, minLength: 5}} to rules; false and null values are skipped. */
    public static List<Rule> parse(Object rules) {
        List<Rule> out = new ArrayList<>();
        if (!(rules instanceof Map<?, ?> m)) return out;
        for (var e : m.entrySet()) {
            Object v = e.getValue();
            if (v == null || Boolean.FALSE.equals(v)) continue;
            out.add(new Rule((String) e.getKey(), Boolean.TRUE.equals(v) ? null : v));
        }
        return out;
    }

    private static final class TimedOut extends RuntimeException {
        TimedOut() { super(null, null, false, false); }
    }

    /**
     * The text a pattern rule matches against. Patterns come from the program (a model may have
     * written it) and the text from a player, so a pattern that backtracks without end, like
     * {@code ^(a+)+$}, must not hold up the host: reading stops after 50 ms.
     */
    private record Timed(CharSequence s, long deadline) implements CharSequence {
        Timed(CharSequence s) { this(s, System.nanoTime() + 50_000_000L); }
        @Override public char charAt(int i) {
            if (System.nanoTime() > deadline) throw new TimedOut();
            return s.charAt(i);
        }
        @Override public int length() { return s.length(); }
        @Override public CharSequence subSequence(int a, int b) { return new Timed(s.subSequence(a, b), deadline); }
        @Override public String toString() { return s.toString(); }
    }

    static boolean isEmpty(Object v) {
        if (v == null || "".equals(v)) return true;
        if (v instanceof List<?> l) return l.isEmpty();
        if (v instanceof Map<?, ?> m) {
            if (m.containsKey("value")) return isEmpty(m.get("value"));
            return m.isEmpty();
        }
        return false;
    }

    /** ECMAScript parseFloat: the longest numeric prefix after leading whitespace. */
    static double parseFloat(String s) {
        var m = Pattern.compile("^[+-]?(Infinity|(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?)").matcher(s.stripLeading());
        if (!m.find()) return Double.NaN;
        String t = m.group();
        if (t.endsWith("Infinity")) return t.startsWith("-") ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        return Double.parseDouble(t);
    }

    /** The first failing rule's message, or null when the value passes. */
    public static String check(Object value, List<Rule> rules) {
        for (Rule r : rules) {
            String err = one(value, r);
            if (err != null) return err;
        }
        return null;
    }

    private static String one(Object value, Rule r) {
        Object arg = r.arg();
        switch (r.type()) {
            case "required" -> {
                if (isEmpty(value)) return "This field is required";
                if (value instanceof Map<?, ?> m && !m.isEmpty()) {
                    boolean allBool = true, any = false;
                    for (Object v : m.values()) {
                        if (!(v instanceof Boolean b)) { allBool = false; break; }
                        any |= b;
                    }
                    if (allBool && !any) return "At least one option is required";
                }
                return null;
            }
            case "email" -> {
                if (isEmpty(value)) return null;
                return value instanceof String s && EMAIL.matcher(s).find() ? null : "Please enter a valid email";
            }
            case "url" -> {
                if (isEmpty(value)) return null;
                if (!(value instanceof String s)) return "Please enter a valid URL";
                try {
                    URI u = new URI(s);
                    return u.getScheme() != null && (u.getHost() != null || u.isOpaque() || u.getAuthority() != null) ? null : "Please enter a valid URL";
                } catch (Exception e) { return "Please enter a valid URL"; }
            }
            case "numeric" -> {
                if (isEmpty(value)) return null;
                if (value instanceof Number n && !Double.isNaN(n.doubleValue())) return null;
                if (value instanceof String s && !Double.isNaN(parseFloat(s)) && !s.trim().isEmpty()) return null;
                return "Must be a number";
            }
            case "min", "max" -> {
                if (isEmpty(value)) return null;
                double n = value instanceof Number x ? x.doubleValue() : parseFloat(Js.toStr(value));
                if (Double.isNaN(n)) return null;
                double lim = Js.parseNumber(Js.toStr(arg));
                boolean ok = r.type().equals("min") ? n >= lim : n <= lim;
                return ok ? null : (r.type().equals("min") ? "Must be at least " : "Must be no more than ") + Js.numberToString(lim);
            }
            case "minLength", "maxLength" -> {
                if (isEmpty(value) || !(value instanceof String s)) return null;
                double lim = Js.parseNumber(Js.toStr(arg));
                int len = s.codePoints().map(cp -> Character.charCount(cp)).sum(); // UTF-16 length, like JS
                boolean ok = r.type().equals("minLength") ? len >= lim : len <= lim;
                return ok ? null : (r.type().equals("minLength") ? "Must be at least " : "Must be no more than ")
                    + Js.numberToString(lim) + " characters";
            }
            case "pattern" -> {
                if (isEmpty(value) || !(value instanceof String s) || !(arg instanceof String p)) return null;
                try { return Pattern.compile(p).matcher(new Timed(s)).find() ? null : "Invalid format"; }
                catch (PatternSyntaxException e) { return null; }
                catch (TimedOut e) { return "Invalid format"; }
            }
            default -> { return null; }
        }
    }
}
