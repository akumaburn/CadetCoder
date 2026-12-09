package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.timers.AgentTimer;
import com.eonmux.cadetcoder.timers.TimerInterval;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What one {@code timer create} asked for.
 *
 * <p>The instruction is every token that is not an option, kept as separate words. A model that
 * wrote {@code timer create --every 2m check the build} meant one instruction of four words, and
 * insisting it quote them would fail the call rather than teach it to.</p>
 *
 * @param every       how often the timer fires, or {@code null} when none was given
 * @param limit       how many times it may fire, or {@link AgentTimer#UNLIMITED}
 * @param instruction the words of what it reminds about, in order
 * @param error       what is wrong with the arguments, or {@code null} when they could be read
 */
record TimerRequest(Duration every, int limit, List<String> instruction, String error) {

    TimerRequest {
        instruction = Collections.unmodifiableList(new ArrayList<>(instruction));
    }

    /**
     * Reads the arguments of one {@code timer create}.
     *
     * @param args everything after {@code create}
     * @return what was asked for, or a request whose {@link #error()} says why it cannot be read
     */
    static TimerRequest read(String[] args) {
        Duration     every       = null;
        int          limit       = AgentTimer.UNLIMITED;
        List<String> instruction = new ArrayList<>();

        for (int i = 0; i < args.length; i++) {
            String  token    = args[i];
            boolean hasValue = i + 1 < args.length;
            if (hasValue && ("--every".equals(token) || "-e".equals(token))) {
                try {
                    every = TimerInterval.parse(args[++i]);
                } catch (IllegalArgumentException e) {
                    return unreadable(e.getMessage());
                }
            } else if (hasValue && ("--limit".equals(token) || "-l".equals(token))) {
                try {
                    limit = Math.max(0, Integer.parseInt(args[++i].trim()));
                } catch (NumberFormatException e) {
                    return unreadable("Not a number of firings: " + args[i]);
                }
            } else {
                instruction.add(token);
            }
        }
        return new TimerRequest(every, limit, instruction, null);
    }

    private static TimerRequest unreadable(String error) {
        return new TimerRequest(null, AgentTimer.UNLIMITED, List.of(), error);
    }

    /** The instruction as one line. */
    String instructionText() {
        return String.join(" ", instruction);
    }
}
