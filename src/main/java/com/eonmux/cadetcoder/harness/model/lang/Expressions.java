package com.eonmux.cadetcoder.harness.model.lang;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Reads the expressions of a model, from the loosest-binding operator to a single value.
 *
 * <p>Each level of precedence is one method, so the grammar can be read off the method names: a
 * ternary is made of {@code ||}, which is made of {@code &&}, and so on down to a value. The
 * choices an expression makes -- a ternary, {@code &&} and {@code ||} -- are arms, recorded as they
 * are read.</p>
 */
final class Expressions {

    /** The tokens that are a value written as itself. */
    private static final Set<TokenType> LITERALS = EnumSet.of(TokenType.NUMBER, TokenType.STRING,
                                                              TokenType.TRUE, TokenType.FALSE,
                                                              TokenType.NULL);

    private final TokenStream                 tokens;
    private final NameScopes                  names;
    private final ArmLog                      arms;
    private final Function<Token, FunctionDef> lambdas;

    /**
     * @param tokens  what is being read
     * @param names   the names in view, which every name an expression uses has to be one of
     * @param arms    where the choices an expression makes are recorded
     * @param lambdas reads a function with no name, from the {@code fn} that opens it
     */
    Expressions(TokenStream tokens, NameScopes names, ArmLog arms,
                Function<Token, FunctionDef> lambdas) {
        this.tokens  = tokens;
        this.names   = names;
        this.arms    = arms;
        this.lambdas = lambdas;
    }

    /** Reads one expression, at the lowest precedence. */
    Expr expression() {
        return ternary();
    }

    private Expr ternary() {
        Expr condition = or();
        if (!tokens.check(TokenType.QUESTION)) {
            return condition;
        }
        tokens.advance();
        String armId = "ifexp@" + condition.line() + ":" + condition.column();
        arms.branches(armId, "ifexp", condition);

        Expr whenTrue = expression();
        tokens.consume(TokenType.COLON, "expected ':' in a conditional expression");
        Expr whenFalse = expression();
        return new Expr.Ternary(condition, whenTrue, whenFalse, armId,
                                condition.line(), condition.column());
    }

    private Expr or() {
        Expr left = and();
        while (tokens.match(TokenType.OR_OR)) {
            left = logical("or", left, and());
        }
        return left;
    }

    private Expr and() {
        Expr left = equality();
        while (tokens.match(TokenType.AND_AND)) {
            left = logical("and", left, equality());
        }
        return left;
    }

    private Expr logical(String kind, Expr left, Expr right) {
        String armId = kind + "@" + left.line() + ":" + left.column();
        arms.branches(armId, kind, left);
        return new Expr.Logical(kind, left, right, armId, left.line(), left.column());
    }

    private Expr equality() {
        Expr left = comparison();
        while (tokens.check(TokenType.EQUAL_EQUAL) || tokens.check(TokenType.BANG_EQUAL)) {
            Token operator = tokens.advance();
            left = new Expr.Binary(operator.text(), left, comparison(), left.line(), left.column());
        }
        return left;
    }

    private Expr comparison() {
        Expr left = additive();
        while (tokens.check(TokenType.LESS) || tokens.check(TokenType.LESS_EQUAL)
               || tokens.check(TokenType.GREATER) || tokens.check(TokenType.GREATER_EQUAL)) {
            Token operator = tokens.advance();
            left = new Expr.Binary(operator.text(), left, additive(), left.line(), left.column());
        }
        return left;
    }

    private Expr additive() {
        Expr left = multiplicative();
        while (tokens.check(TokenType.PLUS) || tokens.check(TokenType.MINUS)) {
            Token operator = tokens.advance();
            left = new Expr.Binary(operator.text(), left, multiplicative(), left.line(), left.column());
        }
        return left;
    }

    private Expr multiplicative() {
        Expr left = unary();
        while (tokens.check(TokenType.STAR) || tokens.check(TokenType.SLASH) || tokens.check(TokenType.PERCENT)) {
            Token operator = tokens.advance();
            left = new Expr.Binary(operator.text(), left, unary(), left.line(), left.column());
        }
        return left;
    }

