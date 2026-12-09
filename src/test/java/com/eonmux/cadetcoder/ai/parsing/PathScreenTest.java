package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.ai.parsing.SecurityValidator.SecurityLevel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class PathScreenTest {

    @Test
    void aSystemPathIsPutToThePerson() {
        SecurityFindings findings = new SecurityFindings();

        PathScreen.screen("/etc/passwd", findings);

        assertThat(findings.result().getWarnings())
            .anyMatch(warning -> warning.startsWith("Needs approval to open a system path"));
        assertThat(findings.violationCount()).isZero();
    }

    @Test
    void traversalAndHomeReferencesAreWarnedAbout() {
        SecurityFindings findings = new SecurityFindings();

        PathScreen.screen("../secrets.txt", findings);
        PathScreen.screen("~/notes.txt", findings);

        assertThat(findings.result().getWarnings())
            .filteredOn(warning -> warning.startsWith("Path traversal"))
            .hasSize(2);
        assertThat(findings.level()).isEqualTo(SecurityLevel.MEDIUM);
    }

    @Test
    void aHiddenFileIsWarnedAboutExceptTheGitFiles() {
        SecurityFindings hidden    = new SecurityFindings();
        SecurityFindings gitignore = new SecurityFindings();

        PathScreen.screen("src/.env", hidden);
        PathScreen.screen("src/.gitignore", gitignore);

        assertThat(hidden.result().getWarnings()).anyMatch(warning -> warning.startsWith("Access to hidden file"));
        assertThat(gitignore.warningCount()).isZero();
    }

    @Test
    void anOrdinaryPathRaisesNothing() {
        SecurityFindings findings = new SecurityFindings();

        PathScreen.screen("src/Main.java", findings);

        assertThat(findings.warningCount()).isZero();
        assertThat(findings.level()).isEqualTo(SecurityLevel.LOW);
    }

    @Test
    void aPathIsWithinTheProjectOnlyWhenItResolvesUnderTheRoot(@TempDir Path root) {
        assertThat(PathScreen.isWithinProject(root.resolve("a/b.txt").toString(), root.toString())).isTrue();
        assertThat(PathScreen.isWithinProject(root.resolve("../elsewhere").toString(), root.toString())).isFalse();
    }

    @Test
    void aPathTheFileSystemCannotRepresentIsNotWithinTheProject(@TempDir Path root) {
        assertThat(PathScreen.isWithinProject("bad\u0000path", root.toString())).isFalse();
    }
}
