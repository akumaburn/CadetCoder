package com.eonmux.cadetcoder.session;

import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.function.Supplier;

/**
 * Which session a run starts in when the command line named one it did not start itself.
 *
 * <h2>Why the two flags are decided in one place</h2>
 *
 * <p>{@code --resume <id>} and {@code --continue} ask the same question, and two pieces of code
 * answering it hold two different ideas of what a failure is: one stops when the session will not
 * load, the other announces that it is continuing a session it has just failed to open, and the
 * work goes into whatever session happens to be current. Deciding once means neither flag can be
 * given the careful answer while the other is given none.</p>
 *
 * <h2>Why an exit code rather than an exception</h2>
 *
 * <p>The caller is a front door whose whole job is to return one, and a session that is not there
 * is a thing the user asked for that cannot be done -- not a fault in the program.</p>
 */
public final class SessionResumption {

    /** Nothing was asked for, or what was asked for is now open. */
    public static final int CARRY_ON = 0;

    /** The session named on the command line could not be opened, and it was named for a reason. */
    public static final int UNAVAILABLE = 1;

    private SessionResumption() {
    }

    /**
     * Opens the most recent session, for {@code --continue}.
     *
     * <p>A run with nothing archived to continue carries on in the session it has, after saying
     * so.</p>
     *
     * @param sessions the run's session, opened only now: a run that names no session must not
     *                 load one, or its exit would save it
     * @return {@link #CARRY_ON} to go on with the run, {@link #UNAVAILABLE} to stop
     */
    public static int continueMostRecent(Supplier<SessionStore> sessions) {
        SessionStore store  = sessions.get();
        SessionState recent = store.getMostRecentSession();
        if (recent == null) {
            OutputFormatter.printWarning("No recent session found");
            return CARRY_ON;
        }
        return opened(store, recent.getSessionId());
    }

    /**
     * Opens the session {@code --resume} named.
     *
     * @param sessionId the id {@code --resume} was given
     * @param sessions  the run's session, opened only now, for the reason
     *                  {@link #continueMostRecent} gives
     * @return {@link #CARRY_ON} to go on with the run, {@link #UNAVAILABLE} to stop
     */
    public static int resume(String sessionId, Supplier<SessionStore> sessions) {
        return opened(sessions.get(), sessionId);
    }

    /**
     * @return whether the run may go on, given what loading the session did
     */
    private static int opened(SessionStore sessions, String sessionId) {
        return sessions.loadSessionById(sessionId) ? CARRY_ON : UNAVAILABLE;
    }
}
