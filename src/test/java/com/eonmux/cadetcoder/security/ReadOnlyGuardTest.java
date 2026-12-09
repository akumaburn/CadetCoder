package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.ConsoleNotices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code --read-only} is a promise made once on the command line and kept by every command that
 * could write. These tests hold the single place that promise is now expressed.
 */
class ReadOnlyGuardTest {

    private TestOutputCapture output;

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
    }

    @AfterEach
    void tearDown() {
        output.restore();
    }

    private static ReadOnlyGuard guardWithReadOnly(boolean readOnly) {
        SecurityConfig security = new Configuration().getSecurity();
        security.setReadOnlyMode(readOnly);
        return new ReadOnlyGuard(new PermissionModes(security), new ConsoleNotices());
    }

    @Test
    void aWriteIsRefusedAndSaysWhy() {
        ReadOnlyGuard guard = guardWithReadOnly(true);

        assertThat(guard.isEnabled()).isTrue();
        guard.refuse("write file");
        assertThat(output.getAllOutput())
                .contains("Cannot write file: read-only mode is enabled");
    }

    @Test
    void aWriteIsAllowedSilentlyWhenReadOnlyIsOff() {
        ReadOnlyGuard guard = guardWithReadOnly(false);

        assertThat(guard.isEnabled()).isFalse();
        assertThat(output.getAllOutput()).doesNotContain("read-only");
    }

    @Test
    void everyRefusalIsWordedTheSameWay() {
        ReadOnlyGuard guard = guardWithReadOnly(true);

        guard.refuse("push");
        guard.refuse("commit");

        assertThat(output.getAllOutput())
                .contains("Cannot push: read-only mode is enabled")
                .contains("Cannot commit: read-only mode is enabled");
    }

    @Test
    void theModeCanBeReadWithoutReportingAnything() {
        ReadOnlyGuard guard = guardWithReadOnly(true);

        assertThat(guard.isEnabled()).isTrue();
        assertThat(output.getAllOutput()).isEmpty();
    }
}
