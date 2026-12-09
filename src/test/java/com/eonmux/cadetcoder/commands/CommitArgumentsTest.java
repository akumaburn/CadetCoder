package com.eonmux.cadetcoder.commands;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class CommitArgumentsTest {

    @Test
    public void flagsAnywhereInTheVectorAreReadAndLeftOutOfTheMessage() {
        CommitArguments parsed = CommitArguments.parse(new String[] {"fix", "-a", "the", "--no-verify", "bug"});

        assertThat(parsed.stageAll()).isTrue();
        assertThat(parsed.noVerify()).isTrue();
        assertThat(parsed.message()).isEqualTo("fix the bug");
    }

    @Test
    public void longSpellingsAreFlagsToo() {
        CommitArguments parsed = CommitArguments.parse(new String[] {"--all", "-n"});

        assertThat(parsed.stageAll()).isTrue();
        assertThat(parsed.noVerify()).isTrue();
        assertThat(parsed.messageParts()).isEmpty();
    }

    @Test
    public void aVectorOfWordsIsAllMessage() {
        CommitArguments parsed = CommitArguments.parse(new String[] {"Fixed", "bug"});

        assertThat(parsed.stageAll()).isFalse();
        assertThat(parsed.noVerify()).isFalse();
        assertThat(parsed.messageParts()).containsExactly("Fixed", "bug");
    }

    @Test
    public void noWordsMakeAnEmptyMessage() {
        assertThat(CommitArguments.parse(new String[0]).message()).isEmpty();
    }

    @Test
    public void theWordsCannotBeChangedFromOutside() {
        List<String> words = new ArrayList<>(List.of("one"));
        CommitArguments arguments = new CommitArguments(words, false, false);

        words.add("two");

        assertThat(arguments.messageParts()).containsExactly("one");
        assertThatThrownBy(() -> arguments.messageParts().add("three"))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
