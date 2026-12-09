package com.eonmux.cadetcoder.harness.model.lang;

import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The parts the parser is built from: the tokens it reads, the names in view, and the arms it
 * numbers.
 *
 * <p>Each complaint names what was found where something else was needed, because the author of a
 * model is a language model reading the complaint back, and "found end of the model" is a different
 * mistake from "found ';'".</p>
 */
public class AModelIsReadOneTokenAtATimeTest {

    private static List<Token> tokens(String source) {
        return new Lexer(source).scan();
    }

    @Test
    public void aTokenOfTheRightTypeIsReadAndTheStreamMovesOn() {
        TokenStream stream = new TokenStream(tokens("let x"));

        Token keyword = stream.consume(TokenType.LET, "expected 'let'");

        assertThat(keyword.text()).isEqualTo("let");
        assertThat(stream.check(TokenType.IDENTIFIER)).isTrue();
    }

    @Test
    public void aTokenOfAnotherTypeIsNamedInTheComplaint() {
        TokenStream stream = new TokenStream(tokens("let ;"));
        stream.advance();

        assertThatThrownBy(() -> stream.consume(TokenType.IDENTIFIER, "expected a name"))
                .isInstanceOf(ModelSyntaxException.class)
                .hasMessage("line 1, column 5: expected a name, found ';'");
    }

    @Test
    public void runningOutIsCalledTheEndOfTheModel() {
        TokenStream stream = new TokenStream(tokens("fn"));
        stream.advance();

        assertThatThrownBy(() -> stream.consume(TokenType.IDENTIFIER, "expected a function name"))
                .hasMessage("line 1, column 3: expected a function name, found end of the model");
    }

    @Test
    public void matchReadsOnlyWhatItWasLookingFor() {
        TokenStream stream = new TokenStream(tokens("a , b"));

        boolean comma = stream.match(TokenType.COMMA);
        stream.advance();
        boolean afterName = stream.match(TokenType.COMMA);

        assertThat(comma).isFalse();
        assertThat(afterName).isTrue();
        assertThat(stream.peek().text()).isEqualTo("b");
    }

    @Test
    public void aFunctionDeclaredLaterIsAlreadyInView() {
        NameScopes names = new NameScopes(tokens("fn a() { return b(); } fn b() { return 1; }"));

        Token later = new Token(TokenType.IDENTIFIER, "b", null, 1, 17);

        assertThatCode(() -> names.require(later)).doesNotThrowAnyException();
        assertThat(names.isLocal("b")).isFalse();
    }

    @Test
    public void aLocalIsInViewOnlyUntilItsScopeCloses() {
        NameScopes names = new NameScopes(tokens(""));
        names.enter(List.of("state"));
        names.enter(List.of());
        names.declare("next");

        boolean inside = names.isLocal("next");
        names.leave();
        boolean after = names.isLocal("next");

        assertThat(inside).isTrue();
        assertThat(after).isFalse();
        assertThat(names.isLocal("state")).isTrue();
    }

    @Test
    public void aNameNothingAnswersToIsRefusedWhereItWasWritten() {
        NameScopes names = new NameScopes(tokens(""));

        assertThatThrownBy(() -> names.require(new Token(TokenType.IDENTIFIER, "System", null,
                                                         4, 9)))
                .isInstanceOf(ModelSyntaxException.class)
                .hasMessageStartingWith("line 4, column 9: unknown name 'System'");
    }

    @Test
    public void aLetOutsideAnyFunctionIsRefused() {
        NameScopes names = new NameScopes(tokens(""));

        assertThatThrownBy(() -> names.declare("x"))
                .hasMessage("a let must be inside a function");
    }

    @Test
    public void aChoiceIsTwoArmsThatShowTheLineTheyAreOn() {
        ArmLog log = new ArmLog(new String[] {"fn f(s) {", "    if (s.ok) { return 1; }", "}"});

        log.branches("if@2:5", "if", new Token(TokenType.IF, "if", null, 2, 5));

        assertThat(log.all()).containsExactly(
                new Arm("if@2:5/T", "if", 2, 5, "if (s.ok) { return 1; }"),
                new Arm("if@2:5/F", "if", 2, 5, "if (s.ok) { return 1; }"));
    }

    @Test
    public void anArmOnALineTheSourceDoesNotHaveShowsNothing() {
        ArmLog log = new ArmLog(new String[] {"fn f() { return 1; }"});

        log.add("fn:f@9:1", "fn", new Token(TokenType.FN, "fn", null, 9, 1));

        assertThat(log.all()).extracting(Arm::snippet).containsExactly("");
    }
}
