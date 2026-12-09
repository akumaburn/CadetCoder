package com.eonmux.cadetcoder.harness.certify;

import org.junit.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a run of steps that held hands to the certificate it extends.
 *
 * <p>The arms those steps exercised are a fact about the past, so the set handed over is the set
 * as it was when they were counted, and nothing done to the original afterwards reaches it.</p>
 */
public class StepsThatHeldAreCarriedAsTheyWereTest {

    @Test
    public void theArmsHitAreTheOnesCountedAtTheTime() {
        Set<String> hit = new HashSet<>(Set.of("step:1"));

        HeldSteps held = new HeldSteps(1, hit, Map.of("pos", 1));
        hit.add("step:2");

        assertThat(held.armsHit()).containsExactly("step:1");
    }

    @Test
    public void theArmsHitCannotBeChangedByWhoeverReadsThem() {
        HeldSteps held = new HeldSteps(2, Set.of("step:1"), Map.of("pos", 2));

        assertThatThrownBy(() -> held.armsHit().add("step:3"))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
