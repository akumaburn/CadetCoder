package com.eonmux.cadetcoder.harness.model.lang;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads tokens into a model, and refuses one that cannot possibly work.
 *
 * <h2>Why names are checked here</h2>
 *
 * <p>Every name a model uses must already be a parameter, a local, a function it declares, or a
 * builtin. Nothing else exists, so {@code System.exit(1)} is not a security question but a spelling
 * one -- there is no {@code System} to reach. Checking at parse time also keeps a typo from
 * surfacing halfway through a replay, where a crash looks like evidence against the theory rather
 * than a slip in writing it down.</p>
 *
 * <h2>Why arms are numbered here</h2>
 *
 * <p>Coverage is only meaningful if the set of rules a model states is fixed before it runs. Naming
 * each branch as it is read means the enumeration and the marks made at run time cannot drift apart:
 * they are the same identifiers, produced once.</p>
 */
final class Parser {

    /** What an anonymous function is called in a coverage report. */
    private static final String ANONYMOUS = "anon";

    private final TokenStream       tokens;
    private final String            source;
    private final NameScopes        names;
    private final ArmLog            arms;
    private final Expressions       expressions;
    private final Set<String>       hidden    = new LinkedHashSet<>();
    private final List<FunctionDef> functions = new ArrayList<>();

    private int loopDepth;

    Parser(String source, List<Token> tokens) {
        this.tokens      = new TokenStream(tokens);
        this.source      = source;
        this.names       = new NameScopes(tokens);
        this.arms        = new ArmLog(source.split("\n", -1));
        this.expressions = new Expressions(this.tokens, names, arms,
                                           keyword -> function(keyword, null));
    }

    Program parse() {
        while (!tokens.check(TokenType.END)) {
            if (tokens.match(TokenType.HIDDEN)) {
                hiddenDeclaration();
            } else if (tokens.check(TokenType.FN)) {
                functions.add(functionDeclaration());
            } else {
                throw TokenStream.error(tokens.peek(), "expected a function or a hidden declaration");
            }
        }
        return new Program(source, hidden, functions, arms.all());
    }

    private void hiddenDeclaration() {
        do {
            hidden.add(tokens.consume(TokenType.IDENTIFIER, "expected a field name").text());
        } while (tokens.match(TokenType.COMMA));
        tokens.consume(TokenType.SEMICOLON, "expected ';' after a hidden declaration");
    }

    private FunctionDef functionDeclaration() {
        Token keyword = tokens.consume(TokenType.FN, "expected 'fn'");
        Token name    = tokens.consume(TokenType.IDENTIFIER, "expected a function name");
        return function(keyword, name.text());
    }

    private FunctionDef function(Token keyword, String name) {
        String armId = "fn:" + (name == null ? ANONYMOUS : name)
                       + "@" + keyword.line() + ":" + keyword.column();
        arms.add(armId, "fn", keyword);

        tokens.consume(TokenType.LEFT_PAREN, "expected '(' after a function name");
        List<String> parameters = new ArrayList<>();
        if (!tokens.check(TokenType.RIGHT_PAREN)) {
            do {
                parameters.add(tokens.consume(TokenType.IDENTIFIER, "expected a parameter name").text());
            } while (tokens.match(TokenType.COMMA));
        }
        tokens.consume(TokenType.RIGHT_PAREN, "expected ')' after parameters");

        names.enter(parameters);
        int enclosingLoops = loopDepth;
        loopDepth = 0;
        List<Stmt> body = block();
        loopDepth = enclosingLoops;
        names.leave();
        return new FunctionDef(name, List.copyOf(parameters), body, armId,
                               keyword.line(), keyword.column());
    }

    private List<Stmt> block() {
        tokens.consume(TokenType.LEFT_BRACE, "expected '{'");
        names.enter(List.of());
        List<Stmt> statements = new ArrayList<>();
        while (!tokens.check(TokenType.RIGHT_BRACE) && !tokens.check(TokenType.END)) {
            statements.add(statement());
        }
        names.leave();
        tokens.consume(TokenType.RIGHT_BRACE, "expected '}'");
        return List.copyOf(statements);
    }

    private Stmt statement() {
        if (tokens.check(TokenType.LET)) {
            return letStatement();
        }
        if (tokens.check(TokenType.RETURN)) {
            return returnStatement();
        }
        if (tokens.check(TokenType.IF)) {
            return ifStatement();
        }
        if (tokens.check(TokenType.WHILE)) {
            return whileStatement();
        }
        if (tokens.check(TokenType.FOR)) {
            return forStatement();
        }
        if (tokens.check(TokenType.BREAK) || tokens.check(TokenType.CONTINUE)) {
            return loopExit();
        }
        return expressionStatement();
    }

