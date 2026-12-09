package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.error.FailureReporter;
import com.eonmux.cadetcoder.jobs.BackgroundWork;
import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import picocli.CommandLine.Command;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Works at one goal over and over, improving on what the last pass left.
 *
 * <h2>What this is for that a single run is not</h2>
 *
 * <p>An ordinary run ends when the model says the work is done, and a model says that as soon as it
 * stops seeing anything to do. For a goal with no finish line -- make this faster, raise the
 * coverage, tidy this package -- the first stopping point is nowhere near the best one, and the
 * model has no way of knowing that from inside the run that just ended. So the run is started
 * again, against the same goal, with the work it already did now sitting in the project in front of
 * it. Improvement comes from the repetition, which is why the count is the point and not a
 * ceiling.</p>
 *
 * <h2>Why every iteration runs</h2>
 *
 * <p>Stopping early when the model reports the goal met would put the decision back in the hands of
 * the participant that cannot check it, which is the thing {@code ubermode} exists to distrust, and
 * it would make this command an ordinary run with extra words. The count is what the user asked
 * for, so the count is what runs. Ctrl-C ends it, and is meant to.</p>
 *
 * <p>A pass that FAILED still counts, because it did work and the next one can read what it left. A
 * pass that could not reach the model at all did neither, and that one stops the loop; see
 * {@link LoopPasses}.</p>
 *
 * <h2>Why each iteration is its own conversation</h2>
 *
 * <p>A hundred iterations in one conversation is a transcript nothing can hold. Each one is a run
 * of its own, so its prompt starts small, and what carries between them is the project itself --
 * the files the last iteration changed are the files this one reads. {@link IterativeExecutor}
 * folds a transcript that approaches the model's input window, so a single long iteration stays
 * inside it too.</p>
 *
 * <h2>What carries over, and why so little of it</h2>
 *
 * <p>The tail of what the last iteration said, and nothing else. It is there so an iteration knows
 * what was just tried rather than trying it again; it is a tail rather than the whole run because
 * the whole run is the transcript this command exists to avoid carrying. {@code loopfresh} carries
 * nothing at all, for a goal where the last attempt is a rut rather than a foundation.</p>
 *
 * <p>Not thread-safe: one instance runs one loop at a time, on the thread the registry gives it.</p>
 */
@Command (name = "loop",
        description = "Work at one goal over and over, improving on what the last pass left")
