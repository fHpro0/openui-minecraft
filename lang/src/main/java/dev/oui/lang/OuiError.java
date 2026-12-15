package dev.oui.lang;

import java.util.LinkedHashMap;
import java.util.Map;

/** The error object of language.md, section 8.3, ready to paste into a model conversation. */
public record OuiError(String source, String code, String statementId, String component, String path,
                       String message, String hint, String severity) {

    public static OuiError parser(String code, String statementId, String component, String path, String message,
                                  String hint, boolean warning) {
        return new OuiError("parser", code, statementId, component, path == null || path.isEmpty() ? null : path,
            message, hint, warning ? "warning" : null);
    }

    public static OuiError runtime(String code, String statementId, String component, String message, String hint) {
        return new OuiError("runtime", code, statementId, component, null, message, hint, null);
    }

    public boolean fatal() {
        return switch (code) {
            case "parse-failed", "parse-exception" -> true;
            case "no-root" -> !"warning".equals(severity);
            default -> false;
        };
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", source);
        m.put("code", code);
        if (statementId != null) m.put("statementId", statementId);
        if (component != null && !component.isEmpty()) m.put("component", component);
        if (path != null) m.put("path", path);
        if (message != null) m.put("message", message);
        if (hint != null) m.put("hint", hint);
        if (severity != null) m.put("severity", severity);
        return m;
    }
}
