package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.session.SessionStore;
import picocli.CommandLine.Command;

import java.util.function.Supplier;

/**
 * The same loop, with each pass told nothing about what the last one said.
 *
 * <h2>Why the two are separate commands</h2>
 *
 * <p>What carries between passes decides what the loop is for, and the two uses are opposite. When
 * the passes build on one another, knowing what the last one tried saves this one from trying it
 * again. When they do not -- looking for what was missed, writing a second opinion, attacking a
 * problem the last attempt got stuck on -- being told what was just said is exactly what produces
 * the same answer again, and the point of the pass is that it does not.</p>
 *
 * <p>The project is still shared, because the project is where the work is. What is withheld is the
 * previous pass's account of itself.</p>
 *
 * <p>Not thread-safe, like {@link LoopCommand}.</p>
 */
@Command (name = "loopfresh",
        description = "Work at one goal over and over, each pass told nothing of the last")
public final class LoopFreshCommand extends LoopCommand {

    /**
     * @param chats      makes the conversation each pass runs in, dispatching through the registry
     *                   that holds this command
     * @param sessions   the run's session, which an interrupted loop saves where it stopped into
     * @param background the session's jobs and timers, which that point records
     * @param failures   reports a pass that failed unexpectedly, as the registry reports a command
     */
    public LoopFreshCommand(Supplier<ChatCommand> chats, Supplier<SessionStore> sessions,
                            BackgroundWork background, FailureReporter failures) {
        super(chats, sessions, background, failures);
    }

    @Override
    boolean carriesTheLastResult() {
        return false;
    }

    @Override
    String name() {
        return "loopfresh";
    }
}
