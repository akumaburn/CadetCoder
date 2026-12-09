package com.eonmux.cadetcoder.commands;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The order a listing shows a directory's entries in.
 *
 * <p>By name unless time or size is asked for; time wins over size when both are. Directories
 * first and the reversal are applied on top of whichever key that is.</p>
 *
 * @param byTime    whether entries are ordered by modification time ({@code -t})
 * @param bySize    whether entries are ordered by size ({@code -S})
 * @param dirsFirst whether directories come before files ({@code -d})
 * @param reversed  whether the whole order is reversed ({@code -r})
 */
record ListingOrder(boolean byTime, boolean bySize, boolean dirsFirst, boolean reversed) {

    /**
     * The entries in this order.
     *
     * @param entries the entries, in any order
     * @return a new list holding them in this order
     */
    List<ListingEntry> sorted(List<ListingEntry> entries) {
        List<ListingEntry> sorted = new ArrayList<>(entries);
        sorted.sort(comparator());
        return sorted;
    }

    private Comparator<ListingEntry> comparator() {
        Comparator<ListingEntry> comparator = byKey();
        if (dirsFirst) {
            comparator = Comparator.comparing((ListingEntry entry) -> !entry.isDirectory())
                                   .thenComparing(comparator);
        }
        return reversed ? comparator.reversed() : comparator;
    }

    private Comparator<ListingEntry> byKey() {
        if (byTime) {
            return Comparator.comparing(entry -> entry.attrs().lastModifiedTime());
        }
        if (bySize) {
            return Comparator.comparingLong(entry -> entry.attrs().size());
        }
        return Comparator.comparing(entry -> entry.name().toLowerCase());
    }
}