    /** {@code break} or {@code continue}, which only a loop has anything to do with. */
    private Stmt loopExit() {
        Token keyword = insideALoop(tokens.advance());
        tokens.consume(TokenType.SEMICOLON, "expected ';' after '" + keyword.text() + "'");
        return keyword.type() == TokenType.BREAK
               ? new Stmt.Break(keyword.line(), keyword.column())
               : new Stmt.Continue(keyword.line(), keyword.column());
    }

    private Stmt letStatement() {
        Token keyword = tokens.advance();
        Token name    = tokens.consume(TokenType.IDENTIFIER, "expected a name after 'let'");
        tokens.consume(TokenType.EQUAL, "expected '=' after a name");
        Expr value = expressions.expression();
        tokens.consume(TokenType.SEMICOLON, "expected ';' after a let");
        names.declare(name.text());
        return new Stmt.Let(name.text(), value, keyword.line(), keyword.column());
    }

    private Stmt returnStatement() {
        Token keyword = tokens.advance();
        Expr  value   = tokens.check(TokenType.SEMICOLON) ? null : expressions.expression();
        tokens.consume(TokenType.SEMICOLON, "expected ';' after 'return'");
        return new Stmt.Return(value, keyword.line(), keyword.column());
    }

    private Stmt ifStatement() {
        Token keyword = tokens.advance();
        String armId  = "if@" + keyword.line() + ":" + keyword.column();
        arms.branches(armId, "if", keyword);

        tokens.consume(TokenType.LEFT_PAREN, "expected '(' after 'if'");
        Expr condition = expressions.expression();
        tokens.consume(TokenType.RIGHT_PAREN, "expected ')' after a condition");

        List<Stmt> whenTrue  = block();
        List<Stmt> whenFalse = List.of();
        if (tokens.match(TokenType.ELSE)) {
            whenFalse = tokens.check(TokenType.IF) ? List.of(ifStatement()) : block();
        }
        return new Stmt.If(condition, whenTrue, whenFalse, armId, keyword.line(), keyword.column());
    }

    private Stmt whileStatement() {
        Token  keyword = tokens.advance();
        String armId   = "while@" + keyword.line() + ":" + keyword.column();
        arms.branches(armId, "while", keyword);

        tokens.consume(TokenType.LEFT_PAREN, "expected '(' after 'while'");
        Expr condition = expressions.expression();
        tokens.consume(TokenType.RIGHT_PAREN, "expected ')' after a condition");

        loopDepth++;
        List<Stmt> body = block();
        loopDepth--;
        return new Stmt.While(condition, body, armId, keyword.line(), keyword.column());
    }

    private Stmt forStatement() {
        Token  keyword = tokens.advance();
        String armId   = "for@" + keyword.line() + ":" + keyword.column();
        arms.branches(armId, "for", keyword);

        tokens.consume(TokenType.LEFT_PAREN, "expected '(' after 'for'");
        Token variable = tokens.consume(TokenType.IDENTIFIER, "expected a loop variable");
        tokens.consume(TokenType.IN, "expected 'in' after a loop variable");
        Expr iterable = expressions.expression();
        tokens.consume(TokenType.RIGHT_PAREN, "expected ')' after the sequence");

        names.enter(List.of(variable.text()));
        loopDepth++;
        List<Stmt> body = block();
        loopDepth--;
        names.leave();
        return new Stmt.ForIn(variable.text(), iterable, body, armId,
                              keyword.line(), keyword.column());
    }

    private Stmt expressionStatement() {
        Expr target = expressions.expression();
        if (tokens.match(TokenType.EQUAL)) {
            if (target instanceof Expr.Name name && !names.isLocal(name.name())) {
                throw new ModelSyntaxException("'" + name.name() + "' is not a local; only a "
                                               + "parameter or a let can be assigned to",
                                               name.line(), name.column());
            }
            if (!(target instanceof Expr.Name || target instanceof Expr.Field
                  || target instanceof Expr.Index)) {
                throw new ModelSyntaxException("this cannot be assigned to",
                                               target.line(), target.column());
            }
            Expr value = expressions.expression();
            tokens.consume(TokenType.SEMICOLON, "expected ';' after an assignment");
            return new Stmt.Assign(target, value, target.line(), target.column());
        }
        tokens.consume(TokenType.SEMICOLON, "expected ';' after an expression");
        return new Stmt.ExprStmt(target, target.line(), target.column());
    }

    /** {@code break} and {@code continue} outside a loop would unwind into whatever called it. */
    private Token insideALoop(Token keyword) {
        if (loopDepth == 0) {
            throw new ModelSyntaxException("'" + keyword.text() + "' is only meaningful inside a loop",
                                           keyword.line(), keyword.column());
        }
        return keyword;
    }
}
