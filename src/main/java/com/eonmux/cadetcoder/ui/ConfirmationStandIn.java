package com.eonmux.cadetcoder.ui;

/**
 * Who answers a yes or no question in the person's place, when a model asked for the work and the
 * permission mode lets it decide.
 *
 * <p>Declared here, where the console device asks its questions, and implemented with the model,
 * which sits above this package; the composition root hands it over through
 * {@link ConfiguredUi#answerInPlaceOfThePersonWith}.</p>
 *
 * <p>Implementations are asked from every command thread, so each method is safe to call from any
 * thread.</p>
 */
public interface ConfirmationStandIn {

    /** @return whether a question asked on this thread now is answered in the person's place */
    boolean answersNow();

    /**
     * Answers a yes or no question in the person's place, and says on the console what it answered.
     *
     * @param question the question
     * @return whether the answer is yes; {@code false} when it is no or no usable answer came
     */
    boolean confirms(String question);
}
