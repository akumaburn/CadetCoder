package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.CadetHome;
import com.eonmux.cadetcoder.config.ConfigStore;
import com.eonmux.cadetcoder.config.Notices;
import com.eonmux.cadetcoder.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code security.allowedActions} fails closed.
 *
 * <p>A configuration file that cannot be read is replaced by the shipped defaults, whose empty list
 * means "no narrowing". Read that way, a file that narrowed the list to {@code read} and then gained
 * one stray comma would permit every action, {@code bash} included. So the list in force when the
 * file cannot be read permits nothing, and says why.</p>
 */
class AnActionListThatCannotBeReadPermitsNothingTest {

    private static SecurityConfig securityLoadedFrom(Path dir, String json) throws IOException {
        Path file = dir.resolve("config.json");
        Files.writeString(file, json);
        return ConfigStore.openNamed(file, new CadetHome(dir), Notices.SILENT)
                          .getConfig().getSecurity();
    }

    @Test
    void aFileThatCannotBeReadPermitsNoAction(@TempDir Path dir) throws IOException {
        SecurityConfig security = securityLoadedFrom(dir, "{\"security\": {\"allowedActions\": [\"read\"],}");

        assertThat(security.isFileUnreadable()).isTrue();
        assertThat(AllowedActions.permits(security, "read")).isFalse();
        assertThat(AllowedActions.permits(security, "bash")).isFalse();
        assertThat(AllowedActions.reasonToRefuse(security, "bash"))
                .isEqualTo("Action 'bash' is refused: the configuration file could not be read, so"
                           + " security.allowedActions is unknown");
    }

    @Test
    void aFileThatCanBeReadIsHeldToWhatItSays(@TempDir Path dir) throws IOException {
        SecurityConfig security = securityLoadedFrom(dir, "{\"security\": {\"allowedActions\": [\"read\"]}}");

        assertThat(security.isFileUnreadable()).isFalse();
        assertThat(AllowedActions.permits(security, "read")).isTrue();
        assertThat(AllowedActions.permits(security, "bash")).isFalse();
    }

    @Test
    void aFileThatNamesNoListPermitsEveryAction(@TempDir Path dir) throws IOException {
        SecurityConfig security = securityLoadedFrom(dir, "{}");

        assertThat(AllowedActions.permits(security, "bash")).isTrue();
        assertThat(AllowedActions.reasonToRefuse(security, "bash")).isNull();
    }
}
