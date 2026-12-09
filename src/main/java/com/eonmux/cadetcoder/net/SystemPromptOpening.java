package com.eonmux.cadetcoder.net;

import java.util.List;

/**
 * Where the opening a system prompt shares with every loop's other requests ends.
 *
 * <p>A provider that caches only up to a marker in the request reuses that opening only when a
 * marker sits exactly at its end, so a wire for such a provider asks this where to put one. What
 * the opening is depends on the prompts this tool sends, which the wire does not know; the layer
 * that composes the prompts answers.</p>
 *
 * <p>Implementations are thread-safe: one wire serves several threads.</p>
 */
@FunctionalInterface
public interface SystemPromptOpening {

    /** An answer for a wire that never marks an opening: every prompt is one part. */
    SystemPromptOpening NONE = prompt -> prompt == null ? List.of() : List.of(prompt);

    /**
     * A system prompt cut where the shared opening ends.
     *
     * @param systemPrompt the system prompt as it will be sent
     * @return the opening and the rest, the prompt alone when it has no shared opening, or nothing
     *         when there is no prompt
     */
    List<String> split(String systemPrompt);
}
