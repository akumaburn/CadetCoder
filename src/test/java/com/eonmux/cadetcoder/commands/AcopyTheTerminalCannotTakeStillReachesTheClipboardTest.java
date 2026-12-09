package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.Clipboard;

import dev.tamboui.terminal.Backend;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Copying by the terminal's escape sequence is one route of two: when it fails, the copy still
 * reaches the machine's own clipboard and the shell goes on.
 */
class AcopyTheTerminalCannotTakeStillReachesTheClipboardTest {

    private final Clipboard clipboard = mock(Clipboard.class);

    @Test
    void aUiThatCannotHandOverItsTerminalCostsOnlyThatRoute() {
        ShellTerminal terminal = new ShellTerminal(() -> {
            throw new IllegalStateException("the UI is closing");
        }, clipboard);

        assertThatCode(() -> terminal.copy("some text")).doesNotThrowAnyException();

        verify(clipboard).systemCopy("some text");
    }

    @Test
    void aTerminalThatBreaksOnTheSequenceCostsOnlyThatRoute() throws Exception {
        Backend backend = mock(Backend.class);
        doThrow(new IllegalStateException("the output is closed")).when(backend).writeRaw(anyString());
        ShellTerminal terminal = new ShellTerminal(() -> backend, clipboard);

        assertThatCode(() -> terminal.copy("some text")).doesNotThrowAnyException();

        verify(clipboard).systemCopy("some text");
    }
}
