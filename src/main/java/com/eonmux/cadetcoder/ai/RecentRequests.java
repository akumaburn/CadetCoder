package com.eonmux.cadetcoder.ai;

import java.util.List;

/**
 * The person's own most recent turns in the session, for a check that has to know what work was
 * asked for.
 *
 * <p>Implementations read the session without opening it: a run that has not opened its session
 * has no turns to show.</p>
 */
@FunctionalInterface
public interface RecentRequests {

    /** No turns, for a check made where there is no session to read. */
    RecentRequests NONE = count -> List.of();

    /**
     * @param count how many turns to return at most
     * @return the turns, oldest first; empty when the person has asked for nothing
     */
    List<String> recent(int count);
}
