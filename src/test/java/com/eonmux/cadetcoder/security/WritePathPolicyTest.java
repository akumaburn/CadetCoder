package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * One rule, shared by every command that writes a file. These tests are the rule.
 */
class WritePathPolicyTest {

    @TempDir
    Path project;

    private String            originalWorkingDir;
    private Configuration     config;
    private SecurityValidator rules;

    @BeforeEach
    void setUp() {
        originalWorkingDir = System.getProperty("user.dir");
        System.setProperty("user.dir", project.toAbsolutePath().toString());

        config = new Configuration();
        rules  = new SecurityValidator(config.getSecurity());
    }

    @AfterEach
    void tearDown() {
        System.setProperty("user.dir", originalWorkingDir);
    }

    @Test
    void aFileInsideTheProjectIsAllowed() {
        assertThat(WritePathPolicy.decide(project.resolve("src/Main.java"), rules).isAllowed()).isTrue();
    }

    @Test
    void aRelativePathIsResolvedAgainstTheProject() {
        assertThat(WritePathPolicy.decide(Paths.get("notes.md"), rules).isAllowed()).isTrue();
    }

    @Test
    void anAbsolutePathOutsideTheProjectIsRefusedByTheShippedPolicy() {
        assertThat(WritePathPolicy.decide(Paths.get("/var/lib/somewhere/else.txt"), rules))
                .isEqualTo(WritePathPolicy.Decision.DENIED_BY_POLICY);
    }

    @Test
    void anAbsolutePathOutsideTheProjectIsRefusedEvenWhenReadingThereIsAllowed() {
        config.getSecurity().setAllowOutsideProject(true);

        assertThat(WritePathPolicy.decide(Paths.get("/var/lib/somewhere/else.txt"), rules))
                .isEqualTo(WritePathPolicy.Decision.OUTSIDE_WORKING_DIRECTORY);
    }

    @Test
    void aTraversalOutOfTheProjectIsRefused() {
        assertThat(WritePathPolicy.decide(project.resolve("../escaped.txt"), rules).isAllowed())
                .isFalse();
    }

    @Test
    void aSystemPathIsRefusedByPolicyRatherThanByContainment() {
        assertThat(WritePathPolicy.decide(Paths.get("/etc/passwd"), rules))
                .isEqualTo(WritePathPolicy.Decision.DENIED_BY_POLICY);
    }

    @Test
    void theSystemTemporaryDirectoryIsAllowedWhenPathsOutsideTheProjectAre() {
        config.getSecurity().setAllowOutsideProject(true);
        Path temp = Paths.get(System.getProperty("java.io.tmpdir")).resolve("cadet-policy-check.txt");

        assertThat(WritePathPolicy.decide(temp, rules).isAllowed()).isTrue();
    }

    @Test
    void theSystemTemporaryDirectoryIsOutsideTheProjectByDefault() {
        Path temp = Paths.get(System.getProperty("java.io.tmpdir")).resolve("cadet-policy-check.txt");

        assertThat(WritePathPolicy.decide(temp, rules).isAllowed()).isFalse();
    }

    @Test
    void aDirectoryMerelyNamedLikeTheTempDirectoryIsNotTheTempDirectory() {
        config.getSecurity().setAllowOutsideProject(true);
        Path lookalike = Paths.get(System.getProperty("java.io.tmpdir") + "-elsewhere/file.txt");

        assertThat(WritePathPolicy.decide(lookalike, rules).isAllowed()).isFalse();
    }

    @Test
    void noPathAtAllIsMalformedRatherThanAllowed() {
        assertThat(WritePathPolicy.decide(null, rules)).isEqualTo(WritePathPolicy.Decision.MALFORMED);
    }

    @Test
    void everyRefusalCarriesAMessageAndAnAllowanceCarriesNone() {
        Path path = Paths.get("/etc/passwd");
        for (WritePathPolicy.Decision decision : WritePathPolicy.Decision.values()) {
            if (decision.isAllowed()) {
                assertThat(WritePathPolicy.reasonFor(decision, path)).isNull();
            } else {
                assertThat(WritePathPolicy.reasonFor(decision, path)).isNotBlank();
            }
        }
    }
}
