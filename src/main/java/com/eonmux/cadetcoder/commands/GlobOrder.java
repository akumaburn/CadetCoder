package com.eonmux.cadetcoder.commands;

import java.util.Comparator;
import java.util.Locale;

/**
 * The order glob results are listed in.
 *
 * @param sortBy   {@code name}, {@code size} or {@code time}, in any case; anything else is time
 * @param reversed whether the order is reversed ({@code -r})
 */
record GlobOrder(String sortBy, boolean reversed) {

    /** @return the comparator for this order */
    Comparator<GlobMatch> comparator() {
        Comparator<GlobMatch> comparator = byKey();
        return reversed ? comparator.reversed() : comparator;
    }

    private Comparator<GlobMatch> byKey() {
        String key = sortBy.toLowerCase(Locale.getDefault());
        if ("name".equals(key)) {
            return Comparator.comparing(GlobMatch::fileName);
        }
        if ("size".equals(key)) {
            return Comparator.comparingLong(GlobMatch::size);
        }
        return Comparator.comparing(GlobMatch::modifiedTime);
    }
}
