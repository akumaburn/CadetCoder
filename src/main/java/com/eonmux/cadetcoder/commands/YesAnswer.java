package com.eonmux.cadetcoder.commands;

/**
 * Whether a reply to a yes/no question of the {@code suggest} dialogue is a yes.
 *
 * <p>Only whole answers count: {@code yes}, {@code y}, {@code yeah}, {@code yep}, or a reply that
 * begins with {@code yes} or {@code y} as a word. A reply that merely contains the letters, such as
 * "yesterday", is not a yes. Stateless, and therefore safe to use from any thread.</p>
 */
final class YesAnswer {

    private YesAnswer() {
    }

    /**
     * Reads one reply.
     *
     * @param reply what was answered; {@code null} is not a yes
     * @return whether the reply says yes
     */
    static boolean in(String reply) {
        if (reply == null) {
            return false;
        }
        String lower = reply.trim().toLowerCase();
        return lower.equals("yes") || lower.equals("y") ||
               lower.equals("yeah") || lower.equals("yep") ||
               lower.startsWith("yes ") || lower.startsWith("y ");
    }
}
