package com.eonmux.cadetcoder.ai.parsing;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An action's arguments are its own.
 *
 * <p>The loop guard recognises a repeated action by its arguments, and every repair of a path makes
 * a new action rather than rewriting the proposed one. Neither holds if the array an action was
 * built from, or the one it hands out, can change it afterwards.</p>
 */
public class AnActionCannotBeChangedFromOutsideTest {

    @Test
    public void changingTheArrayItWasBuiltFromLeavesTheActionAsItWas() {
        String[] given  = {"Foo.java", "-o", "10"};
        AIAction action = new AIAction("read", given, "to see it");

        given[0] = "src/Foo.java";

        assertThat(action.arguments()).containsExactly("Foo.java", "-o", "10");
    }

    @Test
    public void changingTheArrayItHandsOutLeavesTheActionAsItWas() {
        AIAction action = new AIAction("read", new String[] {"Foo.java"}, "to see it");

        action.arguments()[0] = "src/Foo.java";

        assertThat(action.arguments()).containsExactly("Foo.java");
        assertThat(action.argumentLine()).isEqualTo("Foo.java");
    }

    @Test
    public void otherArgumentsMakeAnotherAction() {
        AIAction proposed = new AIAction("read", new String[] {"Foo.java"}, "to see it");

        AIAction repaired = proposed.withArguments(new String[] {"src/Foo.java"});

        assertThat(repaired.arguments()).containsExactly("src/Foo.java");
        assertThat(proposed.arguments()).containsExactly("Foo.java");
    }
}
