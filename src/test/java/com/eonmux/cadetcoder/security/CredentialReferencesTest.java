package com.eonmux.cadetcoder.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Whether a shell line names a credential file, literally, through quotes, or through a glob.
 */
class CredentialReferencesTest {

    private final CredentialFiles credentials = new CredentialFiles(null);

    @Test
    void aQuotedHomePathToACredentialIsFound() {
        assertThat(CredentialReferences.inCommand("cat \"~/.aws/credentials\"", credentials)).isTrue();
    }

    @Test
    void anEscapedCredentialPathIsFound() {
        assertThat(CredentialReferences.inCommand("cat ~/.m2/\\settings.xml", credentials)).isTrue();
    }

    @Test
    void aGlobIntoACredentialDirectoryIsFound() {
        assertThat(CredentialReferences.inCommand("cat ~/.m2/s*.xml", credentials)).isTrue();
        assertThat(CredentialReferences.inCommand("cat ~/.ssh/id_rs?", credentials)).isTrue();
    }

    @Test
    void aGlobOverOrdinaryFilesIsNotACredential() {
        assertThat(CredentialReferences.inCommand("ls *", credentials)).isFalse();
        assertThat(CredentialReferences.inCommand("cat src/*.java", credentials)).isFalse();
        assertThat(CredentialReferences.inCommand("ls ~/.m2/repository/foo*.jar", credentials)).isFalse();
    }

    @Test
    void aMalformedGlobNamesNoCredential() {
        assertThat(CredentialReferences.inCommand("ls ~/.m2/[s*", credentials)).isFalse();
    }

    @Test
    void anEmptyLineNamesNothing() {
        assertThat(CredentialReferences.inCommand(null, credentials)).isFalse();
        assertThat(CredentialReferences.inCommand("   ", credentials)).isFalse();
    }
}
