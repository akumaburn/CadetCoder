package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.logging.ObservabilityLogger;
import com.eonmux.cadetcoder.security.PermissionModes;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestClock;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.ConsoleNotices;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A command's own log record of a run is closed however the run ends, an unexpected failure on its
 * way to the registry included, so no run is left open on the thread for the next one to write
 * into.
 */
class AcommandsLogIsClosedHoweverItEndsTest {

    @TempDir
    Path project;

    private String            userDir;
    private TestOutputCapture output;

    @BeforeEach
    void inTheProject() {
        userDir = System.getProperty("user.dir");
        System.setProperty("user.dir", project.toString());
        output = new TestOutputCapture();
    }

    @AfterEach
    void restore() {
        output.restore();
        System.setProperty("user.dir", userDir);
    }

    @Test
    void aWriteThatFailsUnexpectedlyStillClosesItsLog() {
        ObservabilityLogger logger = mock(ObservabilityLogger.class);
        try (MockedStatic<ObservabilityLogger> loggers = mockStatic(ObservabilityLogger.class)) {
            loggers.when(() -> ObservabilityLogger.forCommand(any())).thenReturn(logger);
            Configuration  config   = new Configuration();
            SecurityConfig security = config.getSecurity();
            Safeguards safeguards = new Safeguards(new SecurityValidator(security), security,
                                                   new PermissionModes(security), new ConsoleNotices());
            SessionFiles files = new SessionFiles(() -> {
                throw new IllegalStateException("the session cannot be opened");
            }, new ReadBeforeEdit());
            WriteCommand write = new WriteCommand(safeguards, new ProjectTreeWalk(config.getIndexing()),
                                                  files);

            assertThatThrownBy(() -> write.execute(new String[] {"notes.txt", "hello", "-f"}))
                    .hasMessage("the session cannot be opened");

            verify(logger, times(1)).commandComplete(eq("write"), eq(1), anyLong());
        }
    }

    @Test
    void aListingThatFailsUnexpectedlyStillClosesItsLog() {
        ObservabilityLogger logger = mock(ObservabilityLogger.class);
        try (MockedStatic<ObservabilityLogger> loggers = mockStatic(ObservabilityLogger.class)) {
            loggers.when(() -> ObservabilityLogger.forCommand(any())).thenReturn(logger);
            SecurityValidator rules = mock(SecurityValidator.class);
            when(rules.isFileAccessAllowed(anyString()))
                    .thenThrow(new IllegalStateException("the rules cannot be read"));
            LSCommand ls = new LSCommand(rules, new ProjectTreeWalk(new Configuration().getIndexing()),
                                         TestClock.standing());

            assertThatThrownBy(() -> ls.execute(new String[] {"."}))
                    .hasMessage("the rules cannot be read");

            verify(logger, times(1)).commandComplete(eq("ls"), eq(1), anyLong());
        }
    }

    /** A missing argument vector is no arguments, as it is for glob and ls, and the run is closed. */
    @Test
    void aGrepGivenNoArgumentVectorReadsItAsNoneAndClosesItsLog() {
        ObservabilityLogger logger = mock(ObservabilityLogger.class);
        try (MockedStatic<ObservabilityLogger> loggers = mockStatic(ObservabilityLogger.class)) {
            loggers.when(() -> ObservabilityLogger.forCommand(any())).thenReturn(logger);
            GrepCommand grep = TestServices.create().command(GrepCommand.class);

            assertThat(grep.execute(null)).isEqualTo(1);
            assertThat(output.getAllOutput()).contains("pattern");

            verify(logger, times(1)).commandComplete(eq("grep"), eq(1), anyLong());
        }
    }
}
