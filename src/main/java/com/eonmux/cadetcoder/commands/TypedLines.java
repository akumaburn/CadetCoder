package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ui.OutputRouter;

import java.util.Scanner;
import java.util.function.Supplier;

/**
 * Where the lines a person types in answer to a command come from.
 *
 * <p>Under the TUI they come through the shell prompt, because JLine owns {@code System.in};
 * otherwise straight from {@code System.in}, so a terminal, a pipe and a test's input all work.
 * The scanner is left open, because closing it would close the shared standard input.</p>
 *
 * <p>Stateless; each source it hands out is for one reader at a time.</p>
 */
final class TypedLines {

    private TypedLines() {
    }

    /**
     * A source of typed lines.
     *
     * @return a supplier giving the next line, or {@code null} at the end of input
     */
    static Supplier<String> source() {
        OutputRouter router = OutputRouter.getInstance();
        if (router.isRouting()) {
            return () -> router.getUserInput("");
        }
        Scanner scanner = new Scanner(System.in);
        return () -> scanner.hasNextLine() ? scanner.nextLine() : null;
    }
}
