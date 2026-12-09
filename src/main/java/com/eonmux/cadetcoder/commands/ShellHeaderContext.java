package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.UberMode;
import com.eonmux.cadetcoder.ai.metrics.RequestMetrics;
import com.eonmux.cadetcoder.ai.metrics.RequestMetricsRecorder;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.logging.CadetLogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.UnaryOperator;

/**
 * What the header bar's context group says -- the modes in force, the model, the branch and the
 * rates -- and which of them give way when the bar is too narrow for all four.
 *
 * <p>Read from the rest of the application: the configuration, the git checkout, the metrics
 * recorder and the registries of timers and jobs. The bar itself only decides where the group goes;
 * this decides what is in it.</p>
 *
 * <p>Immutable; a fresh one is read for every frame.</p>
 *
 * @param modes     what has been switched on that changes how a run behaves; may be empty
 * @param modelPart the provider and model, or a stand-in when none is set
 * @param branch    the git branch; may be empty
 * @param rates     the throughput figures; may be empty
 */
record ShellHeaderContext(String modes, String modelPart, String branch, String rates) {

    /** How far up the tree to look for a repository before giving up. */
    private static final int GIT_SEARCH_DEPTH = 12;

    /** How many characters of a detached HEAD's hash are shown. */
    private static final int SHORT_HASH = 7;

    private static final CadetLogger LOG = CadetLogger.getLogger(ShellHeaderContext.class);

    /**
     * The group as it stands now.
     *
     * @param branch   the branch as last read, which is cached by the bar because reading it
     *                 touches the filesystem
     * @param settings the model settings: which model answers, and whether uber mode is on; what
     *                 the model's requests measured, whose throughput is shown; and the session's
     *                 timers and jobs, which are counted
     * @return the pieces
     */
    static ShellHeaderContext current(String branch, ShellSettings settings) {
        AiConfig ai       = settings.ai();
        String                 provider = ShellColumns.nz(ai.getProvider());
        String                 model    = ShellColumns.nz(ai.getModel());
        return new ShellHeaderContext(modesInForce(ai, settings.background()),
                                      modelPart(provider, model), ShellColumns.nz(branch),
                                      sessionRates(settings.metrics()));
    }

    /**
     * Fits the context group into the columns it has.
     *
     * <p>Pieces go in order of how easily the reader can do without them, and the LAST one
     * standing is the model. Clipping the joined text instead would have cut whichever piece
     * happened to be on the end -- which is the rates, then the branch, then the model's own
     * name, so a narrow terminal ended up showing the front half of {@code anthropic/claude-}
     * and nothing else.</p>
     *
     * <p>The modes lead but are given up before the model, which is the one ordering that is
     * right in both directions: a mode nobody can see is a behaviour nobody expects, so it goes
     * where the eye starts; and a terminal too narrow for both is still more usefully told which
     * model is answering than that something is switched on.</p>
     *
     * @param separator what goes between the pieces
     * @param width     the columns available
     * @param elide     shortens the model part when even that will not fit
     * @return the text to show
     */
    String fit(String separator, int width, UnaryOperator<String> elide) {
        String everything = join(separator, modes, modelPart, branch, rates);
        if (everything.length() <= width) {
            return everything;
        }
        String withBranch = join(separator, modes, modelPart, branch);
        if (withBranch.length() <= width) {
            return withBranch;
        }
        String withModes = join(separator, modes, modelPart);
        if (withModes.length() <= width) {
            return withModes;
        }
        return modelPart.length() <= width ? modelPart : elide.apply(modelPart);
    }

