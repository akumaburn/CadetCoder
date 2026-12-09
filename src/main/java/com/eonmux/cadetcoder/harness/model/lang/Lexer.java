package com.eonmux.cadetcoder.harness.model.lang;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * Turns a model's source into tokens.
 *
 * <p>Deliberately small. The language has no imports, no string interpolation and no way to name
 * anything outside itself, so there is nothing here that could reach the host -- which is what makes
 * running a model the LLM wrote an ordinary operation rather than a sandboxing problem.</p>
 */
final class Lexer {

    private static final Map<String, TokenType> KEYWORDS = Map.ofEntries(
            Map.entry("fn", TokenType.FN),
            Map.entry("let", TokenType.LET),
            Map.entry("return", TokenType.RETURN),
            Map.entry("if", TokenType.IF),
            Map.entry("else", TokenType.ELSE),
            Map.entry("while", TokenType.WHILE),
            Map.entry("for", TokenType.FOR),
            Map.entry("in", TokenType.IN),
            Map.entry("break", TokenType.BREAK),
            Map.entry("continue", TokenType.CONTINUE),
            Map.entry("hidden", TokenType.HIDDEN),
            Map.entry("true", TokenType.TRUE),
            Map.entry("false", TokenType.FALSE),
            Map.entry("null", TokenType.NULL));

    /** The characters that are a token on their own. */
    private static final Map<Character, TokenType> SINGLE = Map.ofEntries(
            Map.entry('+', TokenType.PLUS),
            Map.entry('-', TokenType.MINUS),
            Map.entry('*', TokenType.STAR),
            Map.entry('/', TokenType.SLASH),
            Map.entry('%', TokenType.PERCENT),
            Map.entry('?', TokenType.QUESTION),
            Map.entry(':', TokenType.COLON),
            Map.entry('.', TokenType.DOT),
            Map.entry(',', TokenType.COMMA),
            Map.entry(';', TokenType.SEMICOLON),
            Map.entry('(', TokenType.LEFT_PAREN),
            Map.entry(')', TokenType.RIGHT_PAREN),
            Map.entry('[', TokenType.LEFT_BRACKET),
            Map.entry(']', TokenType.RIGHT_BRACKET),
            Map.entry('{', TokenType.LEFT_BRACE),
            Map.entry('}', TokenType.RIGHT_BRACE));

    /** An operator that means one thing alone and another when followed by {@code =}. */
    private record Doubled(TokenType alone, TokenType withEquals) {
    }

    private static final Map<Character, Doubled> DOUBLED = Map.of(
            '!', new Doubled(TokenType.BANG, TokenType.BANG_EQUAL),
            '=', new Doubled(TokenType.EQUAL, TokenType.EQUAL_EQUAL),
            '<', new Doubled(TokenType.LESS, TokenType.LESS_EQUAL),
            '>', new Doubled(TokenType.GREATER, TokenType.GREATER_EQUAL));

    /** The characters that are only a token when written twice. */
    private static final Map<Character, TokenType> PAIRED = Map.of(
            '&', TokenType.AND_AND,
            '|', TokenType.OR_OR);

    /** What each escape a string may carry stands for, apart from a unicode escape. */
    private static final Map<Character, Character> ESCAPES = Map.of(
            'n', '\n',
            't', '\t',
            'r', '\r',
            '0', (char) 0,
            '"', '"',
            '\\', '\\');

    private final String      source;
    private final List<Token> tokens = new ArrayList<>();

    private int position;
    private int line   = 1;
    private int column = 1;

    /** Where the token being read began. */
    private int startLine;
    private int startColumn;

    Lexer(String source) {
        this.source = source;
    }

    /** Every word the language reserves, so what describes it can be checked against it. */
    static Set<String> keywords() {
        return KEYWORDS.keySet();
    }

    List<Token> scan() {
        while (!atEnd()) {
            skipBlanksAndComments();
            if (atEnd()) {
                break;
            }
            scanToken();
        }
        tokens.add(new Token(TokenType.END, "", null, line, column));
        return List.copyOf(tokens);
    }

    private void skipBlanksAndComments() {
        while (!atEnd()) {
            if (blank(peek())) {
                advance();
            } else if (!skippedComment()) {
                return;
            }
        }
    }

