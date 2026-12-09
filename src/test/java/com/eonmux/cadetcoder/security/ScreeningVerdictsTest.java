package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.security.SecurityValidator.CommandScreening;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How the verdicts on the parts of a line combine: the person's doubts outrank anyone's, and the
 * earliest reason is the one reported.
 */
class ScreeningVerdictsTest {

    @Test
    void aDoubtOnlyThePersonMaySettleOutranksAnEarlierOneAnybodyMay() {
        CommandScreening combined = ScreeningVerdicts.firstDoubt(
                CommandScreening.unclear("cannot read it"), CommandScreening.forThePerson("it runs rm"));

        assertThat(combined).isEqualTo(CommandScreening.forThePerson("it runs rm"));
    }

    @Test
    void twoDoubtsForThePersonAreBothNamed() {
        CommandScreening combined = ScreeningVerdicts.firstDoubt(
                CommandScreening.forThePerson("it runs rm"), CommandScreening.forThePerson("it pushes"));

        assertThat(combined.reason()).isEqualTo("it runs rm; it pushes");
        assertThat(combined.personOnly()).isTrue();
    }

    @Test
    void aReasonAlreadyGivenIsNotRepeated() {
        CommandScreening combined = ScreeningVerdicts.firstDoubt(
                CommandScreening.forThePerson("it runs rm"), CommandScreening.forThePerson("it runs rm"));

        assertThat(combined.reason()).isEqualTo("it runs rm");
    }

    @Test
    void theEarlierOfTwoDoubtsAnybodyMaySettleIsKept() {
        CommandScreening combined = ScreeningVerdicts.firstDoubt(
                CommandScreening.unclear("first"), CommandScreening.unclear("second"));

        assertThat(combined.reason()).isEqualTo("first");
    }

    @Test
    void aLineAllowedSoFarTakesTheNextVerdict() {
        CommandScreening combined = ScreeningVerdicts.firstDoubt(
                CommandScreening.ok(), CommandScreening.unclear("second"));

        assertThat(combined.reason()).isEqualTo("second");
    }

    @Test
    void onlyARefusalNothingMayOverturnIsARefusal() {
        assertThat(ScreeningVerdicts.isRefusal(CommandScreening.refused("sandbox"))).isTrue();
        assertThat(ScreeningVerdicts.isRefusal(CommandScreening.unclear("cannot read"))).isFalse();
        assertThat(ScreeningVerdicts.isRefusal(CommandScreening.forThePerson("rm"))).isFalse();
        assertThat(ScreeningVerdicts.isRefusal(CommandScreening.ok())).isFalse();
    }
}
