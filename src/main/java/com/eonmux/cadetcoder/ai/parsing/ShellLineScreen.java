package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.ai.parsing.SecurityValidator.SecurityLevel;
import com.eonmux.cadetcoder.security.NetworkCommands;

import java.util.List;

/**
 * The screen a shell line an action proposes passes through before the action is accepted.
 *
 * <p>Immutable once built; one screen may be shared by every thread that validates actions.</p>
 */
final class ShellLineScreen {

    /** The operators and expansions through which one line can run more than one command. */
    private static final List<String> INJECTION_VECTORS = List.of(";", "&&", "||", "`", "$(", "${");

    /** The gate {@code bash} consults before it starts a process, asked here for its verdict. */
    private final com.eonmux.cadetcoder.security.SecurityValidator gate;

    /** @param gate the gate that runs shell lines */
    ShellLineScreen(com.eonmux.cadetcoder.security.SecurityValidator gate) {
        this.gate = gate;
    }

    /**
     * Screens a line and records what was found.
     *
     * @param bashCommand the line the action would run
     * @param findings    receives the refusals, warnings and risk the line carries
     */
    void screen(String bashCommand, SecurityFindings findings) {
        // The gate decides network access with everything else, and puts a line that reaches the
        // network to the person when security.allowRemoteExecution is off.
        if (NetworkCommands.isReferencedBy(bashCommand)) {
            findings.warn("Network command detected: " + bashCommand, SecurityLevel.MEDIUM);
        }
        screenPrograms(bashCommand, findings);
        if (INJECTION_VECTORS.stream().anyMatch(bashCommand::contains)) {
            findings.warn("Complex bash command with potential injection vectors", SecurityLevel.MEDIUM);
        }
    }

    /**
     * Asks the gate that runs shell lines what it would make of this one.
     *
     * <h2>Why this screen does not judge the line itself</h2>
     *
     * <p>Refusing every listed name anywhere on the line would refuse {@code git rm --cached x}
     * for the word {@code rm}, which the gate reads as an argument of {@code git}. The model would
     * be told its action is not allowed, although the same line typed by the user runs.
     * The gate reads which programs a line starts, through operators, substitutions, {@code sh -c}
     * and wrappers such as {@code env} and {@code sudo}; one verdict for both steps keeps them from
     * disagreeing.</p>
     *
     * <p>A line the gate only cannot read -- a script file, a program built by expansion -- is a
     * warning here, and so is a line the gate holds for the person, such as one that runs
     * {@code sudo}. The approval step at execution asks about it, and refusing it here would take
     * that choice away from the user. Only a line the gate refuses outright is refused here.</p>
     *
     * @param bashCommand the line the action would run
     * @param findings    receives the refusal or what the approval step will ask about
     */
    private void screenPrograms(String bashCommand, SecurityFindings findings) {
        com.eonmux.cadetcoder.security.SecurityValidator.CommandScreening verdict =
                gate.screenCommand(bashCommand);
        if (verdict.allowed()) {
            return;
        }
        if (verdict.reconsiderable()) {
            findings.warn("Needs approval to run: " + verdict.reason(), SecurityLevel.LOW);
        } else {
            findings.refuse(SecurityValidator.REFUSED_COMMAND + verdict.reason());
        }
    }
}
