package com.eonmux.cadetcoder.commands;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

/**
 * The shell's one input line, handed to one asker at a time.
 *
 * <h2>Why this is a type rather than three fields</h2>
 *
 * <p>As three fields on {@link InteractiveShell} — whether a prompt is up, its text, and the queue
 * the answer goes to — nothing ties them together or says that they describe exactly one question.
 * Two threads asking at once simply overwrite each other: the second installs its queue over the
 * first's, the UI delivers the typed answer to whichever is installed at that instant, and the
 * loser polls a queue nobody will ever fill until the runner stops. Its cleanup then correctly
 * declines to clear the winner's slot, so nothing reports a problem; the thread just never
 * returns.</p>
 *
 * <p>That is reachable in ordinary use. Worker runs execute several agent loops at once, and any
 * of them can ask. The symptom is an answered prompt that appears to be ignored and is immediately
 * asked again — one asker released, the next one's prompt going straight back up.</p>
 *
 * <p>So callers queue for the line instead of taking it. Waiting is timed rather than indefinite so
 * a runner that stops while a thread is queued releases it, rather than parking it behind a question
 * that will never be answered.</p>
 *
 * <p>Thread-safe: askers on any thread queue for the line through a fair lock, and the UI thread
 * reads the line's state and delivers answers through volatile fields and a single-slot queue.</p>
 */
final class PromptHandshake {

    /** How long a queued asker waits before re-checking that the UI is still running. */
    private static final long LIVENESS_POLL_MILLIS = 100;

    /**
     * Distinguishes a cancelled prompt from an empty answer.
     *
     * <p>Compared by identity, so a user who literally types this text is still treated as having
     * answered rather than cancelled.</p>
     */
    private static final String CANCELLED = new String("cancelled");

    /** Fair, so a waiting asker is served in arrival order rather than starved by later ones. */
    private final ReentrantLock line = new ReentrantLock(true);

    private volatile boolean               active;
    private volatile boolean               secret;
    private volatile String                text;
    private volatile BlockingQueue<String> response;

    /** @return whether a question is currently on the input line */
    boolean isActive() {
        return active;
    }

    /** @return whether the answer to the question on the line must not be drawn as typed */
    boolean isSecret() {
        return secret;
    }

    /** @return the question currently on the input line, or {@code null} when there is none */
    String text() {
        return text;
    }

    /**
     * Puts a question on the input line and waits for the answer.
     *
     * @param prompt    what to ask
     * @param uiRunning whether the UI can still deliver an answer; polled while waiting
     * @param onChange  run whenever the display needs repainting; may be {@code null}
     * @return the answer, or {@code ""} when the prompt was cancelled or the UI stopped
     */
    String ask(String prompt, BooleanSupplier uiRunning, Runnable onChange) {
        return ask(prompt, Echo.SHOWN, uiRunning, onChange);
    }

    /**
     * Puts a question on the input line whose answer is drawn as one mark per character.
     *
     * @param prompt    what to ask
     * @param uiRunning whether the UI can still deliver an answer; polled while waiting
     * @param onChange  run whenever the display needs repainting; may be {@code null}
     * @return the answer, or {@code ""} when the prompt was cancelled or the UI stopped
     */
    String askForSecret(String prompt, BooleanSupplier uiRunning, Runnable onChange) {
        return ask(prompt, Echo.MASKED, uiRunning, onChange);
    }

    /** How the answer to a question is drawn while it is typed. */
    private enum Echo {
        /** Drawn as typed. */
        SHOWN,
        /** Drawn as one mark per character. */
        MASKED
    }

    private String ask(String prompt, Echo echo, BooleanSupplier uiRunning, Runnable onChange) {
        if (!acquire(uiRunning)) {
            return "";
        }
        BlockingQueue<String> queue = new ArrayBlockingQueue<>(1);
        response = queue;
        text     = prompt;
        secret   = echo == Echo.MASKED;
        active   = true;
        repaint(onChange);
        try {
            return awaitAnswer(queue, uiRunning);
        } finally {
            clearLine(queue);
            repaint(onChange);
            line.unlock();
        }
    }

    /**
     * Waits for the answer to the question on the line.
     *
     * <p>Polled rather than blocked outright, so a quit that stops the runner releases this thread
     * instead of leaving it waiting on an answer that can no longer be typed.</p>
     *
     * @return the answer, or {@code ""} when the prompt was cancelled, the UI stopped, or the thread
     *         was interrupted
     */
    private static String awaitAnswer(BlockingQueue<String> queue, BooleanSupplier uiRunning) {
        try {
            while (true) {
                String answer = queue.poll(LIVENESS_POLL_MILLIS, TimeUnit.MILLISECONDS);
                if (answer != null) {
                    //noinspection StringEquality — identity is the point; see CANCELLED.
                    return answer == CANCELLED ? "" : answer;
                }
                if (!uiRunning.getAsBoolean()) {
                    return "";
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        }
    }

    /** Takes the question off the line once its asker is done with it. */
    private void clearLine(BlockingQueue<String> queue) {
        active = false;
        secret = false;
        text   = null;
        // Still guarded: a cancel from the UI thread may already have cleared the slot.
        if (response == queue) {
            response = null;
        }
    }

    /**
     * Delivers a typed answer to whoever is waiting.
     *
     * @param answer what the user typed
     * @return whether a prompt was waiting for it
     */
    boolean submit(String answer) {
        return deliver(answer == null ? "" : answer);
    }

    /**
     * Cancels the prompt that is up, releasing its asker with an empty answer.
     *
     * @return whether a prompt was cancelled
     */
    boolean cancel() {
        return deliver(CANCELLED);
    }

    private boolean deliver(String value) {
        if (!active) {
            return false;
        }
        active = false;
        BlockingQueue<String> queue = response;
        if (queue == null) {
            return false;
        }
        // The answer is the return value: a queue that would not take it has not answered
        // anything, and telling the caller otherwise leaves the asker waiting for a reply that
        // was reported as delivered.
        return queue.offer(value);
    }

    /** @return whether the line was acquired; {@code false} when the UI stopped while waiting */
    private boolean acquire(BooleanSupplier uiRunning) {
        try {
            while (!line.tryLock(LIVENESS_POLL_MILLIS, TimeUnit.MILLISECONDS)) {
                if (!uiRunning.getAsBoolean()) {
                    return false;
                }
            }
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void repaint(Runnable onChange) {
        if (onChange != null) {
            onChange.run();
        }
    }
}
