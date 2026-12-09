package com.eonmux.cadetcoder;

import com.eonmux.cadetcoder.session.SessionResumption;
import com.eonmux.cadetcoder.session.SessionStore;
import picocli.CommandLine.Option;

import java.util.function.Supplier;

/**
 * The global options that choose which saved session a run carries on, and how they are applied.
 *
 * <p>Mixed into {@link Main}'s command beside {@link GlobalOptions}. The field names are what
 * picocli shows as each option's parameter label, so they are part of the help text.</p>
 *
 * <p>Not thread-safe: picocli fills it, and the run that parsed it applies it, on one thread.</p>
 */
final class SessionOptions {

    @Option (names = {"-c", "--continue"}, description = "Continue the most recent session")
    private boolean continueSession;

    @Option (names = {"-r", "--resume"},
             description = "Resume a specific session by ID (see '/session list')")
    private String resumeSessionId;

    /**
     * Opens the session {@code --continue} or {@code --resume} asked for; a run that asked for
     * neither leaves the session to be opened by whatever first needs it.
     *
     * @param sessions the run's session, opened here only when one of the options asks for it
     * @return {@link SessionResumption#CARRY_ON} to go on with the run, otherwise the exit code
     */
    int open(Supplier<SessionStore> sessions) {
        if (continueSession) {
            return SessionResumption.continueMostRecent(sessions);
        }
        if (resumeSessionId != null) {
            return SessionResumption.resume(resumeSessionId, sessions);
        }
        return SessionResumption.CARRY_ON;
    }
}
