package com.eonmux.cadetcoder.commands;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * What one {@code websearch} invocation asked for.
 *
 * @param query      the words to search for, joined with spaces
 * @param filter     the domains to keep and to drop
 * @param maxResults how many results to keep, from 1 to {@link #MAX_RESULTS}
 * @param error      what is wrong with the arguments, or {@code null} when they are usable
 */
record WebSearchRequest(String query, DomainFilter filter, int maxResults, String error) {

    /** Number of results when --num-results is not supplied. */
    static final int DEFAULT_RESULTS = 5;

    /** Upper bound for --num-results; the DuckDuckGo Instant Answer API returns a bounded set. */
    static final int MAX_RESULTS = 25;

    private static final Set<String> ALLOW = Set.of("-a", "--allow");
    private static final Set<String> BLOCK = Set.of("-b", "--block");
    private static final Set<String> COUNT = Set.of("-n", "--num-results", "--num");

    /** Flags that take a value, so {@code --allow=<d>} means the same as {@code --allow <d>}. */
    private static final Set<String> VALUE_FLAGS =
            Set.of("-a", "--allow", "-b", "--block", "-n", "--num-results", "--num");

    /**
     * Reads the arguments of one invocation.
     *
     * <p>The inline {@code --flag=value} form is accepted as well as the space-separated one,
     * matching what the command catalog promises for every command. Every token that is not an
     * option, or that is an option with no value after it, is part of the query.</p>
     *
     * @param args the arguments as given
     * @return what was asked for, or an {@link #error()} saying what is wrong with it
     */
    static WebSearchRequest parse(String[] args) {
        String[]     expanded   = CommandOptions.expandInlineValues(args, VALUE_FLAGS);
        List<String> query      = new ArrayList<>();
        List<String> allowed    = new ArrayList<>();
        List<String> blocked    = new ArrayList<>();
        int          maxResults = DEFAULT_RESULTS;
        for (int i = 0; i < expanded.length; i++) {
            String  token    = expanded[i];
            boolean hasValue = i + 1 < expanded.length;
            if (hasValue && ALLOW.contains(token)) {
                allowed.add(expanded[++i]);
            } else if (hasValue && BLOCK.contains(token)) {
                blocked.add(expanded[++i]);
            } else if (hasValue && COUNT.contains(token)) {
                String count   = expanded[++i];
                String problem = countProblem(count);
                if (problem != null) {
                    return new WebSearchRequest("", new DomainFilter(null, null), 0, problem);
                }
                maxResults = Integer.parseInt(count);
            } else {
                query.add(token);
            }
        }
        return new WebSearchRequest(String.join(" ", query), new DomainFilter(allowed, blocked),
                                 maxResults, null);
    }

    /**
     * The argument vector picocli's bound fields stand for, so both entry points share
     * {@link #parse}.
     *
     * @param queryParts the query words, or {@code null}
     * @param allowed    the domains given with {@code -a}, or {@code null}
     * @param blocked    the domains given with {@code -b}, or {@code null}
     * @param numResults the result count, or {@code null}
     * @return the arguments, with the count left out when it is the default
     */
    static String[] argv(String[] queryParts, String[] allowed, String[] blocked,
                         Integer numResults) {
        List<String> args = new ArrayList<>();
        if (queryParts != null) {
            Collections.addAll(args, queryParts);
        }
        args.addAll(flagged("-a", allowed));
        args.addAll(flagged("-b", blocked));
        if (numResults != null && numResults != DEFAULT_RESULTS) {
            args.add("-n");
            args.add(numResults.toString());
        }
        return args.toArray(new String[0]);
    }

    /** Each value with the flag in front of it, or nothing when there are no values. */
    private static List<String> flagged(String flag, String[] values) {
        List<String> args = new ArrayList<>();
        if (values != null) {
            for (String value : values) {
                args.add(flag);
                args.add(value);
            }
        }
        return args;
    }

    /**
     * What is wrong with a result count, if anything.
     *
     * <p>Out-of-range counts are rejected up front, because negative, zero or huge values would
     * otherwise reach the result-limiting logic with no bound.</p>
     */
    private static String countProblem(String count) {
        int parsed;
        try {
            parsed = Integer.parseInt(count);
        } catch (NumberFormatException e) {
            return "Invalid value for --num-results: '" + count + "' is not a valid integer";
        }
        if (parsed < 1 || parsed > MAX_RESULTS) {
            return "--num-results must be between 1 and " + MAX_RESULTS;
        }
        return null;
    }
}