    private static boolean blank(int c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    /**
     * Skips the comment that starts here, if one does.
     *
     * @return whether there was one
     */
    private boolean skippedComment() {
        if (peek() != '/') {
            return false;
        }
        if (peekNext() == '/') {
            while (ahead(c -> c != '\n')) {
                advance();
            }
            return true;
        }
        if (peekNext() == '*') {
            skipBlockComment();
            return true;
        }
        return false;
    }

    private void skipBlockComment() {
        int startLine   = line;
        int startColumn = column;
        advance();
        advance();
        while (!atEnd() && !(peek() == '*' && peekNext() == '/')) {
            advance();
        }
        if (atEnd()) {
            throw new ModelSyntaxException("unterminated comment", startLine, startColumn);
        }
        advance();
        advance();
    }

    private void scanToken() {
        startLine   = line;
        startColumn = column;
        char      c      = advance();
        TokenType single = SINGLE.get(c);
        if (single != null) {
            add(single, String.valueOf(c), null);
            return;
        }
        Doubled doubled = DOUBLED.get(c);
        if (doubled != null) {
            maybeDoubled(c, doubled);
            return;
        }
        TokenType paired = PAIRED.get(c);
        if (paired != null) {
            pair(c, paired);
        } else if (c == '"') {
            string();
        } else {
            word(c);
        }
    }

    private void add(TokenType type, String text, Object value) {
        tokens.add(new Token(type, text, value, startLine, startColumn));
    }

    private ModelSyntaxException failure(String message) {
        return new ModelSyntaxException(message, startLine, startColumn);
    }

    /**
     * Reads an operator that means one thing alone and another when followed by {@code =}.
     *
     * <p>{@link #match} consumes, so the second character has to be read exactly once and the
     * token chosen from what that read found.</p>
     */
    private void maybeDoubled(char first, Doubled meanings) {
        boolean equals = match('=');
        add(equals ? meanings.withEquals() : meanings.alone(),
            equals ? first + "=" : String.valueOf(first), null);
    }

    private void pair(char expected, TokenType type) {
        String text = String.valueOf(expected) + expected;
        if (!match(expected)) {
            throw failure("expected " + text);
        }
        add(type, text, null);
    }

    private void string() {
        StringBuilder value = new StringBuilder();
        while (ahead(c -> c != '"')) {
            char c = advance();
            if (c == '\n') {
                throw failure("a string may not span lines");
            }
            value.append(c == '\\' ? escape() : c);
        }
        if (atEnd()) {
            throw failure("unterminated string");
        }
        advance();
        add(TokenType.STRING, value.toString(), value.toString());
    }

    private char escape() {
        if (atEnd()) {
            throw failure("unterminated escape");
        }
        char c = advance();
        if (c == 'u') {
            return unicode();
        }
        Character meant = ESCAPES.get(c);
        if (meant == null) {
            throw failure("unknown escape \\" + c);
        }
        return meant;
    }

    private char unicode() {
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < 4 && !atEnd(); i++) {
            hex.append(advance());
        }
        try {
            return (char) Integer.parseInt(hex.toString(), 16);
        } catch (NumberFormatException e) {
            throw new ModelSyntaxException("bad unicode escape \\u" + hex, startLine, startColumn,
                                           e);
        }
    }

    private void word(char first) {
        if (Character.isDigit(first)) {
            number(first);
            return;
        }
        if (!Character.isLetter(first) && first != '_') {
            throw failure("unexpected character '" + first + "'");
        }
        StringBuilder text = new StringBuilder().append(first);
        while (ahead(c -> Character.isLetterOrDigit(c) || c == '_')) {
            text.append(advance());
        }
        String    word = text.toString();
        TokenType type = KEYWORDS.getOrDefault(word, TokenType.IDENTIFIER);
        Object    value = switch (type) {
            case TRUE  -> Boolean.TRUE;
            case FALSE -> Boolean.FALSE;
            default    -> null;
        };
        add(type, word, value);
    }

    private void number(char first) {
        StringBuilder text = new StringBuilder().append(first);
        while (ahead(c -> Character.isDigit(c) || c == '.')) {
            text.append(advance());
        }
        if (ahead(c -> c == 'e' || c == 'E')) {
            text.append(exponent());
        }
        try {
            add(TokenType.NUMBER, text.toString(), Double.parseDouble(text.toString()));
        } catch (NumberFormatException e) {
            throw new ModelSyntaxException("not a number: " + text, startLine, startColumn, e);
        }
    }

    /** Reads the exponent of a number: its {@code e}, a sign if it has one, and its digits. */
    private String exponent() {
        StringBuilder text = new StringBuilder().append(advance());
        if (ahead(c -> c == '+' || c == '-')) {
            text.append(advance());
        }
        while (ahead(Character::isDigit)) {
            text.append(advance());
        }
        return text.toString();
    }

    /** Whether there is more source, and the next character is one of these. */
    private boolean ahead(IntPredicate wanted) {
        return !atEnd() && wanted.test(peek());
    }

    private boolean match(char expected) {
        if (atEnd() || peek() != expected) {
            return false;
        }
        advance();
        return true;
    }

    private char peek() {
        return source.charAt(position);
    }

    private char peekNext() {
        return position + 1 < source.length() ? source.charAt(position + 1) : '\0';
    }

    private char advance() {
        char c = source.charAt(position++);
        if (c == '\n') {
            line++;
            column = 1;
        } else {
            column++;
        }
        return c;
    }

    private boolean atEnd() {
        return position >= source.length();
    }
}
