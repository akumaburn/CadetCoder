package com.eonmux.cadetcoder.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The credential denylist, matched on the normalized path and never on a raw substring.
 */
class CredentialFilesTest {

    @Test
    void aDotenvFileIsOnTheDenylistOnlyThroughTheDotenvRule() {
        assertThat(CredentialFiles.matches("project/.env")).isTrue();
        assertThat(CredentialFiles.matchesOtherThanEnvironmentFiles("project/.env")).isFalse();
    }

    @Test
    void aTemplateOfADotenvFileHoldsNoValues() {
        assertThat(CredentialFiles.isEnvironmentFile(".env.example")).isFalse();
        assertThat(CredentialFiles.isEnvironmentFile(".env.local")).isTrue();
        assertThat(CredentialFiles.isEnvironmentFile("prod.env")).isTrue();
    }

    @Test
    void aFileWhoseNameMerelyStartsWithEnvIsNotADotenvFile() {
        assertThat(CredentialFiles.isEnvironmentFile(".envrc")).isFalse();
        assertThat(CredentialFiles.isEnvironmentFile("environment.ts")).isFalse();
    }

    @Test
    void aKeyDirectoryIsMatchedAsAWholeComponent() {
        assertThat(CredentialFiles.matchesOtherThanEnvironmentFiles("/home/u/.ssh/config")).isTrue();
        assertThat(CredentialFiles.matchesOtherThanEnvironmentFiles("/home/u/my.ssh.docs/notes")).isFalse();
    }

    @Test
    void aCredentialSuffixNeedsAPathBoundary() {
        assertThat(CredentialFiles.matches("/home/u/.m2/settings.xml")).isTrue();
        assertThat(CredentialFiles.matches("/home/u/anything.m2/settings.xml")).isFalse();
    }

    @Test
    void keyMaterialIsMatchedInAnyCase() {
        assertThat(CredentialFiles.matches("certs/Server.PEM")).isTrue();
        assertThat(CredentialFiles.matches("certs/store.p12")).isTrue();
    }

    @Test
    void aBareCredentialFileNameIsMatchedAnywhere() {
        assertThat(CredentialFiles.matches("backup/id_ed25519")).isTrue();
        assertThat(CredentialFiles.matches("docs/readme.md")).isFalse();
    }

    @Test
    void nothingMatchesAnEmptyOrMissingPath() {
        assertThat(CredentialFiles.matches("")).isFalse();
        assertThat(CredentialFiles.matches(null)).isFalse();
        assertThat(new CredentialFiles(null).isCredentialFile((String) null)).isFalse();
        assertThat(new CredentialFiles(null).isCredentialFile(" ")).isFalse();
    }
}
