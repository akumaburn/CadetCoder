package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.harness.ledger.LedgerException;
import com.eonmux.cadetcoder.harness.ledger.LedgerStats;
import com.eonmux.cadetcoder.harness.ledger.Transition;
import com.eonmux.cadetcoder.harness.model.ModelStoreException;
import com.eonmux.cadetcoder.harness.run.RecordedRun;
import com.eonmux.cadetcoder.harness.run.RunRecord;
import com.eonmux.cadetcoder.harness.run.RunRecordException;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Supplier;

/**
 * Opens the records that {@code agent} runs leave behind.
 *
 * <h2>What this is for</h2>
 *
 * <p>A run under the harness writes down everything it established: what really happened, in a hash
 * chain that cannot be quietly edited; every version of the theory it held about the project and the
 * certificate each one earned; and whatever it wrote down for itself. All of it went into
 * {@code .cadet/runs} and nothing in the tool ever opened it again, so the evidence the harness
 * exists to produce could be reached only by someone who knew the layout. Evidence nobody can read
 * is not evidence.</p>
 *
 * <h2>Why it only reads</h2>
 *
 * <p>There is no {@code runs delete} and no {@code runs clean}. A record is the only account of what
 * an agent did to somebody's repository, and the value of an append-only chain is exactly that
 * nothing which can read it can also revise it. Records are ordinary directories under the project;
 * removing them is a job for the tools people already use to remove directories, where the decision
 * is unmistakably theirs.</p>
 */
@picocli.CommandLine.Command (name = "runs", description = "Read what past agent runs recorded")
public final class RunsCommand implements CommandRegistry.Command {

    /** How wide a run's name column is: {@code yyyyMMdd-HHmmss} and a few characters of suffix. */
    private static final int NAME_WIDTH = 24;

    /** How wide the column that says how a run ended is. */
    private static final int STATE_WIDTH = 11;

    /** How much of one transition is shown before the rest is left for the ledger file. */
    private static final int TRANSITION_WIDTH = 200;

    /** How many transitions {@code runs ledger} prints when it is not told. */
    private static final int DEFAULT_TRANSITIONS = 20;

    /** Where the project whose runs are read is, asked each time the command runs. */
    private final Supplier<Path> project;

    /**
     * @param project where the project whose runs are read is; asked on every run rather than once,
     *                so the command reads the project it is run in, not the one it was built in
     */
    public RunsCommand(Supplier<Path> project) {
        this.project = Objects.requireNonNull(project, "project");
    }

    /**
     * The project as every other command in this tool means it: the directory this process was
     * started in.
     *
     * @return that directory
     */
    public static Path workingDirectory() {
        return Paths.get(System.getProperty("user.dir"));
    }

    @Override
    public int execute(String[] args) {
        String asked = args == null || args.length == 0 ? "list"
                                                        : args[0].trim().toLowerCase(Locale.ROOT);
        try {
            return switch (asked) {
                case "list"   -> list();
                case "show"   -> show(argument(args, 1));
                case "ledger" -> ledger(argument(args, 1), argument(args, 2));
                default       -> unknown(asked);
            };
        } catch (RunRecordException | LedgerException | ModelStoreException failure) {
            OutputFormatter.printError(failure.getMessage());
            return 1;
        }
    }

    /** @return the project whose runs are being read */
    private Path project() {
        return project.get();
    }

    /** Every run this project has a record of, newest first. */
    private int list() {
        List<RecordedRun> found = RecordedRun.under(project());
        if (found.isEmpty()) {
            OutputFormatter.printInfo("No runs recorded yet. "
                                      + CommandUsage.render("agent \"<task>\"") + " records one.");
            return 0;
        }
        OutputFormatter.printHeader("Runs");
        for (RecordedRun run : found) {
            OutputFormatter.printInfo(String.format("  %-" + NAME_WIDTH + "s %-" + STATE_WIDTH
                                                    + "s %s", run.name(), state(run), about(run)));
        }
        OutputFormatter.printInfo(CommandUsage.render("runs show <name>") + " opens one; "
                                  + CommandUsage.render("runs ledger <name>")
                                  + " prints what really happened.");
        return 0;
    }

