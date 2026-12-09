package com.eonmux.cadetcoder.security;

import com.eonmux.cadetcoder.security.SecurityValidator.CommandScreening;

/**
 * How the verdicts on the parts of one command line combine into the verdict on the line.
 *
 * <p>Stateless and thread-safe.</p>
 */
final class ScreeningVerdicts {

    private ScreeningVerdicts() {
    }

    /** Whether a verdict refuses outright, as opposed to allowing or not being able to tell. */
    static boolean isRefusal(CommandScreening verdict) {
        return !verdict.allowed() && !verdict.reconsiderable();
    }

    /**
     * The first of two verdicts that is not "allowed", so the reason reported is the earliest one.
     *
     * @param earlier the verdict so far
     * @param later   the next verdict; neither is a refusal
     * @return {@code earlier} when it already holds a doubt, otherwise {@code later}
     */
    static CommandScreening firstDoubt(CommandScreening earlier, CommandScreening later) {
        // A doubt only the person may settle outranks one anybody may: reported second, it would
        // be put to whoever settles the first, which under auto approval is the model.
        if (later.personOnly() && !earlier.personOnly()) {
            return later;
        }
        // The person is told every reason, since a yes to the first is a yes to the whole line.
        if (later.personOnly() && earlier.personOnly() && !earlier.reason().contains(later.reason())) {
            return CommandScreening.forThePerson(earlier.reason() + "; " + later.reason());
        }
        return earlier.allowed() ? later : earlier;
    }
}
