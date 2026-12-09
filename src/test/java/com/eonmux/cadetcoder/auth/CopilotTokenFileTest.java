package com.eonmux.cadetcoder.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CopilotTokenFileTest {

    @TempDir
    Path baseDir;

    private CopilotTokenFile tokens;

    @BeforeEach
    void setUp() {
        tokens = new CopilotTokenFile(baseDir);
    }

    private Path tokenFile() {
        return baseDir.resolve("copilot-auth.json");
    }

    @Test
    void aStoredTokenIsReadBack() throws IOException {
        // Act
        tokens.store("gho_example");

        // Assert
        assertThat(tokens.load()).isEqualTo("gho_example");
        assertThat(Files.readString(tokenFile())).isEqualTo("{\"github_oauth_token\":\"gho_example\"}");
    }

    @Test
    void theStoredTokenIsReadableByItsOwnerAlone() throws IOException {
        // Arrange
        boolean posix = Files.getFileStore(baseDir).supportsFileAttributeView("posix");

        // Act
        tokens.store("gho_example");

        // Assert
        if (posix) {
            assertThat(Files.getPosixFilePermissions(tokenFile()))
                    .isEqualTo(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        }
    }

    @Test
    void nothingStoredIsNoToken() {
        assertThat(tokens.load()).isNull();
    }

    @Test
    void anUnreadableFileIsNoTokenRatherThanAFailure() throws IOException {
        // Arrange
        Files.writeString(tokenFile(), "{ not json");

        // Act / Assert
        assertThat(tokens.load()).isNull();
    }

    @Test
    void aFileWithoutTheTokenIsNoToken() throws IOException {
        // Arrange
        Files.writeString(tokenFile(), "{\"github_oauth_token\":null}");

        // Act / Assert
        assertThat(tokens.load()).isNull();
    }

    @Test
    void clearingSaysWhetherThereWasATokenToRemove() throws IOException {
        // Arrange
        tokens.store("gho_example");

        // Act / Assert
        assertThat(tokens.clear()).isTrue();
        assertThat(tokens.clear()).isFalse();
        assertThat(Files.exists(tokenFile())).isFalse();
    }

    @Test
    void aTokenFileThatCannotBeRemovedIsAFailure() throws IOException {
        // Arrange: a non-empty directory where the file belongs cannot be deleted by anyone.
        Files.createDirectories(tokenFile());
        Files.writeString(tokenFile().resolve("occupied.txt"), "in the way");

        // Act / Assert
        assertThatThrownBy(tokens::clear).isInstanceOf(IOException.class)
                                         .hasCauseInstanceOf(IOException.class);
    }

    @Test
    void aDirectoryWhereTheTokenGoesIsRefusedAndLeftAsItWas() throws IOException {
        // Arrange
        Files.createDirectories(tokenFile());
        boolean posix = Files.getFileStore(baseDir).supportsFileAttributeView("posix");
        Set<PosixFilePermission> before = posix ? Files.getPosixFilePermissions(tokenFile()) : Set.of();

        // Act / Assert
        assertThatThrownBy(() -> tokens.store("gho_example"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining(tokenFile().toString())
                .hasMessageContaining("Move or remove it, then log in again");
        assertThat(Files.isDirectory(tokenFile())).isTrue();
        if (posix) {
            assertThat(Files.getPosixFilePermissions(tokenFile()))
                    .as("storing must not narrow a directory it was never going to write")
                    .isEqualTo(before);
        }
    }

    @Test
    void aFileAlreadyThereIsRoomForTheToken() throws IOException {
        // Arrange
        Files.writeString(tokenFile(), "{\"github_oauth_token\":\"gho_old\"}");

        // Act
        tokens.store("gho_new");

        // Assert
        assertThat(tokens.load()).isEqualTo("gho_new");
    }
}