    /** One run in full: what it was asked for, what it came to, and what it established. */
    private int show(String reference) {
        Optional<RecordedRun> found = RecordedRun.named(project(), reference);
        if (found.isEmpty()) {
            return noSuchRun(reference);
        }
        return RecordedRunReport.printInFull(found.get()) ? 0 : 1;
    }

    /** The last few things that really happened, as the chain recorded them. */
    private int ledger(String reference, String howMany) {
        Optional<RecordedRun> found = RecordedRun.named(project(), reference);
        if (found.isEmpty()) {
            return noSuchRun(reference);
        }
        OptionalInt count = transitionCount(howMany);
        if (count.isEmpty()) {
            OutputFormatter.printError("Not a number of transitions: " + howMany);
            return 1;
        }
        RecordedRun           run      = found.get();
        Optional<LedgerStats> evidence = run.evidence();
        if (evidence.isEmpty()) {
            OutputFormatter.printInfo("This run recorded nothing: there is no ledger in "
                                      + run.record().directory());
            return 0;
        }
        printLedgerTail(run, evidence.get(), count.getAsInt());
        return 0;
    }

    /**
     * How many transitions {@code runs ledger} was asked for.
     *
     * @param howMany the number as typed, or null when none was given
     * @return the count, at least 1; empty when the text is not a number
     */
    static OptionalInt transitionCount(String howMany) {
        if (howMany == null) {
            return OptionalInt.of(DEFAULT_TRANSITIONS);
        }
        try {
            return OptionalInt.of(Math.max(1, Integer.parseInt(howMany.trim())));
        } catch (NumberFormatException notANumber) {
            return OptionalInt.empty();
        }
    }

    private static void printLedgerTail(RecordedRun run, LedgerStats evidence, int count) {
        List<Transition> tail = run.lastTransitions(count);
        OutputFormatter.printHeader("Ledger of " + run.name() + "  (last " + tail.size() + " of "
                                    + evidence.transitions() + ")");
        for (Transition transition : tail) {
            OutputFormatter.printInfo("  " + oneLine(transition.toString(), TRANSITION_WIDTH));
        }
        OutputFormatter.printInfo("  in full: " + run.record().ledger());
    }

    private int noSuchRun(String reference) {
        String wanted = reference == null || reference.isBlank() ? RecordedRun.LATEST
                                                                 : reference.strip();
        OutputFormatter.printError("There is no run called " + wanted + " under "
                                   + project().resolve(RunRecord.RUNS));
        OutputFormatter.printInfo(CommandUsage.render("runs") + " lists the ones there are.");
        return 1;
    }

    private int unknown(String asked) {
        OutputFormatter.printError("There is no `" + CommandUsage.prefix() + "runs " + asked + "`.");
        OutputFormatter.printInfo("Usage:\n" + CommandUsage.render(getUsage()));
        return 1;
    }

    /** How a run ended, in the width of a column. */
    private static String state(RecordedRun run) {
        if (run.problem().isPresent()) {
            return "unreadable";
        }
        return run.summary().map(summary -> summary.over() ? summary.status() : "unfinished")
                            .orElse("no summary");
    }

    /** What a run was about, or what is wrong with the record if it will not say. */
    private static String about(RecordedRun run) {
        return run.problem().orElseGet(
                () -> run.summary().map(summary -> flat(summary.task()))
                                   .orElse("this record says nothing about itself"));
    }

    /** @return the text on one line, whole */
    private static String flat(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }

    private static String oneLine(String text, int width) {
        String whole = flat(text);
        return whole.length() <= width ? whole : whole.substring(0, width - 3) + "...";
    }

    private static String argument(String[] args, int index) {
        return args != null && args.length > index ? args[index] : null;
    }

    @Override
    public String getUsage() {
        return "runs                          every run this project recorded, newest first\n"
               + "runs show [<name>]            one run in full; the newest when unnamed\n"
               + "runs ledger [<name>] [<n>]    the last n things that really happened\n"
               + "  A name is any unambiguous beginning of one, or `latest`.\n"
               + "  Records are written by `agent`, kept with the project and never changed\n"
               + "  afterwards; `runs show` names the directory one is in.";
    }
}
