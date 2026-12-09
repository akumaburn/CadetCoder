package com.eonmux.cadetcoder.commands;

/**
 * What a {@code webfetch} invocation asked for after its URL.
 *
 * <p>The single source of truth for trailing-argument semantics: the step machine reads them with
 * {@link #parse}.</p>
 *
 * @param prompt     what to do with the page; empty when none was given
 * @param force      whether the confirmation was answered in advance
 * @param timeoutSec how long the fetch may take, in seconds
 * @param error      what is wrong with the arguments, or {@code null} when they are usable
 */
record WebFetchOptions(String prompt, boolean force, int timeoutSec, String error) {

    /** How long a fetch may take when nobody says, in seconds. */
    static final int DEFAULT_TIMEOUT = 30;

    /**
     * Parses {@code -t/--timeout}, {@code -f/--force}, and treats every other token as part of the
     * prompt. {@code args[0]} is the URL and is not consulted here.
     *
     * @param args the full argument array (index 0 is the URL)
     * @return the parsed values, or a result whose {@link #error()} is non-null on invalid input
     */
    static WebFetchOptions parse(String[] args) {
        StringBuilder prompt     = new StringBuilder();
        boolean       forceFlag  = false;
        int           timeoutSec = DEFAULT_TIMEOUT;

        for (int i = 1; i < args.length; i++) {
            if ((args[i].equals("-t") || args[i].equals("--timeout")) && i + 1 < args.length) {
                String raw     = args[++i];
                String problem = timeoutProblem(raw);
                if (problem != null) {
                    return new WebFetchOptions(null, false, 0, problem);
                }
                timeoutSec = Integer.parseInt(raw);
            } else if (args[i].equals("-f") || args[i].equals("--force")) {
                forceFlag = true;
            } else {
                if (prompt.length() > 0) {
                    prompt.append(' ');
                }
                prompt.append(args[i]);
            }
        }
        return new WebFetchOptions(prompt.toString(), forceFlag, timeoutSec, null);
    }

    /** What is wrong with a timeout as written, or {@code null} when it is a positive integer. */
    private static String timeoutProblem(String raw) {
        try {
            return Integer.parseInt(raw) <= 0 ? "Timeout must be a positive integer" : null;
        } catch (NumberFormatException e) {
            return "Invalid timeout value: " + raw;
        }
    }
}
