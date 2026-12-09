package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.git.PushOptions;

import java.util.ArrayList;
import java.util.List;

/**
 * What one {@code push} was asked to do: whether to force it, whether to record the upstream, and
 * which branch to push.
 *
 * <p>Read from the argument vector rather than from the command's picocli fields, because the
 * interactive shell calls {@code execute(args)} without picocli and the registry hands every push
 * to the same command instance. Immutable.</p>
 *
 * @param force       whether to overwrite the remote's history with this branch's
 * @param setUpstream whether to record the pushed branch as this branch's upstream
 * @param branch      the branch to push, or {@code null} for the current one
 */
record PushRequest(boolean force, boolean setUpstream, String branch) {

    /** @return the push the repository is asked to carry out */
    PushOptions options() {
        return new PushOptions(force ? PushOptions.History.OVERWRITE : PushOptions.History.KEEP,
                               branch,
                               setUpstream ? PushOptions.Upstream.RECORD : PushOptions.Upstream.LEAVE);
    }

    /**
     * Reads the push options out of an argument vector. Tokens that are not options are left to
     * {@link #strayPositionals(String[])}; a {@code -b} with no value after it sets no branch.
     *
     * @param args the argument vector; null entries are skipped
     * @return the options the vector asked for
     */
    static PushRequest parse(String[] args) {
        boolean force       = false;
        boolean setUpstream = false;
        String  branch      = null;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (isForce(arg)) {
                force = true;
            } else if (isSetUpstream(arg)) {
                setUpstream = true;
            } else if (isBranch(arg) && i + 1 < args.length) {
                i++;
                branch = args[i];
            }
        }
        return new PushRequest(force, setUpstream, branch);
    }

    /**
     * The tokens in {@code args} that are neither a flag this command knows nor a flag's value.
     *
     * @param args the invocation's arguments, possibly null
     * @return the stray positionals, empty when the invocation is clean
     */
    static List<String> strayPositionals(String[] args) {
        List<String> stray = new ArrayList<>();
        if (args == null) {
            return stray;
        }
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg == null || isForce(arg) || isSetUpstream(arg)) {
                continue;
            }
            if (isBranch(arg) && i + 1 < args.length) {
                i++;
                continue;
            }
            stray.add(arg);
        }
        return stray;
    }

    /**
     * The argument vector that asks for this push, naming only the options that are set.
     *
     * @return the arguments, in the order branch, force, set-upstream
     */
    String[] arguments() {
        List<String> arguments = new ArrayList<>();
        if (branch != null) {
            arguments.add("--branch");
            arguments.add(branch);
        }
        if (force) {
            arguments.add("--force");
        }
        if (setUpstream) {
            arguments.add("--set-upstream");
        }
        return arguments.toArray(new String[0]);
    }

    private static boolean isForce(String arg) {
        return "-f".equals(arg) || "--force".equals(arg);
    }

    private static boolean isSetUpstream(String arg) {
        return "-u".equals(arg) || "--set-upstream".equals(arg);
    }

    private static boolean isBranch(String arg) {
        return "-b".equals(arg) || "--branch".equals(arg);
    }
}
