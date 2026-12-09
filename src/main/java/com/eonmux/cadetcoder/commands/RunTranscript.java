package com.eonmux.cadetcoder.commands;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The transcript of one run: every turn's entries, oldest first, as the model is shown them.
 *
 * <h2>Why it is one live list, and append-only</h2>
 *
 * <p>Each turn's prompt is a literal extension of the previous turn's, so a provider can serve the
 * shared prefix from cache. A step that sends a turn of its own -- chat's first analysis -- appends
 * that turn to this same list, so the executor's next turn repeats it. Only a fold rewrites it; see
 * {@link TranscriptCompactor}.</p>
 *
 * <h2>Why it travels in the context as itself</h2>
 *
 * <p>A run's context is a map of objects, and the list has to come back out of it as the list of
 * entries it went in as. Carried as this type, it is recognized for what it is rather than cast to
 * it.</p>
 *
 * <p>Not thread-safe: it belongs to one run, whose turns are taken one at a time.</p>
 */
final class RunTranscript {

    /** The context key the transcript is carried under. */
    static final String KEY = "conversationHistory";

    private final List<String> entries;

    /**
     * @param opening the entries the run starts with, oldest first; copied
     */
    RunTranscript(List<String> opening) {
        this.entries = new ArrayList<>(opening);
    }

    /**
     * The entries themselves, not a copy: every turn appends to this list.
     *
     * @return the live list, oldest first
     */
    List<String> entries() {
        return entries;
    }

    /**
     * The transcript a context carries, when it carries one.
     *
     * @param context a run's context, or a step's; may be {@code null}
     * @return the transcript, or empty when the context holds none
     */
    static Optional<RunTranscript> in(Map<String, Object> context) {
        return context != null && context.get(KEY) instanceof RunTranscript transcript
               ? Optional.of(transcript)
               : Optional.empty();
    }

    /**
     * The transcript a run's context carries, put there new when it has none.
     *
     * @param context the run's context
     * @return its transcript
     */
    static RunTranscript of(Map<String, Object> context) {
        return in(context).orElseGet(() -> {
            RunTranscript started = new RunTranscript(List.of());
            context.put(KEY, started);
            return started;
        });
    }

    /**
     * The entries a context's transcript holds, whether it is carried as itself or as a plain list.
     *
     * @param context a run's context
     * @return the entries, oldest first; empty when there are none
     */
    static List<?> entriesIn(Map<String, Object> context) {
        Optional<RunTranscript> carried = in(context);
        if (carried.isPresent()) {
            return carried.get().entries();
        }
        return context.get(KEY) instanceof List<?> history ? history : List.of();
    }

    /**
     * Renders transcript entries as the text of one prompt, oldest first.
     *
     * <p>The one rendering every turn uses. A command that sends a turn of its own before the
     * executor sends any (the first turn of {@code chat}) renders it here too, so the executor's next
     * turn begins with exactly the text that turn sent.</p>
     *
     * @param history the entries, oldest first
     * @return each entry followed by a line break
     */
    static String render(List<String> history) {
        StringBuilder prompt = new StringBuilder();
        for (String entry : history) {
            if (entry != null) {
                prompt.append(entry).append("\n");
            }
        }
        return prompt.toString();
    }

    /**
     * The transcript entry for one reply of the model.
     *
     * @param reply what the model said
     * @return the entry
     */
    static String replyEntry(String reply) {
        return "LLM: " + reply;
    }

    /**
     * The transcript entry for a message the person sent while the conversation ran.
     *
     * <p>Spelled as the session's own record of what the person said, so the model reads it the
     * way it reads the rest of the person's words.</p>
     *
     * @param message what the person sent
     * @return the entry
     */
    static String userEntry(String message) {
        return "User: " + message;
    }
}
