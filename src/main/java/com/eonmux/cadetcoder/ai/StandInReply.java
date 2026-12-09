package com.eonmux.cadetcoder.ai;

import com.eonmux.cadetcoder.ai.StandInAnswer.Answer;
import com.eonmux.cadetcoder.ai.StandInAnswer.Question;

import java.util.Locale;
import java.util.Optional;

/**
 * What a model said when it answered a question for the user, read as an answer and a reason.
 *
 * <p>Stateless and thread-safe.</p>
 */
final class StandInReply {

    private static final String ANSWER_LABEL = "ANSWER:";
    private static final String REASON_LABEL = "BECAUSE:";
    private static final String NO_REASON    = "no reason given";

    private StandInReply() {
    }

    /**
     * Reads the model's reply.
     *
     * <p>The answer has to be the first thing said, as {@link SafetyCheck#read} requires of its
     * verdict: a model that talks the question through first uses both words while it does.</p>
     *
     * @param reply what the model said
     * @param kind  what kind of question was put, which decides what counts as an answer
     * @return the answer, or empty when the reply holds none
     */
    static Optional<Answer> read(String reply, Question kind) {
        String[] lines = ResponseSanitizer.sanitize(reply == null ? "" : reply).strip().split("\\R");
        int at = 0;
        while (at < lines.length && lines[at].isBlank()) {
            at++;
        }
        if (at == lines.length) {
            return Optional.empty();
        }
        int answeredOn = at;
        return answerOn(lines[at], kind).map(text -> new Answer(text, reasonAfter(lines, answeredOn)));
    }

    /** @return the answer the line gives, or empty when it is not an answer to this question */
    private static Optional<String> answerOn(String line, Question kind) {
        String first = plain(line);
        if (!first.toUpperCase(Locale.ROOT).startsWith(ANSWER_LABEL)) {
            return Optional.empty();
        }
        String text = first.substring(ANSWER_LABEL.length()).strip();
        if (kind == Question.OPEN) {
            return Optional.of(text);
        }
        String word = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return word.equals("yes") || word.equals("no") ? Optional.of(word) : Optional.empty();
    }

    /** @return the reason given on a line after the answer, or a stand-in when none was */
    private static String reasonAfter(String[] lines, int answeredOn) {
        for (int i = answeredOn + 1; i < lines.length; i++) {
            String line = plain(lines[i]);
            if (line.toUpperCase(Locale.ROOT).startsWith(REASON_LABEL)) {
                String given = line.substring(REASON_LABEL.length()).strip();
                return given.isEmpty() ? NO_REASON : given;
            }
        }
        return NO_REASON;
    }

    /** A line with the emphasis and bullets a model adds now and then taken off. */
    private static String plain(String line) {
        return line.strip().replaceAll("^[-*>`#\\s]+", "").replace("**", "").strip();
    }
}
