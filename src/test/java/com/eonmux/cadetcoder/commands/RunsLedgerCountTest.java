package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How many transitions {@code runs ledger} prints for what was typed after the run's name.
 */
public class RunsLedgerCountTest {

    @Test
    public void noCountGivesTheDefault() {
        assertThat(RunsCommand.transitionCount(null)).hasValue(20);
    }

    @Test
    public void aCountIsReadWithTheSpaceAroundItIgnored() {
        assertThat(RunsCommand.transitionCount(" 7 ")).hasValue(7);
    }

    @Test
    public void aCountBelowOneShowsOneTransition() {
        assertThat(RunsCommand.transitionCount("-3")).hasValue(1);
    }

    @Test
    public void textThatIsNotANumberGivesNoCount() {
        assertThat(RunsCommand.transitionCount("many")).isEmpty();
    }
}
