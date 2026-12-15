package dev.oui.lang;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * ECMAScript value semantics the spec requires every client to reproduce (language.md, section 3.1):
 * ToNumber, ToBoolean, loose equality and Number::toString.
 *
 * <p>Runtime values are plain Java objects: {@code null}, {@link String}, {@link Double} (every number),
 * {@link Boolean}, {@link List}, {@link Map} (string keys, insertion ordered), {@link Element}, and AST
 * {@link Node}s that are still waiting for evaluation.
 */
public final class Js {
    private Js() {}

    private static final Pattern DECIMAL = Pattern.compile("[+-]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?");
    private static final Pattern WS = Pattern.compile("^[\\s\\uFEFF\\u00A0\\u2028\\u2029]+|[\\s\\uFEFF\\u00A0\\u2028\\u2029]+$");

    /** ECMAScript StringToNumber; NaN for text that is not a number. */
    public static double parseNumber(String s) {
        String t = WS.matcher(s).replaceAll("");
        if (t.isEmpty()) return 0;
        switch (t) {
            case "Infinity", "+Infinity" -> { return Double.POSITIVE_INFINITY; }
            case "-Infinity" -> { return Double.NEGATIVE_INFINITY; }
            default -> {}
        }
        if (t.length() > 2 && t.charAt(0) == '0') {
            char p = Character.toLowerCase(t.charAt(1));
            int radix = p == 'x' ? 16 : p == 'o' ? 8 : p == 'b' ? 2 : 0;
            if (radix != 0) {
                try { return new java.math.BigInteger(t.substring(2), radix).doubleValue(); }
                catch (NumberFormatException e) { return Double.NaN; }
            }
        }
        if (!DECIMAL.matcher(t).matches()) return Double.NaN;
        try { return Double.parseDouble(t); } catch (NumberFormatException e) { return Double.NaN; }
    }

    /** The spec's toNumber: like ECMAScript, except text that is not a number gives 0, never NaN. */
    public static double toNumber(Object v) {
        if (v instanceof Double d) return d;
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s) {
            double n = parseNumber(s);
            return Double.isNaN(n) ? 0 : n;
        }
        if (v instanceof Boolean b) return b ? 1 : 0;
        return 0;
    }

    /** ECMAScript ToBoolean. */
    public static boolean truthy(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Double d) return d != 0 && !d.isNaN();
        if (v instanceof Number n) return n.doubleValue() != 0;
        if (v instanceof String s) return !s.isEmpty();
        return true;
    }

    /** ECMAScript IsLooselyEqual ({@code ==}). */
    public static boolean looseEquals(Object a, Object b) {
        if (a == null || b == null) return a == null && b == null;
        if (a instanceof Number x && b instanceof Number y) return x.doubleValue() == y.doubleValue();
        if (a instanceof String x && b instanceof String y) return x.equals(y);
        if (a instanceof Boolean x && b instanceof Boolean y) return x.equals(y);
        if (a instanceof Boolean x) return looseEquals(x ? 1.0 : 0.0, b);
        if (b instanceof Boolean y) return looseEquals(a, y ? 1.0 : 0.0);
        if (a instanceof Number x && b instanceof String y) return x.doubleValue() == parseNumber(y);
        if (a instanceof String x && b instanceof Number y) return parseNumber(x) == y.doubleValue();
        boolean ap = isPrimitive(a), bp = isPrimitive(b);
        if (!ap && !bp) return a == b; // objects compare by identity
        if (!ap) return looseEquals(toPrimitive(a), b);
        return looseEquals(a, toPrimitive(b));
    }

    private static boolean isPrimitive(Object v) {
        return v instanceof String || v instanceof Number || v instanceof Boolean;
    }

    private static Object toPrimitive(Object v) {
        return toStr(v);
    }

    /** ECMAScript ToString: {@code String(v)}. */
    public static String toStr(Object v) {
        if (v == null) return "null";
        if (v instanceof String s) return s;
        if (v instanceof Double d) return numberToString(d);
        if (v instanceof Number n) return numberToString(n.doubleValue());
        if (v instanceof Boolean b) return b.toString();
        if (v instanceof List<?> list) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                Object e = list.get(i);
                if (e != null) sb.append(toStr(e));
            }
            return sb.toString();
        }
        return "[object Object]";
    }

    /** ECMAScript Number::toString(10): shortest round-trip digits, JS exponent rules. */
    public static String numberToString(double d) {
        if (Double.isNaN(d)) return "NaN";
        if (Double.isInfinite(d)) return d > 0 ? "Infinity" : "-Infinity";
        if (d == 0) return "0";
        String sign = d < 0 ? "-" : "";
        // Double.toString gives the shortest digits that round-trip (JDK 19+).
        BigDecimal bd = new BigDecimal(Double.toString(Math.abs(d))).stripTrailingZeros();
        String digits = bd.unscaledValue().toString();
        int k = digits.length();
        int n = k - bd.scale(); // decimal point position: value = 0.digits * 10^n
        StringBuilder sb = new StringBuilder(sign);
        if (k <= n && n <= 21) {
            sb.append(digits).append("0".repeat(n - k));
        } else if (0 < n && n <= 21) {
            sb.append(digits, 0, n).append('.').append(digits, n, k);
        } else if (-6 < n && n <= 0) {
            sb.append("0.").append("0".repeat(-n)).append(digits);
        } else {
            int e = n - 1;
            sb.append(digits.charAt(0));
            if (k > 1) sb.append('.').append(digits, 1, k);
            sb.append('e').append(e >= 0 ? "+" : "-").append(Math.abs(e));
        }
        return sb.toString();
    }

    /** JavaScript Math.round: halves round up (toward +Infinity). */
    public static double round(double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) return d;
        return Math.floor(d + 0.5);
    }

    /** {@code typeof} for the value kinds the validator distinguishes. */
    public static String typeOf(Object v) {
        if (v == null) return "object";
        if (v instanceof String) return "string";
        if (v instanceof Number) return "number";
        if (v instanceof Boolean) return "boolean";
        return "object";
    }

    /** The validator's jsType: "array" for lists, typeof otherwise. */
    public static String jsType(Object v) {
        return v instanceof List ? "array" : typeOf(v);
    }

    /** A deep copy of plain data (lists and maps); other values are shared. */
    @SuppressWarnings("unchecked")
    public static Object copyData(Object v) {
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>(l.size());
            for (Object o : l) out.add(copyData(o));
            return out;
        }
        if (v instanceof Map<?, ?> m && !(v instanceof Node)) {
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            for (var e : ((Map<String, Object>) m).entrySet()) out.put(e.getKey(), copyData(e.getValue()));
            return out;
        }
        return v;
    }
}
