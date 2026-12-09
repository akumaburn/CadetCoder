package com.eonmux.cadetcoder.harness.model.lang;

import java.util.List;

/**
 * The tokens of a model, read once from the first to the last.
 *
 * <p>Every complaint about what was found names it as it was written, or as the end of the model,
 * so a model author is told what the parser saw rather than which rule it was trying.</p>
 */
final class TokenStream {

    private final List<Token> tokens;

    private int position;

    /**
     * @param tokens what the lexer read, ending with {@link TokenType#END}
     */
    TokenStream(List<Token> tokens) {
        this.tokens = List.copyOf(tokens);
    }

    /** The token about to be read. */
    Token peek() {
        return tokens.get(position);
    }

    /** Reads the next token. */
    Token advance() {
        return tokens.get(position++);
    }

    /** Whether the next token is of this type. */
    boolean check(TokenType type) {
        return peek().type() == type;
    }

    /**
     * Reads the next token if it is of this type.
     *
     * @return whether it was
     */
    boolean match(TokenType type) {
        if (!check(type)) {
            return false;
        }
        advance();
        return true;
    }

    /**
     * Reads the next token, which has to be of this type.
     *
     * @param type    what the grammar needs here
     * @param message what to say when it is not there
     * @return the token
     * @throws ModelSyntaxException if the next token is of another type
     */
    Token consume(TokenType type, String message) {
        if (check(type)) {
            return advance();
        }
        throw error(peek(), message);
    }

    /**
     * A complaint about a token, naming what was found.
     *
     * @param token   what was found
     * @param message what was expected instead
     * @return the complaint, to be thrown
     */
    static ModelSyntaxException error(Token token, String message) {
        String found = token.type() == TokenType.END ? "end of the model" : "'" + token.text() + "'";
        return new ModelSyntaxException(message + ", found " + found, token.line(), token.column());
    }
}
