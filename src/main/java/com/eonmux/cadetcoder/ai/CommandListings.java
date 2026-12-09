package com.eonmux.cadetcoder.ai;

import java.util.List;

/**
 * Every command list a loop's system prompt can open with, after the operating principles.
 *
 * <p>Declared here, where {@link SharedOpening} needs it, and implemented by the command catalog,
 * which belongs to the commands above this package; the composition root joins the two.</p>
 *
 * <p>Implementations answer from fixed text, so they are thread-safe.</p>
 */
@FunctionalInterface
public interface CommandListings {

    /**
     * @return each block as it follows the principles, heading included, in the order they are
     *         tried: one that is the start of another comes after it
     */
    List<String> blocks();
}
