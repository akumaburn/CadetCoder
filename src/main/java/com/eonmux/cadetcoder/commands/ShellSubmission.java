package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.PromptAttachments;
import com.eonmux.cadetcoder.ai.request.PromptImage;
import com.eonmux.cadetcoder.logging.SessionLogger;
import com.eonmux.cadetcoder.security.SecretRedactor;

import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * What happens to a line once Enter is pressed: it runs, it waits its turn behind the command that
 * is running, or it is refused while that command is still stopping -- and how a run is stopped.
 *
 * <h2>Why one command at a time</h2>
 *
 * <p>The shell's registry holds one object per command, shared by every line the session runs,
 * so two commands running at once would act on the same objects.
 * A line typed while a command runs is therefore queued, never started beside it, and the queue is
 * dropped when the run is stopped: a line queued behind a run nobody wanted any more would start
 * the moment the stop completed. See {@link InteractiveShell#classifyNewCommand}.</p>
 *
 * <p>Runs on the render thread, except {@link #requestInterrupt}, which a command thread may call
 * too; what it changes is shared through the thread-safe state it holds.</p>
 */
final class ShellSubmission {

    /**
     * The parts of the shell a submission reads and writes.
     *
     * @param editor       the line being typed, its history, and what its paste markers stand for
     * @param prompt       a running command's question, while one is waiting for the answer
     * @param activity     whether a command is running, and the region its output goes into
     * @param scrollback   where the shell's own lines and notices are written
     * @param navigation   the console's focus, which a new run returns to the live view
     * @param commandNames the command names a line is routed against
     * @param queued       the lines sent while a command runs, waiting for it or its next turn
     * @param attachments  the pictures the model's next prompt carries, which are the line's
     *                     while its command runs
     */
    record Wiring(ShellLineEditor editor, PromptHandshake prompt, ShellActivity activity,
                  ShellScrollback scrollback, ShellNavigation navigation,
                  Supplier<Set<String>> commandNames, QueuedMessages queued,
                  PromptAttachments attachments) {
    }

    private final Wiring                     parts;
    private final BiConsumer<String, String> execute;
    private final Runnable                   finished;

    /**
     * @param parts    what a submission reads and writes
     * @param execute  runs one line on the command thread, given the line as typed and the line
     *                 with each paste marker put back
     * @param finished called on the command thread once a run has ended, before the shell is idle
     */
    ShellSubmission(Wiring parts, BiConsumer<String, String> execute, Runnable finished) {
        this.parts    = parts;
        this.execute  = execute;
        this.finished = finished;
    }

    /**
     * Enter, with something typed: runs the line, queues it, or refuses it.
     *
     * <p>What RUNS is the line with each marker put back to the text it stands for. What is shown
     * and kept is the line as it was typed: a marker is there because the thing it stands for was too
     * big to read at the prompt, and it is no more readable as a result heading, a history entry or a
     * line of the transcript.</p>
     *
     * <p>What is RECORDED is not always what was typed. The session log, history.log and the saved
     * transcript all outlive the session and none is owner-restricted, so a key typed at the prompt
     * would be persisted somewhere more readable than the config file it was headed for. The line
     * still EXECUTES as typed; only the copy that is kept is masked.</p>
     *
     * @param typed the line as typed, trimmed and not empty
     */
    void submit(String typed) {
        InteractiveShell.Admission admission = InteractiveShell.classifyNewCommand(
                parts.activity().busy(), parts.queued().size());
        if (admission == InteractiveShell.Admission.REFUSE_STILL_STOPPING) {
            parts.scrollback().notice(
                    "The previous command is still stopping. Press Ctrl+Q to quit if it will not.");
            return;
        }
        parts.editor().discard();

        String command  = parts.editor().expand(typed);
        String recorded = SecretRedactor.redactCommandLine(typed);
        SessionLogger.getInstance().logUserInput(recorded);
        parts.editor().remember(recorded);

        if (admission == InteractiveShell.Admission.QUEUE) {
            queue(typed, recorded, command);
            return;
        }
        start(typed, recorded, command);
    }

    /**
     * Keeps a line typed while a command runs, for the conversation the command is having or for
     * when the command ends.
     *
     * <p>A message for the model joins a running conversation at its next turn. A command, or a
     * line with a picture, waits for the command to end: a picture is attached to a whole command,
     * and a turn of somebody else's run is not one.</p>
     */
    private void queue(String typed, String recorded, String command) {
        InputRouter.Routed routed = InputRouter.route(
                typed, command, parts.commandNames().get(), InputRouter.Mode.CONVERSATION);
        boolean message = !routed.isEmpty() && !routed.isCommand()
                          && parts.editor().picturesIn(typed).isEmpty();
        int waiting = parts.queued().add(new QueuedMessages.Line(
                typed, recorded, command, message ? routed.getText() : null));
        parts.scrollback().notice("Queued: " + recorded
                                  + (waiting > 1 ? " (" + waiting + " waiting)" : ""));
    }

    /**
     * Starts the next queued line once the shell is idle and nothing is being asked.
     *
     * @return whether a line was started
     */
    boolean startTheNextQueuedLine() {
        if (parts.activity().isProcessing() || parts.prompt().isActive()) {
            return false;
        }
        QueuedMessages.Line next = parts.queued().next();
        if (next == null) {
            return false;
        }
        start(next.typed(), next.shown(), next.expanded());
        return true;
    }

    /**
     * Runs one line on a command thread of its own.
     *
     * <p>Each command opens a fresh result region, and a focused view returns to live so the user
     * sees the command they just launched.</p>
     *
     * <p>The pictures this line still asks for are read from the line rather than from what was
     * dropped: a marker deleted before Enter is a screenshot the user thought better of. They are
     * attached for the turn and dropped again when it ends, so a picture is never carried into a
     * later, unrelated question.</p>
     *
     * @param typed    the line as typed, paste markers and all
     * @param recorded the line as typed with secrets masked, as it is shown and kept
     * @param command  the line with each paste marker put back, which is what runs
     */
    private void start(String typed, String recorded, String command) {
        parts.navigation().exitFocus();
        parts.activity().setSegment(parts.scrollback().openCommand(recorded));
        parts.activity().begin(ShellActivityLine.opening(recorded, parts.commandNames().get()));

        List<PromptImage> pictures = parts.editor().picturesIn(typed);
        Thread commandThread = new Thread(() -> {
            try {
                parts.attachments().attach(pictures);
                execute.accept(typed, command);
            } finally {
                parts.attachments().clear();
                parts.queued().ownedBy(null);
                finished.run();
                parts.activity().end();
            }
        });
        commandThread.setDaemon(true);
        // Named before it starts, so the command's conversation can take what is queued from its
        // first turn.
        parts.queued().ownedBy(commandThread);
        commandThread.start();
    }

    /**
     * Asks the running command to stop, if one is running.
     *
     * <p>What is typed stays, so a stop costs nothing that was being written. A key typed at a hidden
     * prompt is the exception: it is drawn masked only while the prompt is up. A command blocked on a
     * prompt is released, so the interrupt actually unwedges the command thread.</p>
     *
     * <p>The lines sent after the command are not run after a stop. Each one is in the history as
     * it was queued, so Up brings it back unchanged, one line at a time.</p>
     *
     * @return whether there was a command to stop
     */
    boolean requestInterrupt() {
        if (!parts.activity().requestInterrupt()) {
            return false;
        }
        parts.scrollback().notice("Command interruption requested");
        boolean secret = parts.prompt().isActive() && parts.prompt().isSecret();
        parts.prompt().cancel();
        if (secret) {
            parts.editor().discard();
        }
        int unsent = parts.queued().takeAll().size();
        if (unsent > 0) {
            parts.scrollback().notice(unsent == 1
                                      ? "1 queued line was not sent. Press Up to recall it."
                                      : unsent + " queued lines were not sent. Press Up to recall"
                                        + " them.");
        }
        return true;
    }
}