    private Expr unary() {
        if (tokens.check(TokenType.BANG) || tokens.check(TokenType.MINUS)) {
            Token operator = tokens.advance();
            return new Expr.Unary(operator.text(), unary(), operator.line(), operator.column());
        }
        return postfix();
    }

    private Expr postfix() {
        Expr value = primary();
        while (true) {
            if (tokens.match(TokenType.DOT)) {
                Token name = tokens.consume(TokenType.IDENTIFIER, "expected a field name after '.'");
                value = new Expr.Field(value, name.text(), value.line(), value.column());
            } else if (tokens.match(TokenType.LEFT_BRACKET)) {
                Expr index = expression();
                tokens.consume(TokenType.RIGHT_BRACKET, "expected ']'");
                value = new Expr.Index(value, index, value.line(), value.column());
            } else if (tokens.match(TokenType.LEFT_PAREN)) {
                value = new Expr.Call(value, arguments(), value.line(), value.column());
            } else {
                return value;
            }
        }
    }

    private List<Expr> arguments() {
        List<Expr> given = new ArrayList<>();
        if (!tokens.check(TokenType.RIGHT_PAREN)) {
            do {
                given.add(expression());
            } while (tokens.match(TokenType.COMMA));
        }
        tokens.consume(TokenType.RIGHT_PAREN, "expected ')' after arguments");
        return List.copyOf(given);
    }

    private Expr primary() {
        Token token = tokens.peek();
        if (LITERALS.contains(token.type())) {
            return literal(tokens.advance());
        }
        return switch (token.type()) {
            case IDENTIFIER   -> name(tokens.advance());
            case LEFT_PAREN   -> grouped();
            case LEFT_BRACKET -> listLiteral(tokens.advance());
            case LEFT_BRACE   -> objectLiteral(tokens.advance());
            case FN           -> lambda(tokens.advance());
            default           -> throw TokenStream.error(token, "expected a value");
        };
    }

    /** A value written as itself; the lexer has already read what it is, and null is nothing. */
    private static Expr literal(Token token) {
        return new Expr.Literal(token.value(), token.line(), token.column());
    }

    private Expr name(Token token) {
        names.require(token);
        return new Expr.Name(token.text(), token.line(), token.column());
    }

    /** An expression in parentheses, which are only there to group it. */
    private Expr grouped() {
        tokens.advance();
        Expr inner = expression();
        tokens.consume(TokenType.RIGHT_PAREN, "expected ')'");
        return inner;
    }

    private Expr lambda(Token keyword) {
        FunctionDef anonymous = lambdas.apply(keyword);
        return new Expr.Lambda(anonymous, keyword.line(), keyword.column());
    }

    private Expr listLiteral(Token open) {
        List<Expr> elements = new ArrayList<>();
        if (!tokens.check(TokenType.RIGHT_BRACKET)) {
            do {
                elements.add(expression());
            } while (tokens.match(TokenType.COMMA));
        }
        tokens.consume(TokenType.RIGHT_BRACKET, "expected ']'");
        return new Expr.ListLit(List.copyOf(elements), open.line(), open.column());
    }

    private Expr objectLiteral(Token open) {
        List<String> keys   = new ArrayList<>();
        List<Expr>   values = new ArrayList<>();
        if (!tokens.check(TokenType.RIGHT_BRACE)) {
            do {
                Token key = tokens.peek();
                if (key.type() != TokenType.STRING && key.type() != TokenType.IDENTIFIER) {
                    throw TokenStream.error(key, "expected a field name");
                }
                tokens.advance();
                tokens.consume(TokenType.COLON, "expected ':' after a field name");
                keys.add(key.text());
                values.add(expression());
            } while (tokens.match(TokenType.COMMA));
        }
        tokens.consume(TokenType.RIGHT_BRACE, "expected '}'");
        return new Expr.ObjectLit(List.copyOf(keys), List.copyOf(values), open.line(), open.column());
    }
}
