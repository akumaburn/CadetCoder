package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.context.ProjectContext;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * How {@code context} reads its arguments: the action and the verbose flag in any order, and no
 * arguments at all as {@code show}.
 */
public class ContextCommandArgumentsTest {

    private static final String CONTENT = "line one\nline two";

    private final ProjectContext projectContext = mock(ProjectContext.class);
    private TestOutputCapture    output;

    @Before
    public void setUp() {
        when(projectContext.hasProjectContext()).thenReturn(true);
        when(projectContext.getContextFiles()).thenReturn(List.of("CADET.md"));
        when(projectContext.getProjectContext()).thenReturn(CONTENT);
        output = new TestOutputCapture();
        output.startCapture();
    }

    @After
    public void tearDown() {
        output.stopCapture();
    }

    @Test
    public void noArgumentsAtAllShowsTheSummary() {
        int exitCode = new ContextCommand(() -> projectContext).execute(null);

        assertThat(exitCode).isZero();
        assertThat(output.getAllOutput()).contains("Context size: 2 lines, 17 characters");
    }

    @Test
    public void theVerboseFlagBeforeTheActionShowsTheWholeContext() {
        int exitCode = new ContextCommand(() -> projectContext).execute(new String[] {"--verbose", "SHOW"});

        assertThat(exitCode).isZero();
        assertThat(output.getAllOutput()).contains("Context content:").contains("line two")
                                         .doesNotContain("First 10 lines:");
    }

    @Test
    public void onlyTheFirstActionCounts() {
        int exitCode = new ContextCommand(() -> projectContext).execute(new String[] {"bogus", "show"});

        assertThat(exitCode).isEqualTo(1);
        assertThat(output.getAllOutput()).contains("Unknown action: bogus");
    }
}
