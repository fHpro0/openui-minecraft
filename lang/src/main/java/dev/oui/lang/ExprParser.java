package dev.oui.lang;

import dev.oui.lang.Lexer.T;
import dev.oui.lang.Lexer.Token;
import dev.oui.lang.Node.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Pratt parser for one statement's expression (language.md, sections 1.5 and 1.6). */
public final class ExprParser {
    private static final int TERNARY = 1, OR = 2, AND = 3, EQ = 4, CMP = 5, ADD = 6, MUL = 7, UNARY = 8, MEMBER = 9;
    private static final Token EOF = new Token(T.EOF, null, -1);

    private final List<Token> tokens;
    private int pos;

    private ExprParser(List<Token> tokens) { this.tokens = tokens; }

    public static Node parse(List<Token> tokens) {
        return new ExprParser(tokens).expr(0);
    }

    private Token cur() { return pos < tokens.size() ? tokens.get(pos) : EOF; }
    private Token peek(int ahead) { return pos + ahead < tokens.size() ? tokens.get(pos + ahead) : null; }
    private Token adv() { Token t = cur(); pos++; return t; }
    private void eat(T kind) { if (cur().t() == kind) pos++; }

    private static int infixPrec(Token tok) {
        return switch (tok.t()) {
            case QUESTION -> TERNARY;
            case OR -> OR;
            case AND -> AND;
            case EQ_EQ, NOT_EQ -> EQ;
            case GREATER, LESS, GREATER_EQ, LESS_EQ -> CMP;
            case PLUS, MINUS -> ADD;
            case STAR, SLASH, PERCENT -> MUL;
            case DOT, LBRACK -> MEMBER;
            default -> 0;
        };
    }

    private Node expr(int minPrec) {
        Node left = prefix();
        while (infixPrec(cur()) > minPrec) left = infix(left);
        return left;
    }

    private Node prefix() {
        Token tok = cur();
        switch (tok.t()) {
            case STR -> { adv(); return new Str((String) tok.v()); }
            case NUM -> { adv(); return new Num((Double) tok.v()); }
            case TRUE -> { adv(); return new Bool(true); }
            case FALSE -> { adv(); return new Bool(false); }
            case NULL -> { adv(); return Null.INSTANCE; }
            case LBRACK -> { return array(); }
            case LBRACE -> { return object(); }
            case STATE_VAR -> {
                String name = (String) tok.v();
                adv();
                if (cur().t() == T.EQUALS) {
                    adv();
                    return new Assign(name, expr(0));
                }
                return new StateRef(name);
            }
            case TYPE -> {
                String name = (String) tok.v();
                Token next = peek(1);
                // Built-ins need the @ prefix; only Action works without it.
                if (next != null && next.t() == T.LPAREN && (!Builtins.isBuiltin(name) || name.equals("Action"))) return call();
                adv();
                return new Ref(name);
            }
            case BUILTIN_CALL -> {
                Token next = peek(1);
                if (next != null && next.t() == T.LPAREN) {
                    Comp c = call();
                    if (!Builtins.isBuiltin(c.name)) c.fn = true;
                    return c;
                }
                adv();
                return new Ref((String) tok.v());
            }
            case IDENT -> { adv(); return new Ref((String) tok.v()); }
            case NOT -> { adv(); return new UnaryOp("!", expr(UNARY)); }
            case MINUS -> { adv(); return new UnaryOp("-", expr(UNARY)); }
            case LPAREN -> {
                adv();
                Node inner = expr(0);
                eat(T.RPAREN);
                return inner;
            }
            default -> { adv(); return Null.INSTANCE; }
        }
    }

    private Node infix(Node left) {
        Token tok = cur();
        switch (tok.t()) {
            case PLUS -> { adv(); return new BinOp("+", left, expr(ADD)); }
            case MINUS -> { adv(); return new BinOp("-", left, expr(ADD)); }
            case STAR -> { adv(); return new BinOp("*", left, expr(MUL)); }
            case SLASH -> { adv(); return new BinOp("/", left, expr(MUL)); }
            case PERCENT -> { adv(); return new BinOp("%", left, expr(MUL)); }
            case EQ_EQ -> { adv(); return new BinOp("==", left, expr(EQ)); }
            case NOT_EQ -> { adv(); return new BinOp("!=", left, expr(EQ)); }
            case GREATER -> { adv(); return new BinOp(">", left, expr(CMP)); }
            case LESS -> { adv(); return new BinOp("<", left, expr(CMP)); }
            case GREATER_EQ -> { adv(); return new BinOp(">=", left, expr(CMP)); }
            case LESS_EQ -> { adv(); return new BinOp("<=", left, expr(CMP)); }
            case AND -> { adv(); return new BinOp("&&", left, expr(AND)); }
            case OR -> { adv(); return new BinOp("||", left, expr(OR)); }
            case QUESTION -> {
                adv();
                Node then = expr(0);
                eat(T.COLON);
                return new Ternary(left, then, expr(0));
            }
            case DOT -> {
                adv();
                Token f = adv();
                String field = switch (f.t()) {
                    case IDENT, TYPE, STR -> (String) f.v();
                    case NUM -> Js.toStr(f.v());
                    case STATE_VAR -> ((String) f.v()).substring(1);
                    default -> "?";
                };
                return new Member(left, field);
            }
            case LBRACK -> {
                adv();
                Node index = expr(0);
                eat(T.RBRACK);
                return new Index(left, index);
            }
            default -> { return left; }
        }
    }

    private Comp call() {
        String name = (String) cur().v();
        adv();
        eat(T.LPAREN);
        List<Node> args = new ArrayList<>();
        while (cur().t() != T.RPAREN && cur().t() != T.EOF) {
            args.add(expr(0));
            if (cur().t() == T.COMMA) adv();
        }
        eat(T.RPAREN);
        return new Comp(name, args);
    }

    private Node array() {
        adv();
        List<Node> els = new ArrayList<>();
        while (cur().t() != T.RBRACK && cur().t() != T.EOF) {
            els.add(expr(0));
            if (cur().t() == T.COMMA) adv();
        }
        eat(T.RBRACK);
        return new Arr(els);
    }

    private Node object() {
        adv();
        List<Map.Entry<String, Node>> entries = new ArrayList<>();
        while (cur().t() != T.RBRACE && cur().t() != T.EOF) {
            Token k = adv();
            String key = switch (k.t()) {
                case IDENT, STR, TYPE -> (String) k.v();
                case NUM -> Js.toStr(k.v());
                case STATE_VAR -> ((String) k.v()).substring(1);
                default -> "?";
            };
            eat(T.COLON);
            entries.add(new java.util.AbstractMap.SimpleImmutableEntry<>(key, expr(0)));
            if (cur().t() == T.COMMA) adv();
        }
        eat(T.RBRACE);
        return new Obj(entries);
    }
}
