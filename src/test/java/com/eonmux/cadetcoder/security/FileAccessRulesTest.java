package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.config.SecurityConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The file rules, applied to a project the test owns and settings it sets.
 */
class FileAccessRulesTest {

    @TempDir
    Path project;

    private SecurityConfig security;

    @BeforeEach
    void setUp() {
        security = mock(SecurityConfig.class);
    }

    @Test
    void aFileInTheProjectMayBeOpened() {
        FileAccessRules rules = new FileAccessRules(security, new CredentialFiles(null), project);

        assertThat(rules.allows("src/Main.java")).isTrue();
        assertThat(rules.rulesThatRefuse("src/Main.java")).isEmpty();
    }

    @Test
    void aClimbOutOfTheProjectIsRefusedForEveryRuleItBreaks() {
        FileAccessRules rules = new FileAccessRules(security, new CredentialFiles(null), project);

        assertThat(rules.allows("../elsewhere.txt")).isFalse();
        assertThat(rules.rulesThatRefuse("../elsewhere.txt")).containsExactly(
                "its path climbs out of a directory with '..'",
                "it is outside the project, and security.allowOutsideProject is off");
    }

    @Test
    void theFileSystemRootIsRefusedInSandboxMode() {
        when(security.isAllowOutsideProject()).thenReturn(true);
        FileAccessRules rules = new FileAccessRules(security, new CredentialFiles(null), project);

        assertThat(rules.allows("/")).isTrue();
        when(security.isSandboxMode()).thenReturn(true);
        assertThat(rules.allows("/")).isFalse();
    }

    @Test
    void sandboxModeRefusesAProgramFile() {
        when(security.isSandboxMode()).thenReturn(true);
        FileAccessRules rules = new FileAccessRules(security, new CredentialFiles(null), project);

        assertThat(rules.allows("deploy.sh")).isFalse();
        assertThat(rules.allows("notes.txt")).isTrue();
        assertThat(rules.rulesThatRefuse("deploy.sh"))
                .containsExactly("sandbox mode does not allow files of this kind");
    }

    @Test
    void aDotenvFileIsRefusedButReadWithItsValuesHidden() throws IOException {
        Files.writeString(project.resolve(".env"), "TOKEN=abc\n");
        FileAccessRules rules = new FileAccessRules(security, new CredentialFiles(null), project);

        assertThat(rules.allows(".env")).isFalse();
        assertThat(rules.isReadMasked(".env")).isTrue();
    }

    @Test
    void aKeyIsNotReadMaskedWhateverItIsCalled() {
        FileAccessRules rules = new FileAccessRules(security, new CredentialFiles(null), project);

        assertThat(rules.isReadMasked("server.pem")).isFalse();
        assertThat(rules.isReadMasked(".ssh/.env")).isFalse();
    }

    @Test
    void aDotenvFileNotYetWrittenIsShownMasked() {
        FileAccessRules rules = new FileAccessRules(security, new CredentialFiles(null), project);

        assertThat(rules.isReadMasked(".env.local")).isTrue();
    }

    @Test
    void aPathThatIsNoPathIsRefused() {
        FileAccessRules rules = new FileAccessRules(security, new CredentialFiles(null), project);

        assertThat(rules.allows("bad\0name")).isFalse();
        assertThat(rules.rulesThatRefuse("bad\0name")).containsExactly("its path cannot be read");
        assertThat(rules.isReadMasked("bad\0.env")).isFalse();
    }

    @Test
    void nothingNamedIsRefused() {
        FileAccessRules rules = new FileAccessRules(security, new CredentialFiles(null), project);

        assertThat(rules.allows(" ")).isFalse();
        assertThat(rules.rulesThatRefuse(null)).containsExactly("no file was named");
    }
}
