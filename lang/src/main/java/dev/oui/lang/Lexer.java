package dev.oui.lang;

import java.util.ArrayList;
import java.util.List;

/** Tokenizer (language.md, section 1.3). Lexing never fails: unknown characters are skipped. */
public final class Lexer {
    private Lexer() {}

    public enum T {
        NEWLINE, LPAREN, RPAREN, LBRACK, RBRACK, LBRACE, RBRACE, COMMA, COLON, EQUALS, TRUE, FALSE, NULL, EOF,
        STR, NUM, IDENT, TYPE, STATE_VAR, DOT, PLUS, MINUS, STAR, SLASH, PERCENT, EQ_EQ, NOT_EQ, GREATER, LESS,
        GREATER_EQ, LESS_EQ, AND, OR, NOT, QUESTION, BUILTIN_CALL
    }

    /** A token. {@code start} is the source offset (set for identifiers, newlines and EOF). */
    public record Token(T t, Object v, int start) {
        Token(T t) { this(t, null, -1); }
    }

    private static boolean isDigit(char c) { return c >= '0' && c <= '9'; }
    private static boolean isAlpha(char c) { return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_'; }
    private static boolean isAlnum(char c) { return isAlpha(c) || isDigit(c); }

    public static List<Token> tokenize(String src) {
        List<Token> tokens = new ArrayList<>();
        int i = 0, n = src.length();
        while (i < n) {
            while (i < n && (src.charAt(i) == ' ' || src.charAt(i) == '\t' || src.charAt(i) == '\r')) i++;
            if (i >= n) break;
            char c = src.charAt(i);
            char next = i + 1 < n ? src.charAt(i + 1) : '\0';
            switch (c) {
                case '\n' -> { tokens.add(new Token(T.NEWLINE, null, i)); i++; continue; }
                case '(' -> { tokens.add(new Token(T.LPAREN)); i++; continue; }
                case ')' -> { tokens.add(new Token(T.RPAREN)); i++; continue; }
                case '[' -> { tokens.add(new Token(T.LBRACK)); i++; continue; }
                case ']' -> { tokens.add(new Token(T.RBRACK)); i++; continue; }
                case '{' -> { tokens.add(new Token(T.LBRACE)); i++; continue; }
                case '}' -> { tokens.add(new Token(T.RBRACE)); i++; continue; }
                case ',' -> { tokens.add(new Token(T.COMMA)); i++; continue; }
                case ':' -> { tokens.add(new Token(T.COLON)); i++; continue; }
                case '=' -> {
                    if (next == '=') { tokens.add(new Token(T.EQ_EQ)); i += 2; } else { tokens.add(new Token(T.EQUALS)); i++; }
                    continue;
                }
                case '!' -> {
                    if (next == '=') { tokens.add(new Token(T.NOT_EQ)); i += 2; } else { tokens.add(new Token(T.NOT)); i++; }
                    continue;
                }
                case '>' -> {
                    if (next == '=') { tokens.add(new Token(T.GREATER_EQ)); i += 2; } else { tokens.add(new Token(T.GREATER)); i++; }
                    continue;
                }
                case '<' -> {
                    if (next == '=') { tokens.add(new Token(T.LESS_EQ)); i += 2; } else { tokens.add(new Token(T.LESS)); i++; }
                    continue;
                }
                case '&' -> { tokens.add(new Token(T.AND)); i += next == '&' ? 2 : 1; continue; }
                case '|' -> { tokens.add(new Token(T.OR)); i += next == '|' ? 2 : 1; continue; }
                case '.' -> { tokens.add(new Token(T.DOT)); i++; continue; }
                case '?' -> { tokens.add(new Token(T.QUESTION)); i++; continue; }
                case '+' -> { tokens.add(new Token(T.PLUS)); i++; continue; }
                case '*' -> { tokens.add(new Token(T.STAR)); i++; continue; }
                case '%' -> { tokens.add(new Token(T.PERCENT)); i++; continue; }
                default -> {}
            }
            // Line comments: // or #
            if (c == '#' || (c == '/' && next == '/')) {
                while (i < n && src.charAt(i) != '\n') i++;
                continue;
            }
            if (c == '/') { tokens.add(new Token(T.SLASH)); i++; continue; }

            if (c == '"') {
                int start = i++;
                boolean closed = false;
                while (i < n) {
                    char ch = src.charAt(i);
                    if (ch == '\\') i += 2;
                    else if (ch == '"') { i++; closed = true; break; }
                    else i++;
                }
                if (i > n) i = n;
                String raw = src.substring(start, i);
                tokens.add(new Token(T.STR, jsonString(closed ? raw : raw + "\"", raw), -1));
                continue;
            }
            if (c == '\'') {
                i++;
                StringBuilder sb = new StringBuilder();
                while (i < n) {
                    char ch = src.charAt(i);
                    if (ch == '\\') {
                        i++;
                        if (i < n) {
                            char esc = src.charAt(i);
                            sb.append(switch (esc) { case 'n' -> '\n'; case 't' -> '\t'; default -> esc; });
                            i++;
                        }
                    } else if (ch == '\'') { i++; break; }
                    else { sb.append(ch); i++; }
                }
                tokens.add(new Token(T.STR, sb.toString(), -1));
                continue;
            }
            if (c == '-') {
                Token prev = tokens.isEmpty() ? null : tokens.get(tokens.size() - 1);
                boolean afterValue = prev != null && switch (prev.t()) {
                    case NUM, STR, IDENT, TYPE, RPAREN, RBRACK, TRUE, FALSE, NULL, STATE_VAR, BUILTIN_CALL -> true;
                    default -> false;
                };
                if (afterValue || !isDigit(next)) { tokens.add(new Token(T.MINUS)); i++; continue; }
            }
            if (isDigit(c) || (c == '-' && isDigit(next))) {
                int start = i;
                if (src.charAt(i) == '-') i++;
                while (i < n && isDigit(src.charAt(i))) i++;
                if (i + 1 < n && src.charAt(i) == '.' && isDigit(src.charAt(i + 1))) {
                    i++;
                    while (i < n && isDigit(src.charAt(i))) i++;
                }
                if (i < n && (src.charAt(i) == 'e' || src.charAt(i) == 'E')) {
                    i++;
                    if (i < n && (src.charAt(i) == '+' || src.charAt(i) == '-')) i++;
                    while (i < n && isDigit(src.charAt(i))) i++;
                }
                tokens.add(new Token(T.NUM, Js.parseNumber(src.substring(start, i)), -1));
                continue;
            }
            if (c == '$' && isAlpha(next)) {
                int start = i++;
                while (i < n && isAlnum(src.charAt(i))) i++;
                tokens.add(new Token(T.STATE_VAR, src.substring(start, i), start));
                continue;
            }
            if (isAlpha(c)) {
                int start = i;
                while (i < n && isAlnum(src.charAt(i))) i++;
                String word = src.substring(start, i);
                switch (word) {
                    case "true" -> tokens.add(new Token(T.TRUE));
                    case "false" -> tokens.add(new Token(T.FALSE));
                    case "null" -> tokens.add(new Token(T.NULL));
                    default -> tokens.add(new Token(c >= 'A' && c <= 'Z' ? T.TYPE : T.IDENT, word, start));
                }
                continue;
            }
            if (c == '@' && isAlpha(next)) {
                i++;
                int start = i;
                while (i < n && isAlnum(src.charAt(i))) i++;
                tokens.add(new Token(T.BUILTIN_CALL, src.substring(start, i), -1));
                continue;
            }
            i++; // any other character is skipped
        }
        tokens.add(new Token(T.EOF, null, n));
        return tokens;
    }

    /**
     * JSON.parse of a double-quoted literal, except that raw control characters are kept: strings may hold raw
     * newlines (section 1.4), and their escapes still apply (the reference falls back to raw text there).
     * On failure the raw text minus its outer quotes.
     */
    static String jsonString(String json, String raw) {
        StringBuilder sb = new StringBuilder();
        int n = json.length();
        boolean ok = n >= 2 && json.charAt(0) == '"' && json.charAt(n - 1) == '"';
        for (int i = 1; ok && i < n - 1; i++) {
            char c = json.charAt(i);
            if (c == '"') { ok = false; break; }
            if (c != '\\') { sb.append(c); continue; }
            if (++i >= n - 1) { ok = false; break; }
            char e = json.charAt(i);
            switch (e) {
                case '"' -> sb.append('"');
                case '\\' -> sb.append('\\');
                case '/' -> sb.append('/');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'u' -> {
                    if (i + 4 >= n) { ok = false; break; }
                    String hex = json.substring(i + 1, i + 5);
                    if (!hex.matches("[0-9a-fA-F]{4}")) { ok = false; break; }
                    sb.append((char) Integer.parseInt(hex, 16));
                    i += 4;
                }
                default -> ok = false;
            }
        }
        if (ok) return sb.toString();
        String s = raw;
        if (s.startsWith("\"")) s = s.substring(1);
        if (s.endsWith("\"")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