public class LoopCommand extends LoggingCommandSupport
        implements CommandRegistry.InterruptibleCommand {

    /** How many times a loop runs when nobody says. */
    static final int DEFAULT_TIMES = 100;

    /**
     * The most iterations one command may ask for.
     *
     * <p>A loop spends a whole model run per iteration, so the difference between a typed
     * {@code 100} and a mistyped {@code 10000} is somebody's month of tokens. The ceiling is the
     * one thing here that is a ceiling.</p>
     */
    static final int MOST_TIMES = 1000;

    private CommandRegistry.InterruptionContext interruptionContext;

    /**
     * Makes the conversation each pass runs in, dispatching through the registry this command is
     * in.
     */
    private final Supplier<ChatCommand>  chats;
    /** The run's session, which an interrupted loop saves where it stopped into. */
    private final Supplier<SessionStore> sessions;
    /** The session's jobs and timers, which a point saved where the loop stopped records. */
    private final BackgroundWork         background;
    /** Reports a pass that failed unexpectedly, as the registry reports a command. */
    private final FailureReporter        failures;

    /**
     * @param chats      makes the conversation each pass runs in, dispatching through the registry
     *                   that holds this command
     * @param sessions   the run's session, which an interrupted loop saves where it stopped into
     * @param background the session's jobs and timers, which that point records
     * @param failures   reports a pass that failed unexpectedly, as the registry reports a command
     */
    public LoopCommand(Supplier<ChatCommand> chats, Supplier<SessionStore> sessions,
                       BackgroundWork background, FailureReporter failures) {
        this.chats      = Objects.requireNonNull(chats, "chats");
        this.sessions   = Objects.requireNonNull(sessions, "sessions");
        this.background = Objects.requireNonNull(background, "background");
        this.failures   = Objects.requireNonNull(failures, "failures");
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    /**
     * Whether the user has taken the loop back.
     *
     * <p>The context is consulted as well as the signal and the thread's own flag, because a loop
     * is the one command where the difference matters: a pass may take minutes, and a Ctrl-C the
     * registry's monitor saw but this thread has not is still a Ctrl-C.</p>
     */
    @Override
    public boolean shouldInterrupt() {
        return CommandRegistry.InterruptibleCommand.stopWasAsked(interruptionContext);
    }

    /** @return the run's session, which an interrupted loop saves where it stopped into */
    SessionStore session() {
        return sessions.get();
    }

    /** @return the session's jobs and timers, which a point saved where the loop stopped records */
    BackgroundWork background() {
        return background;
    }

    /** @return a new conversation for one pass, dispatching through this command's registry */
    ChatCommand newPassChat() {
        return chats.get();
    }

    /** @return what reports a pass that failed unexpectedly, as the registry reports a command */
    FailureReporter failures() {
        return failures;
    }

    /** @return whether what the last iteration said is put to the next one */
    boolean carriesTheLastResult() {
        return true;
    }

    /** @return the name this command is invoked by, for its own messages */
    String name() {
        return "loop";
    }

    @Override
    public int execute(String[] args) {
        Options options = Options.read(args);
        if (options.refusal() != null) {
            OutputFormatter.printError(options.refusal());
            OutputFormatter.printInfo(getUsage());
            return 1;
        }

        startCommandLogging(name(), args);
        OutputFormatter.printHeader(options.times() + " passes at: " + options.goal());
        OutputFormatter.printInfo("Ctrl-C ends it. Every pass runs; none of them decides to stop.");
        return new LoopPasses(this).run(options, args,
                                        new ResumePoint.Loop(1, options.times(), 0, null, null), "");
    }

    /**
     * Carries on an interrupted loop from the pass it was on.
     *
     * @param loop      how far the loop had got
     * @param arguments the loop's arguments as it was started with them
     * @param briefing  what the resumed pass is told about the interrupt, beyond its own record
     * @return the exit code
     */
    public int resume(ResumePoint.Loop loop, List<String> arguments, String briefing) {
        String[] args    = arguments.toArray(new String[0]);
        Options  options = Options.read(args);
        if (options.refusal() != null) {
            OutputFormatter.printError("The interrupted loop cannot be read back: " + options.refusal());
            return 1;
        }
        startCommandLogging(name(), args);
        OutputFormatter.printHeader("Pass " + loop.pass() + " of " + options.times() + " at: "
                                    + options.goal());
        return new LoopPasses(this).run(options, args, loop, briefing == null ? "" : briefing);
    }

    /**
     * @param iterations how many iterations a loop has run
     * @return them in words, as {@code 1 iteration} or {@code 42 iterations}
     */
    static String counted(int iterations) {
        return iterations + (iterations == 1 ? " iteration" : " iterations");
    }

    /**
     * What the loop says when the model stops answering during a pass.
     *
     * <h2>Why the pass's own iterations decide the wording</h2>
     *
     * <p>A pass that ran 123 iterations over four hours before the provider began failing is not
     * empty, and somebody told it "did no work" would take the work to be lost and not look for it.
     * Only a pass that never reached the model is said to have done nothing.</p>
     *
     * @param pass       the pass that was cut short, counting from one
     * @param times      how many passes the loop was asked for
     * @param done       how many passes finished before it
     * @param iterations how many iterations the cut-short pass ran
     * @return the message
     */
    static String cutShort(int pass, int times, int done, int iterations) {
        if (iterations == 0) {
            return "The model could not be reached, so pass " + pass + " did no work. Stopping with "
                   + (times - done) + " of the " + times + " passes unrun; the reason is above.";
        }
        return "The model stopped answering during pass " + pass + ", after " + counted(iterations)
               + ", so that pass did not finish. Its work so far is in the project. Stopping with "
               + (times - pass) + " of the " + times + " passes not started; the reason is above.";
    }

    /**
     * What one pass is asked for.
     *
     * <h2>Why the pass is numbered in the prompt</h2>
     *
     * <p>A model told only the goal reads the work already done as somebody else's and starts
     * again. Told that it is the fourth pass of a hundred at the same goal, it reads that work as
     * the thing it is improving, which is the whole arrangement.</p>
     *
     * @param goal     what the loop is working at
     * @param pass     which pass this is, counting from 1
     * @param of       how many there are
     * @param lastSaid what the previous pass ended by saying, or {@code null}
     * @return the request to put to the model
     */
    String request(String goal, int pass, int of, String lastSaid) {
        StringBuilder asked = new StringBuilder();
        asked.append(goal);
        asked.append("\n\nThis is pass ").append(pass).append(" of ").append(of)
             .append(" at that goal. ");
        if (pass == 1) {
            asked.append("Start it.");
        } else {
            asked.append("Earlier passes have already worked on it, and what they changed is in "
                         + "the project now. Read the current state of the work before deciding "
                         + "what to do, and improve on it rather than starting again or repeating "
                         + "what is already there.");
        }
        if (carriesTheLastResult() && lastSaid != null && !lastSaid.isBlank()) {
            asked.append("\n\nThe previous pass ended by saying:\n").append(lastSaid.strip());
        }
        return asked.toString();
    }

    @Override
    public String getUsage() {
        return name() + " [--times=<n>] <goal>\n"
             + "  Runs the goal as a full run, " + DEFAULT_TIMES + " times over by default, each\n"
             + "  pass improving on what the last one left. Every pass runs: none of them stops\n"
             + "  early because the model says the goal is met. Ctrl-C ends it.\n"
             + "  A provider that stops answering or rate limits is asked again until it\n"
             + "  answers; a rejected key stops the loop.\n"
             + "  --times=<n>, -n <n>  how many passes, 1 to " + MOST_TIMES + "\n"
             + "  Example: " + name() + " --times=20 \"raise the test coverage of the parser\"";
    }

    /** What a loop was asked to do, or why it cannot be. */
    static final class Options {

        /** What a loop with nothing to work at is told. */
        private static final String NO_GOAL = "What should the loop work at?";

        private String goal;
        private int    times = DEFAULT_TIMES;
        private String refusal;

        /**
         * Reads the arguments.
         *
         * @param args the command's arguments
         * @return what was asked for, carrying {@link #refusal()} when it cannot be honoured
         */
        static Options read(String[] args) {
            Options options = new Options();
            if (args == null || args.length == 0) {
                options.refusal = NO_GOAL;
                return options;
            }
            String[]     expanded = CommandOptions.expandInlineValues(args, java.util.Set.of("--times"));
            List<String> words    = new ArrayList<>();
            int          at       = 0;
            while (at < expanded.length && options.refusal == null) {
                at = options.take(expanded, at, words);
            }
            if (options.refusal != null) {
                return options;
            }
            options.goal = String.join(" ", words).strip();
            if (options.goal.isEmpty()) {
                options.refusal = NO_GOAL;
            }
            return options;
        }

        /** @return what the loop works at; {@code null} when there is a refusal */
        String goal() {
            return goal;
        }

        /** @return how many passes were asked for */
        int times() {
            return times;
        }

        /** @return why the loop cannot run as asked, or {@code null} when it can */
        String refusal() {
            return refusal;
        }

        /**
         * Reads the word at {@code at}: the count after {@code --times} or {@code -n}, or a word of
         * the goal.
         *
         * @return where the next word to read is
         */
        private int take(String[] expanded, int at, List<String> words) {
            String word = expanded[at];
            if (!"--times".equals(word) && !"-n".equals(word)) {
                words.add(word);
                return at + 1;
            }
            if (at + 1 < expanded.length) {
                refusal = countedFrom(expanded[at + 1]);
                return at + 2;
            }
            refusal = "--times needs a number after it.";
            return at + 1;
        }

        /**
         * Reads the count, and says why it cannot be read when it cannot.
         *
         * @param value what was written after the flag
         * @return the refusal, or {@code null} when the count was taken
         */
        private String countedFrom(String value) {
            int asked;
            try {
                asked = Integer.parseInt(value.trim());
            } catch (NumberFormatException notANumber) {
                return "'" + value + "' is not a number of passes.";
            }
            if (asked < 1) {
                return "A loop of " + asked + " passes would do nothing.";
            }
            if (asked > MOST_TIMES) {
                // Refused rather than clamped. A loop spends a model run per pass, and quietly
                // running 1000 of the 10000 somebody asked for is a bill they did not agree to.
                return asked + " passes is more than " + MOST_TIMES
                       + ", which is as many as one loop may ask for.";
            }
            times = asked;
            return null;
        }
    }
}
