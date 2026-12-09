package com.eonmux.cadetcoder.ai.parsing;

import java.util.List;

/**
 * The replies in which a model says it cannot or will not act.
 *
 * <p>The inference strategies must not turn such a reply into an action: "I'm not sure which file
 * you mean" holds the word "file" and a guess could be made from it, but the model has said it has
 * nothing to do.</p>
 */
final class NonActionableReplies {

    private static final List<String> PHRASES = List.of(
            "i'm not sure",
            "i don't know",
            "i can't",
            "i cannot",
            "i'm unable",
            "not sure what to do",
            "unclear what you want",
            "i don't understand",
            "can you clarify",
            "could you be more specific",
            "i need more information",
            "i'm confused",
            "i don't have enough information",
            "not clear what",
            "unable to help",
            "can't help",
            "don't know how");

    private NonActionableReplies() {}

    /**
     * @param lowerReply the reply, lower-cased
     * @return whether it says the model cannot or will not act
     */
    static boolean isNonActionable(String lowerReply) {
        return PHRASES.stream().anyMatch(lowerReply::contains);
    }
}
