package com.eonmux.cadetcoder.util;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BinaryOperator;

/**
 * A map that holds at most a fixed number of entries, dropping the least recently used one to make
 * room for a new one.
 *
 * <p>What a run learns as it goes -- where a file turned out to be, what a provider refused, how
 * many characters a model's token covers -- is kept so it need not be learned again, and each such
 * memory is keyed by something the run meets as it works: a file name, a model. The bound is what
 * keeps a long session from growing one without limit, and least-recent use is what it gives up
 * first, because that is the memory the run is least likely to need again.</p>
 *
 * <p>Thread-safe: every operation holds this object's monitor, and none calls code it was given
 * except the merge function of {@link #merge}, which must be quick and must not reach back into
 * this cache.</p>
 *
 * @param <K> the key
 * @param <V> what is remembered under it
 */
public final class BoundedCache<K, V> {

    private final Map<K, V> entries;

    /**
     * @param capacity the most entries held; must be at least one
     * @throws IllegalArgumentException when the capacity is less than one
     */
    public BoundedCache(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("a cache must hold at least one entry: " + capacity);
        }
        this.entries = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > capacity;
            }
        };
    }

    /**
     * What is remembered under a key, which counts as using it.
     *
     * @param key the key
     * @return the value, or empty when nothing is held under it
     */
    public synchronized Optional<V> get(K key) {
        return Optional.ofNullable(entries.get(key));
    }

    /**
     * Whether something is remembered under a key, which counts as using it.
     *
     * @param key the key
     * @return whether a value is held under it
     */
    public synchronized boolean contains(K key) {
        return entries.get(key) != null;
    }

    /**
     * Remembers a value, replacing whatever was held under its key.
     *
     * @param key   the key
     * @param value the value; never {@code null}
     */
    public synchronized void put(K key, V value) {
        entries.put(key, Objects.requireNonNull(value, "value"));
    }

    /**
     * Remembers a value unless one is already held under its key.
     *
     * @param key   the key
     * @param value the value; never {@code null}
     * @return whether it was added, rather than found there already
     */
    public synchronized boolean add(K key, V value) {
        return entries.putIfAbsent(key, Objects.requireNonNull(value, "value")) == null;
    }

    /**
     * Remembers a value, combined with whatever was held under its key.
     *
     * @param key     the key
     * @param value   the value to hold when nothing is held, or to combine with what is
     * @param combine combines what was held with {@code value}, in that order
     */
    public synchronized void merge(K key, V value, BinaryOperator<V> combine) {
        entries.merge(key, Objects.requireNonNull(value, "value"), combine);
    }

    /** @return how many entries are held */
    public synchronized int size() {
        return entries.size();
    }
}
