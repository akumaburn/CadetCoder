package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins how an argument vector, as handed to {@code main}, is routed.
 */
public class InputRouterArgvTest {

    private static final Set<String> KNOWN = Set.of("read", "ls", "grep");

    private static InputRouter.Routed route(InputRouter.Mode mode, String... argv) {
        return InputRouter.route(argv, KNOWN, mode);
    }

    @Test
    public void aBlankOrMissingFirstTokenRoutesToNothing() {
        assertThat(InputRouter.route((String[]) null, KNOWN, InputRouter.Mode.ARGV).isEmpty())
                .isTrue();
        assertThat(route(InputRouter.Mode.ARGV).isEmpty()).isTrue();
        assertThat(route(InputRouter.Mode.ARGV, "  ", "read").isEmpty()).isTrue();
        assertThat(route(InputRouter.Mode.ARGV, "/").isEmpty()).isTrue();
    }

    @Test
    public void aDoubleSlashEscapesTheFirstTokenIntoAMessage() {
        InputRouter.Routed routed = route(InputRouter.Mode.ARGV, "//etc/hosts", "is", "odd");

        assertThat(routed.isChat()).isTrue();
        assertThat(routed.getText()).isEqualTo("/etc/hosts is odd");
        assertThat(routed.getShadowedCommand()).isNull();
    }

    @Test
    public void aWholeCommandLineInTheFirstTokenIsSplitIntoNameAndArguments() {
        InputRouter.Routed routed = route(InputRouter.Mode.ARGV, "/ls src", "--all");

        assertThat(routed.isCommand()).isTrue();
        assertThat(routed.getName()).isEqualTo("ls");
        assertThat(routed.getArgs()).containsExactly("src", "--all");
        assertThat(routed.isExplicit()).isTrue();
        assertThat(routed.isKnown()).isTrue();
    }

    @Test
    public void anExplicitUnregisteredNameIsACommandThatIsNotKnown() {
        InputRouter.Routed routed = route(InputRouter.Mode.CONVERSATION, "/nosuch", "x");

        assertThat(routed.isCommand()).isTrue();
        assertThat(routed.getName()).isEqualTo("nosuch");
        assertThat(routed.getArgs()).containsExactly("x");
        assertThat(routed.isExplicit()).isTrue();
        assertThat(routed.isKnown()).isFalse();
    }

    @Test
    public void aBareRegisteredNameDispatchesOnTheCommandLine() {
        InputRouter.Routed routed = route(InputRouter.Mode.ARGV, "READ", "class Foo");

        assertThat(routed.isCommand()).isTrue();
        assertThat(routed.getName()).isEqualTo("read");
        assertThat(routed.getArgs()).containsExactly("class Foo");
        assertThat(routed.isExplicit()).isFalse();
        assertThat(routed.isKnown()).isTrue();
    }

    @Test
    public void aBareRegisteredNameInAConversationIsAMessageThatNamesIt() {
        InputRouter.Routed routed = route(InputRouter.Mode.CONVERSATION, "read", "the", "docs");

        assertThat(routed.isChat()).isTrue();
        assertThat(routed.getText()).isEqualTo("read the docs");
        assertThat(routed.getShadowedCommand()).isEqualTo("read");
    }

    @Test
    public void aBareUnregisteredWordIsAMessageThatShadowsNothing() {
        InputRouter.Routed routed = route(InputRouter.Mode.ARGV, "what", "is", "this");

        assertThat(routed.isChat()).isTrue();
        assertThat(routed.getText()).isEqualTo("what is this");
        assertThat(routed.getShadowedCommand()).isNull();
        assertThat(routed.getArgs()).isEmpty();
    }
}
