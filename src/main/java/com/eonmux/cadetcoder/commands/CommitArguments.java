package com.eonmux.cadetcoder.commands;

import java.util.ArrayList;
import java.util.List;

/**
 * The arguments of one {@code commit}: the words of the message and the two flags it accepts.
 *
 * <p>Read from the argument vector, which is the only input the interactive shell gives a command.
 * Any token that is not one of the flags is a word of the message. Immutable.</p>
 *
 * @param messageParts the words of the commit message, in order; unmodifiable
 * @param stageAll     whether {@code -a} or {@code --all} was given
 * @param noVerify     whether {@code -n} or {@code --no-verify} was given
 */
record CommitArguments(List<String> messageParts, boolean stageAll, boolean noVerify) {

    CommitArguments {
        messageParts = List.copyOf(messageParts);
    }

    /**
     * Splits an argument vector into the flags and the message words.
     *
     * @param args the argument vector, without null entries
     * @return the flags given and the message words
     */
    static CommitArguments parse(String[] args) {
        boolean      stageAll = false;
        boolean      noVerify = false;
        List<String> words    = new ArrayList<>();
        for (String arg : args) {
            if (arg.equals("-a") || arg.equals("--all")) {
                stageAll = true;
            } else if (arg.equals("-n") || arg.equals("--no-verify")) {
                noVerify = true;
            } else {
                words.add(arg);
            }
        }
        return new CommitArguments(words, stageAll, noVerify);
    }

    /**
     * The commit message the words make, joined by single spaces.
     *
     * @return the message, empty when no words were given
     */
    String message() {
        return String.join(" ", messageParts);
    }
}
