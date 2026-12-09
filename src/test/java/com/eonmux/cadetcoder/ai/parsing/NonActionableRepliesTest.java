package com.eonmux.cadetcoder.ai.parsing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NonActionableRepliesTest {

    @Test
    void aReplyAdmittingItCannotActIsNotActionable() {
        assertThat(NonActionableReplies.isNonActionable("sorry, i'm not sure which file you mean")).isTrue();
        assertThat(NonActionableReplies.isNonActionable("could you be more specific?")).isTrue();
    }

    @Test
    void aReplyThatActsIsActionable() {
        assertThat(NonActionableReplies.isNonActionable("i will read the file now")).isFalse();
    }
}
