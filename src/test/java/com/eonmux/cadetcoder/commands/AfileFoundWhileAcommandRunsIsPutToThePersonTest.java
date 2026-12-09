package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.PermissionMode;
import com.eonmux.cadetcoder.security.FileGrants;
import com.eonmux.cadetcoder.security.Safeguards;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.ui.OutputRouter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A file a command finds only while it runs is put to the person, as a file named in the action is,
 * and a write is never put to them in read-only mode, where a yes could not allow it.
 */
class AfileFoundWhileAcommandRunsIsPutToThePersonTest {

    private static final Path FILE = Path.of("/elsewhere/notes.txt");

    private OutputRouter      router;
    private TestOutputCapture output;
    private Safeguards        safeguards;

    @BeforeEach
    void setUp() {
        safeguards   = TestServices.create().services().safeguards();
        router       = mock(OutputRouter.class);
        when(router.canPrompt()).thenReturn(true);
        when(router.getConfirmation(anyString())).thenReturn(true);
        output = new TestOutputCapture();
        output.startCapture();
    }

    @AfterEach
    void tearDown() {
        output.stopCapture();
    }

    /** Runs the question inside the grant scope a model's action opens. */
    private boolean insideAnAction(BooleanSupplier question) {
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);
            return FileGrants.allowing(List.of(), question::getAsBoolean);
        }
    }

    private boolean askToRead() {
        return new FileQuestion(safeguards).allowsReadingDuring("diff", FILE, "it is outside", () -> true);
    }

    private boolean askToWrite() {
        return new FileQuestion(safeguards).allowsWritingDuring("edit", FILE, "it is outside", () -> true);
    }

    @Test
    void aYesAllowsAreadTheCommandFoundItself() {
        assertThat(insideAnAction(this::askToRead)).isTrue();
        verify(router).getConfirmation(anyString());
    }

    @Test
    void aYesAllowsAwriteTheCommandFoundItself() {
        assertThat(insideAnAction(this::askToWrite)).isTrue();
        verify(router).getConfirmation(anyString());
    }

    @Test
    void aWriteInReadOnlyModeIsNotPutToThePerson() {
        safeguards.modes().choose(PermissionMode.READ_ONLY);

        assertThat(insideAnAction(this::askToWrite)).isFalse();
        verify(router, never()).getConfirmation(anyString());
    }

    @Test
    void aReadInReadOnlyModeIsStillPutToThePerson() {
        safeguards.modes().choose(PermissionMode.READ_ONLY);

        assertThat(insideAnAction(this::askToRead)).isTrue();
    }

    @Test
    void outsideAnActionNobodyIsAsked() {
        try (MockedStatic<OutputRouter> routers = mockStatic(OutputRouter.class)) {
            routers.when(OutputRouter::getInstance).thenReturn(router);

            assertThat(askToRead()).isFalse();
        }
        verify(router, never()).getConfirmation(anyString());
    }
}
