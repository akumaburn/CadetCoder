package com.eonmux.cadetcoder;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * A service the composition root builds once, the first time something asks for it.
 *
 * <h2>Why some services wait to be asked for</h2>
 *
 * <p>Building them is not free of consequences a person can see. Opening the session reads and may
 * rewrite {@code session.json}, and reading {@code CADET.md} or opening the repository prints what
 * was found. A run that never needs them, such as {@code --version} or {@code ls}, must not show or
 * change any of that, so each is built by the first caller that needs it and handed to every caller
 * after.</p>
 *
 * <p>Thread-safe: the service is built at most once, under this object's monitor. A maker that
 * throws builds nothing, and the next caller tries again.</p>
 *
 * @param <T> the service
 */
public final class OnFirstUse<T> implements Supplier<T> {

    private final Supplier<T> maker;
    private T                 made;

    /** @param maker builds the service; called at most once, by the first {@link #get()} */
    public OnFirstUse(Supplier<T> maker) {
        this.maker = Objects.requireNonNull(maker, "maker");
    }

    /**
     * The service, built now if nothing asked for it before.
     *
     * @return the service
     */
    @Override
    public synchronized T get() {
        if (made == null) {
            made = Objects.requireNonNull(maker.get(), "the service built on first use");
        }
        return made;
    }

    /**
     * The service, if something already asked for it; never builds it.
     *
     * @return the service, or empty when nothing in this run needed it
     */
    public synchronized Optional<T> ifMade() {
        return Optional.ofNullable(made);
    }
}
