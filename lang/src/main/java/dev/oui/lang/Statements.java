package dev.oui.lang;

import dev.oui.lang.Lexer.T;
import dev.oui.lang.Lexer.Token;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Statement boundaries (language.md, section 1.4) and implicit closing (section 4, rule 2). */
public final class Statements {
    private Statements() {}

    public record RawStmt(String id, T idTokenType, List<Token> tokens, int start, int end) {}

    public record Closed(String text, boolean wasIncomplete) {}

    /** Close an unterminated string and unclosed brackets so streamed text parses. */
    public static Closed autoClose(String input) {
        Deque<Character> stack = new ArrayDeque<>();
        char inStr = 0;
        boolean esc = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (esc) { esc = false; continue; }
            if (c == '\\' && inStr != 0) { esc = true; continue; }
            if (inStr != 0) { if (c == inStr) inStr = 0; continue; }
            if (c == '"' || c == '\'') { inStr = c; continue; }
            if (c == '(' || c == '[' || c == '{') stack.push(c);
            else if (c == ')' && !stack.isEmpty() && stack.peek() == '(') stack.pop();
            else if (c == ']' && !stack.isEmpty() && stack.peek() == '[') stack.pop();
            else if (c == '}' && !stack.isEmpty() && stack.peek() == '{') stack.pop();
        }
        boolean incomplete = inStr != 0 || !stack.isEmpty();
        if (!incomplete) return new Closed(input, false);
        StringBuilder out = new StringBuilder(input);
        if (inStr != 0) {
            if (esc) out.append('\\');
            out.append(inStr);
        }
        while (!stack.isEmpty()) {
            char open = stack.pop();
            out.append(open == '(' ? ')' : open == '[' ? ']' : '}');
        }
        return new Closed(out.toString(), true);
    }

    /** Split tokens into {@code name = expression} statements; other lines are skipped. */
    public static List<RawStmt> split(List<Token> tokens) {
        List<RawStmt> stmts = new ArrayList<>();
        int pos = 0, size = tokens.size();
        while (pos < size) {
            while (pos < size && tokens.get(pos).t() == T.NEWLINE) pos++;
            if (pos >= size || tokens.get(pos).t() == T.EOF) break;
            Token tok = tokens.get(pos);
            if (tok.t() != T.IDENT && tok.t() != T.TYPE && tok.t() != T.STATE_VAR) {
                pos = skipLine(tokens, pos);
                continue;
            }
            pos++;
            if (pos >= size || tokens.get(pos).t() != T.EQUALS) {
                pos = skipLine(tokens, pos);
                continue;
            }
            pos++;
            List<Token> expr = new ArrayList<>();
            int depth = 0, ternary = 0;
            boolean elseEmpty = false; // after a ternary's ':', until its operand starts (section 1.4, rule 3)
            while (pos < size && tokens.get(pos).t() != T.EOF) {
                T tt = tokens.get(pos).t();
                if (tt == T.NEWLINE && depth <= 0 && ternary <= 0 && !elseEmpty) {
                    int peek = pos + 1;
                    while (peek < size && tokens.get(peek).t() == T.NEWLINE) peek++;
                    T nextT = peek < size ? tokens.get(peek).t() : T.EOF;
                    if (nextT == T.QUESTION || (nextT == T.COLON && ternary > 0)) { pos++; continue; }
                    break;
                }
                if (tt == T.NEWLINE) { pos++; continue; }
                elseEmpty = false;
                if (tt == T.LPAREN || tt == T.LBRACK || tt == T.LBRACE) depth++;
                else if ((tt == T.RPAREN || tt == T.RBRACK || tt == T.RBRACE) && depth > 0) depth--;
                else if (tt == T.QUESTION && depth == 0) ternary++;
                else if (tt == T.COLON && depth == 0 && ternary > 0) { ternary--; elseEmpty = true; }
                expr.add(tokens.get(pos++));
            }
            if (!expr.isEmpty()) {
                int end = pos < size ? tokens.get(pos).start() : -1;
                stmts.add(new RawStmt((String) tok.v(), tok.t(), expr, tok.start(), end));
            }
        }
        return stmts;
    }

    private static int skipLine(List<Token> tokens, int pos) {
        while (pos < tokens.size() && tokens.get(pos).t() != T.NEWLINE && tokens.get(pos).t() != T.EOF) pos++;
        return pos;
    }
}
