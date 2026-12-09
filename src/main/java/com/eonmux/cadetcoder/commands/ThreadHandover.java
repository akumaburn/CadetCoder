package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.resume.ResumeScope;
import com.eonmux.cadetcoder.security.FileGrants;
import com.eonmux.cadetcoder.timers.TimerScope;
import com.eonmux.cadetcoder.ui.InteractivePrompts;
import com.eonmux.cadetcoder.ui.OutputCapture;

/**
 * What goes with a piece of work when it is moved to a thread of its own.
 *
 * <h2>Why anything has to go with it</h2>
 *
 * <p>Seven things about a running command are held per thread, because each of them is about one
 * line of work rather than about the program: which sink is collecting what it prints, whose timers
 * it is setting, whether a model asked for it, whether it may stop and ask the user a question,
 * which run it is part of, which decides the run an interrupt saves a resume point for, whether it
 * is the shell's command, whose conversation takes the lines the person queues, and which files the
 * person allowed it to open. Every interruptible command is then dispatched on a freshly made
 * thread, so that an interrupt has a thread to land on -- and a fresh thread knows none of them.
 * Each of them, lost, fails differently and silently: a captured run comes back empty, a worker's
 * reminder is filed under the person at the terminal, a guard that asks whether the model is
 * driving answers "no" for a command the model has just asked for, and {@code commit} puts its
 * confirmation to a user who is never shown it -- which nobody can answer, so the model is told
 * its commit was declined.</p>
 *
 * <h2>Why they are gathered here rather than fixed one at a time</h2>
 *
 * <p>They are one fact -- what was true where the work was asked for -- and the thing that loses
 * them is one line of code. Gathered, the next thing that becomes true of a thread is carried across
 * that line by adding it in one place, rather than by someone noticing months later that it was not.</p>
 *
 * <p>Thread-safe: it holds no state. What it carries is read on the calling thread when
 * {@link #carrying} is called, and restored on whichever thread runs the result.</p>
 */
public final class ThreadHandover {

    private ThreadHandover() {
    }

    /**
     * Wraps {@code body} so it runs as though it were still on the calling thread.
     *
     * <p>Read on the calling thread, at the moment this is called, which is what makes it the
     * caller's context and not whatever happens to be true when the new thread starts.</p>
     *
     * @param queued the person's queued lines, whose owner the work takes over
     * @param body   the work about to be handed to another thread
     * @return the same work, wrapped; {@code null} for {@code null}
     */
    public static Runnable carrying(QueuedMessages queued, Runnable body) {
        if (body == null) {
            return null;
        }
        return queued.carrying(ResumeScope.carrying(TimerScope.carrying(
                ModelDispatch.carrying(InteractivePrompts.carrying(
                        FileGrants.carrying(OutputCapture.carrying(body)))))));
    }
}
