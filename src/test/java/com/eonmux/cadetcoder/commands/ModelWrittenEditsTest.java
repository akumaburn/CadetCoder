package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * When a {@code multiedit} request has to be turned into operations by the model.
 */
public class ModelWrittenEditsTest {

    @Test
    public void aSingleArgumentIsARequestInWords() {
        assertThat(ModelWrittenEdits.areNeededFor(new String[] {"rename a to b"})).isTrue();
    }

    @Test
    public void anOddNumberOfArgumentsIsARequestInWords() {
        assertThat(ModelWrittenEdits.areNeededFor(new String[] {"a", "b", "c"})).isTrue();
    }

    @Test
    public void oldNewPairsAreNot() {
        assertThat(ModelWrittenEdits.areNeededFor(new String[] {"oldName", "newName"})).isFalse();
    }

    @Test
    public void pairsThatAskPolitelyAreARequestInWords() {
        assertThat(ModelWrittenEdits.areNeededFor(new String[] {"Please rename", "the field"}))
                .isTrue();
    }

    @Test
    public void noArgumentsAreNot() {
        assertThat(ModelWrittenEdits.areNeededFor(new String[0])).isFalse();
    }
}
