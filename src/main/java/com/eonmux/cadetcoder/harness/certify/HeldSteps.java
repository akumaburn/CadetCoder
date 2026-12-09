package com.eonmux.cadetcoder.harness.certify;

import java.util.Set;

/**
 * Steps a commit checked against a model as they happened, all of which held.
 *
 * @param count      how many steps were checked live and held
 * @param armsHit    the rules those steps exercised
 * @param finalState the rolled state after the last of them
 */
public record HeldSteps(int count, Set<String> armsHit, Object finalState) {

    public HeldSteps {
        armsHit = Set.copyOf(armsHit);
    }
}
