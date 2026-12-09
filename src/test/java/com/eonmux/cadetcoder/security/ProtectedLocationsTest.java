package com.eonmux.cadetcoder.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The protected system locations, as the file rules and the command screen both apply them.
 */
class ProtectedLocationsTest {

    @Test
    void aPathUnderEtcIsProtected() {
        assertThat(ProtectedLocations.isProtected("/etc/shadow")).isTrue();
    }

    @Test
    void aPathInTheProjectIsNotProtected() {
        assertThat(ProtectedLocations.isProtected("/home/someone/project/src")).isFalse();
    }

    @Test
    void anEmptyOrMissingPathIsNotProtected() {
        assertThat(ProtectedLocations.isProtected("")).isFalse();
        assertThat(ProtectedLocations.isProtected(null)).isFalse();
    }

    @Test
    void theDevicesThatStoreNothingAreNotHeld() {
        assertThat(ProtectedLocations.isHarmlessDevice("/dev/null")).isTrue();
        assertThat(ProtectedLocations.isProtectedArgument("/dev/null")).isFalse();
        assertThat(ProtectedLocations.isProtectedArgument("/dev/sda")).isTrue();
    }

    @Test
    void theValueOfAnOptionIsHeldToo() {
        assertThat(ProtectedLocations.isProtectedArgument("--config=/etc/passwd")).isTrue();
        assertThat(ProtectedLocations.isProtectedArgument("--verbose")).isFalse();
    }

    @Test
    void aClimbIntoAProtectedLocationIsFollowed() {
        assertThat(ProtectedLocations.isProtectedArgument("/tmp/../etc/hosts")).isTrue();
    }

    @Test
    void aRelativeArgumentIsNotAProtectedLocation() {
        assertThat(ProtectedLocations.isProtectedArgument("etc/hosts")).isFalse();
    }
}
