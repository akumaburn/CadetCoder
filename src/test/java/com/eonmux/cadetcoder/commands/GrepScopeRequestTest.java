package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.AnsiStripper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** What grep makes of the path, depth and globs it was given before it walks anything. */
class GrepScopeRequestTest {

    @TempDir
    Path directory;

    private TestOutputCapture output;

    private final LoggingCommandSupport log = TestServices.create().command(GrepCommand.class);

    @BeforeEach
    void setUp() {
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
    }

    private String printed() {
        return AnsiStripper.strip(output.getAllOutput());
    }

    @Test
    void anEmptyPathIsTheCurrentDirectoryAndTheCallerIsTold() {
        GrepScopeRequest checked = new GrepScopeRequest("  ", null, null, 3).checked(log);

        assertThat(checked.searchPath()).isEqualTo(".");
        assertThat(printed()).contains("Search path cannot be empty")
                             .contains("Using current directory (.) as fallback");
    }

    @Test
    void aMissingPathIsWarnedAboutButKept() {
        String missing = directory.resolve("nowhere").toString();

        GrepScopeRequest checked = new GrepScopeRequest(missing, null, null, 3).checked(log);

        assertThat(checked.searchPath()).isEqualTo(missing);
        assertThat(printed()).contains("Search path does not exist: " + missing)
                             .contains("Check if the path exists or try using a different path");
    }

    @Test
    void aNegativeDepthIsNoLimit() {
        GrepScopeRequest checked =
                new GrepScopeRequest(directory.toString(), null, null, -1).checked(log);

        assertThat(checked.maxDepth()).isEqualTo(Integer.MAX_VALUE);
        assertThat(printed()).contains("Max depth cannot be negative")
                             .contains("Using default max depth (unlimited)");
    }

    @Test
    void anEmptyGlobIsDroppedAndAGivenOneIsKept() {
        GrepScopeRequest checked =
                new GrepScopeRequest(directory.toString(), " ", "*.log", 2).checked(log);

        assertThat(checked.includeGlob()).isNull();
        assertThat(checked.excludeGlob()).isEqualTo("*.log");
        assertThat(checked.maxDepth()).isEqualTo(2);
        assertThat(printed()).contains("Include pattern is empty, ignoring")
                             .doesNotContain("Exclude pattern is empty");
    }

    @Test
    void aValidRequestCompilesToAScopeAtTheNormalisedPath() {
        String unnormalised = directory.resolve("sub").resolve("..").toString();

        Optional<GrepScope> scope =
                new GrepScopeRequest(unnormalised, "*.java", null, 4).compiled(log);

        assertThat(scope).isPresent();
        assertThat(scope.get().start()).isEqualTo(directory.toAbsolutePath().normalize());
        assertThat(scope.get().maxDepth()).isEqualTo(4);
        assertThat(scope.get().include()).isNotNull();
        assertThat(scope.get().exclude()).isNull();
    }

    @Test
    void aGlobThatDoesNotCompileEndsTheRunWithWhatWasWrong() {
        Optional<GrepScope> scope =
                new GrepScopeRequest(directory.toString(), "[unclosed", "*.tmp", 4).compiled(log);

        assertThat(scope).isEmpty();
        assertThat(printed()).contains("Invalid file pattern: ")
                             .contains("Include pattern: [unclosed may be invalid")
                             .contains("Exclude pattern: *.tmp may be invalid")
                             .contains("File patterns should be valid glob patterns");
    }
}
