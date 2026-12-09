package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.AnsiStripper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;

import static org.assertj.core.api.Assertions.assertThat;

/** What a file-system command says when the file system refuses it. */
class FileSystemFailureTest {

    private TestOutputCapture output;

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
    }

    private String reportedFor(IOException failure) {
        FileSystemFailure.report(TestServices.create().command(LSCommand.class), failure);
        return AnsiStripper.strip(output.getAllOutput());
    }

    @Test
    void aMissingPathSaysItIsNotThere() {
        assertThat(reportedFor(new NoSuchFileException("gone.txt")))
                .contains("File or directory not found: gone.txt")
                .contains("Check if the path exists or try using a different path");
    }

    @Test
    void aRefusedPathSaysAccessWasDenied() {
        assertThat(reportedFor(new AccessDeniedException("/root")))
                .contains("Access denied: /root")
                .contains("Check file permissions or try running with elevated privileges");
    }

    @Test
    void anyOtherFailureIsAFileSystemError() {
        assertThat(reportedFor(new IOException("disk on fire")))
                .contains("File system error: disk on fire")
                .contains("Check if the file system is accessible and has sufficient permissions");
    }
}
