package com.eonmux.cadetcoder.harness.loop;

/**
 * What a run answers to outside itself: who watches it, whether it is still wanted, and what is
 * said into it while it goes on.
 *
 * @param watch   whoever is watching it happen
 * @param stop    whether whoever started it still wants it
 * @param signals what the world outside the run has to say to it while it is going
 */
public record Oversight(RunWatch watch, RunStop stop, RunSignals signals) {

    /**
     * @throws IllegalArgumentException if any part is missing
     */
    public Oversight {
        if (watch == null || stop == null || signals == null) {
            throw new IllegalArgumentException("a run needs a watch, a way to be called off and "
                                               + "somewhere to take signals from");
        }
    }

    /**
     * A run someone watches, that nobody can call off or speak into.
     *
     * @param watch whoever is watching it happen
     * @return the oversight
     */
    public static Oversight watchedBy(RunWatch watch) {
        return new Oversight(watch, RunStop.never(), RunSignals.none());
    }

    /**
     * The same oversight, with a way for whoever started the run to take it back.
     *
     * @param called whether whoever started it still wants it
     * @return the oversight
     */
    public Oversight stoppedWhen(RunStop called) {
        return new Oversight(watch, called, signals);
    }

    /**
     * The same oversight, with something outside the run speaking into it.
     *
     * @param said what the world outside the run has to say to it
     * @return the oversight
     */
    public Oversight hearing(RunSignals said) {
        return new Oversight(watch, stop, said);
    }
}
