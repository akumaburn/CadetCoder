package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class PushRequestTest {

    @Test
    public void readsEveryFlagInEitherSpelling() {
        PushRequest request = PushRequest.parse(new String[] {"--force", "-u", "--branch", "main"});

        assertThat(request).isEqualTo(new PushRequest(true, true, "main"));
    }

    @Test
    public void anEmptyVectorAsksForAPlainPush() {
        assertThat(PushRequest.parse(new String[0])).isEqualTo(new PushRequest(false, false, null));
    }

    @Test
    public void aBranchFlagWithNothingAfterItSetsNoBranch() {
        assertThat(PushRequest.parse(new String[] {"-b"}).branch()).isNull();
    }

    @Test
    public void nullEntriesAreSkipped() {
        assertThat(PushRequest.parse(new String[] {null, "-f", null}))
                .isEqualTo(new PushRequest(true, false, null));
    }

    @Test
    public void argumentsNameOnlyTheOptionsThatAreSetInBranchForceUpstreamOrder() {
        assertThat(new PushRequest(true, true, "release").arguments())
                .containsExactly("--branch", "release", "--force", "--set-upstream");
        assertThat(new PushRequest(false, false, null).arguments()).isEmpty();
    }

    @Test
    public void argumentsReadBackAsTheSameRequest() {
        PushRequest request = new PushRequest(false, true, "topic");

        assertThat(PushRequest.parse(request.arguments())).isEqualTo(request);
    }

    @Test
    public void wordsThatAreNotOptionsAreStray() {
        assertThat(PushRequest.strayPositionals(new String[] {"-b", "main", "to", "origin"}))
                .containsExactly("to", "origin");
    }

    @Test
    public void aBranchFlagWithNoValueIsItselfStray() {
        assertThat(PushRequest.strayPositionals(new String[] {"-u", "-b"})).containsExactly("-b");
    }

    @Test
    public void aNullVectorHasNoStrayWords() {
        assertThat(PushRequest.strayPositionals(null)).isEmpty();
    }
}