    /** Joins the non-empty parts with {@code separator}. */
    private static String join(String separator, String... parts) {
        StringBuilder joined = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.isEmpty()) {
                continue;
            }
            if (joined.length() > 0) {
                joined.append(separator);
            }
            joined.append(part);
        }
        return joined.toString();
    }

    /**
     * What has been switched on that changes how a run behaves.
     *
     * <h2>Why these are on the bar at all</h2>
     *
     * <p>All three are invisible otherwise and all three change what happens next. Uber mode
     * outlives the session it was turned on in, so without a standing reminder the first sign of it
     * is a run that will not stop when it is expected to. A timer is set by the model several steps
     * back and fires into a later prompt, so a run that suddenly changes subject has no explanation
     * on screen unless the count is somewhere -- and the count is also the only warning that one
     * was left running after the thing it was watching finished. A background job is a process on
     * this machine that outlives the step that started it: it is using the computer whether or not
     * anybody remembers it, and the count is the only sign of it between the line that started it
     * and the line that says it has ended.</p>
     *
     * <p>Words rather than symbols: this is a line people read at a glance and neither state has an
     * icon anyone would recognise, so a mark would have to be learned before it meant anything.</p>
     *
     * @param ai         the model settings, which say whether uber mode is on
     * @param background the session's timers and jobs, which are counted
     * @return the modes in force, or an empty string when none are
     */
    static String modesInForce(AiConfig ai, BackgroundWork background) {
        StringBuilder shown = new StringBuilder();
        if (UberMode.isOn(ai)) {
            shown.append("uber");
        }
        appendCount(shown, background.timers().active().size(), "timer");
        appendCount(shown, background.jobs().running().size(), "job");
        return shown.toString();
    }

    /** Adds {@code "3 jobs"}, say, to what is already shown, when there are any. */
    private static void appendCount(StringBuilder shown, int count, String noun) {
        if (count <= 0) {
            return;
        }
        if (shown.length() > 0) {
            shown.append(' ');
        }
        shown.append(count).append(' ').append(noun).append(count == 1 ? "" : "s");
    }

    /** How the provider and model are named together, and what stands in when neither is set. */
    private static String modelPart(String provider, String model) {
        if (!model.isEmpty() && !provider.isEmpty()) {
            return provider + "/" + model;
        }
        if (!model.isEmpty()) {
            return model;
        }
        return provider.isEmpty() ? "no model set" : provider;
    }

    /**
     * Session throughput, aggregated across the shell and every worker.
     *
     * <p>Both halves come from the run's one recorder, so a worker run's requests are counted
     * here exactly as the shell's own are -- which is the point: during a worker run the shell issues
     * no requests at all, and a rate that ignored workers would read zero while the session was at
     * its busiest.</p>
     *
     * <p>Shown only once something has actually been measured, so an idle session is not decorated
     * with two zeroes.</p>
     *
     * @param recorder what the run's requests measured
     * @return e.g. {@code "1.2k in/s  340 out/s"}, or empty when nothing has moved recently
     */
    static String sessionRates(RequestMetricsRecorder recorder) {
        long in  = Math.round(recorder.windowInputTokensPerSecond());
        long out = Math.round(recorder.windowTokensPerSecond());
        if (in <= 0 && out <= 0) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        if (in > 0) {
            text.append(RequestMetrics.formatCompact(in)).append(" in/s");
        }
        if (out > 0) {
            if (text.length() > 0) {
                text.append("  ");
            }
            text.append(RequestMetrics.formatCompact(out)).append(" out/s");
        }
        return text.toString();
    }

    /**
     * The current git branch, read by walking up for a {@code .git/HEAD}.
     *
     * @return the branch name, a short hash on a detached HEAD, or empty outside a repository
     */
    static String readGitBranch() {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (int i = 0; i < GIT_SEARCH_DEPTH && dir != null; i++) {
            Path head = dir.resolve(".git").resolve("HEAD");
            if (Files.exists(head)) {
                return branchIn(head);
            }
            dir = dir.getParent();
        }
        return "";
    }

    /**
     * What a {@code HEAD} file names.
     *
     * <p>Best effort: a bar with no branch on it is better than a shell that will not draw, so a
     * file that cannot be read names nothing, and why is left in the log.</p>
     *
     * @param head the repository's {@code HEAD} file
     * @return the branch name, a short hash on a detached HEAD, or empty when it cannot be read
     */
    private static String branchIn(Path head) {
        try {
            String content = Files.readString(head).trim();
            if (content.startsWith("ref:")) {
                return content.substring(content.lastIndexOf('/') + 1);
            }
            return content.length() >= SHORT_HASH ? content.substring(0, SHORT_HASH) : content;
        } catch (IOException unreadable) {
            LOG.debug("Could not read " + head + " for the header bar: " + unreadable.getMessage());
            return "";
        }
    }
}
