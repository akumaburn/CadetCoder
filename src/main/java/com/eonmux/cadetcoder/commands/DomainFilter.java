package com.eonmux.cadetcoder.commands;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Which web hosts a search keeps, by the domains the caller allowed and blocked.
 *
 * <p>A host matches a domain when it equals it or is a subdomain of it, on a dot boundary, so
 * {@code en.wikipedia.org} matches {@code wikipedia.org} and {@code notwikipedia.org} does not. A
 * block wins over an allow, and a non-empty allow-list keeps nothing it does not name.</p>
 *
 * <p>Immutable: the lists are copied in and handed out unmodifiable.</p>
 *
 * @param allowed the domains to keep; empty keeps every host that is not blocked
 * @param blocked the domains to drop
 */
record DomainFilter(List<String> allowed, List<String> blocked) {

    DomainFilter {
        allowed = copied(allowed);
        blocked = copied(blocked);
    }

    /** Copied rather than {@link List#copyOf}, because a domain may arrive as {@code null}. */
    private static List<String> copied(List<String> domains) {
        return domains == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(domains));
    }

    /**
     * Whether a result from this host is kept.
     *
     * @param host the result's host, or {@code null} when it has none
     * @return whether to keep it; a result with no host is kept only when no allow-list applies
     */
    boolean admits(String host) {
        if (host == null) {
            return allowed.isEmpty();
        }
        String lowered = host.toLowerCase(Locale.ROOT);
        if (blocked.stream().anyMatch(domain -> matches(lowered, domain))) {
            return false;
        }
        return allowed.isEmpty() || allowed.stream().anyMatch(domain -> matches(lowered, domain));
    }

    /**
     * This filter with the domains a person typed added to it.
     *
     * <p>Each line that starts {@code allow:} or {@code block:}, in any case, names one domain to
     * add to that list. Every other line is ignored.</p>
     *
     * @param answer what the person typed, one domain per line
     * @return a new filter holding these domains and the typed ones
     */
    DomainFilter withAnswer(String answer) {
        List<String> moreAllowed = new ArrayList<>(allowed);
        List<String> moreBlocked = new ArrayList<>(blocked);
        for (String line : answer.split("\n")) {
            if (line.toLowerCase().startsWith("allow:")) {
                moreAllowed.add(line.substring(6).trim());
            } else if (line.toLowerCase().startsWith("block:")) {
                moreBlocked.add(line.substring(6).trim());
            }
        }
        return new DomainFilter(moreAllowed, moreBlocked);
    }

    /** True when {@code host} equals {@code domain} or is a dot-boundary subdomain of it. */
    private static boolean matches(String host, String domain) {
        if (domain == null) {
            return false;
        }
        String d = domain.trim().toLowerCase(Locale.ROOT);
        if (d.isEmpty()) {
            return false;
        }
        return host.equals(d) || host.endsWith("." + d);
    }
}
