package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.timers.AgentTimer;
import com.eonmux.cadetcoder.timers.TimerInterval;
import com.eonmux.cadetcoder.timers.TimerRegistry;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.util.Ticker;

import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;

/**
 * A standing reminder the model leaves itself, delivered on every prompt it comes due for.
 *
 * <h2>What this is for</h2>
 *
 * <p>Some work is long and mostly not the agent's to do: a build running under workers, a test suite,
 * anything started and then waited on. The agent has no clock of its own -- it sees a prompt, answers
 * it, and is gone until the next one -- so "check back on this in two minutes" is a thing it can
 * intend and cannot arrange. A timer is that arrangement: the instruction is kept here, and every
 * loop in this tool appends the ones that have come due to the prompt it is about to send, with the
 * count and the time attached.</p>
 *
 * <h2>Why waiting is a command and not a sleep</h2>
 *
 * <p>An agent with nothing to do until its next check-in would otherwise burn the interval in model
 * calls, asking what to do next and being told to wait -- which is the most expensive way to pass two
 * minutes ever devised. {@code timer wait} spends it in one command instead, and returns as soon as
 * something is actually owed.</p>
 *
 * <p>Thread-safety: the interruption context is written by the registry's thread and read by the
 * command's, so it is volatile; the command holds no other state between calls, and the session's
 * timers it works on are thread-safe.</p>
 */
@picocli.CommandLine.Command (name = "timer",
        description = "Set a repeating check-in that fires into a later step")
public final class TimerCommand implements CommandRegistry.InterruptibleCommand {

    /** Flags that take a value, so {@code --every=2m} means the same as {@code --every 2m}. */
    private static final Set<String> VALUE_FLAGS = Set.of("--every", "-e", "--limit", "-l");

    /** How long one blocking wait may last, however far off the next firing is. */
    private static final long MAX_WAIT_SECONDS = 600;

    /** How often a wait looks up from sleeping, so an interrupt is noticed promptly. */
    private static final long WAIT_TICK_MILLIS = 200;

    private volatile CommandRegistry.InterruptionContext interruptionContext;

    /** The session's timers, which this sets, lists, cancels and waits on. */
    private final TimerRegistry timers;

    /** What says how long until a timer is due, on the time the timers come due by. */
    private final Clock clock;

    /** What says when a wait has lasted long enough. */
    private final Ticker ticker;

    /**
     * @param timers the session's timers, which this sets, lists, cancels and waits on
     * @param clock  what says how long until a timer is due, on the time the timers come due by
     * @param ticker what says when a wait has lasted long enough
     */
    public TimerCommand(TimerRegistry timers, Clock clock, Ticker ticker) {
        this.timers = Objects.requireNonNull(timers, "timers");
        this.clock  = Objects.requireNonNull(clock, "clock");
        this.ticker = Objects.requireNonNull(ticker, "ticker");
    }

    @Override
    public void setInterruptionContext(CommandRegistry.InterruptionContext context) {
        this.interruptionContext = context;
    }

    /** @return whether whoever started this has asked for it to stop */
    private boolean interrupted() {
        return (interruptionContext != null && interruptionContext.isInterrupted())
               || Thread.currentThread().isInterrupted();
    }

    @Override
    public int execute(String[] args) {
        if (args == null || args.length == 0) {
            return list();
        }
        String[]   expanded   = CommandOptions.expandInlineValues(args, VALUE_FLAGS);
        String[]   rest       = Arrays.copyOfRange(expanded, 1, expanded.length);
        Subcommand subcommand = Subcommand.named(expanded[0]);
        if (subcommand == null) {
            OutputFormatter.printError("Unknown timer subcommand: " + expanded[0]);
            OutputFormatter.printInfo(getUsage());
            return 1;
        }
        switch (subcommand) {
            case CREATE:
                return create(rest);
            case CANCEL:
                return cancel(rest);
            case WAIT:
                return waitForOne(rest);
            default:
                return list();
        }
    }

    /** What a {@code timer} invocation can be asked to do, by each word it answers to. */
    private enum Subcommand {
        CREATE("create", "add", "set"),
        LIST("list", "status"),
        CANCEL("cancel", "stop", "remove"),
        WAIT("wait");

        private final Set<String> words;

        Subcommand(String... words) {
            this.words = Set.of(words);
        }

        /** The subcommand a word names, case aside, or {@code null} when it names none. */
        static Subcommand named(String word) {
            String asked = word.toLowerCase();
            for (Subcommand subcommand : values()) {
                if (subcommand.words.contains(asked)) {
                    return subcommand;
                }
            }
            return null;
        }
    }

    /**
     * Sets a timer.
     *
     * @param args everything after {@code create}; see {@link TimerRequest}
     * @return the exit code
     */
    private int create(String[] args) {
        TimerRequest asked = TimerRequest.read(args);
        if (asked.error() != null) {
            OutputFormatter.printError(asked.error());
            return 1;
        }
        if (asked.every() == null) {
            OutputFormatter.printError("A timer needs an interval: --every 2m");
            OutputFormatter.printInfo(getUsage());
            return 1;
        }
        if (asked.instruction().isEmpty()) {
            OutputFormatter.printError("A timer needs to say what it is reminding you to do.");
            OutputFormatter.printInfo(getUsage());
            return 1;
        }
        return set(asked);
    }

    /**
     * Registers the timer a readable request asked for.
     *
     * @param asked a request with an interval and an instruction
     * @return the exit code
     */
    private int set(TimerRequest asked) {
        int limit = asked.limit();
        try {
            AgentTimer timer = timers.create(asked.instructionText(), asked.every(), limit);
            OutputFormatter.printSuccess("Timer " + timer.id() + " set, firing every "
                                         + TimerInterval.render(timer.interval())
                                         + (limit == AgentTimer.UNLIMITED
                                            ? "" : " at most " + limit + " times")
                                         + ": " + timer.instruction());
            OutputFormatter.printInfo("It will be reported in a later step. `timer cancel "
                                      + timer.id() + "` stops it.");
            return 0;
        } catch (IllegalArgumentException | IllegalStateException e) {
            OutputFormatter.printError(e.getMessage());
            return 1;
        }
    }

    /** Shows what is set and when each one is next owed. */
    private int list() {
        List<AgentTimer> running = timers.active();
        if (running.isEmpty()) {
            OutputFormatter.printInfo("No timers are set. `timer create --every 2m <what to check>`"
                                      + " sets one.");
            return 0;
        }
        OutputFormatter.printSubheader("Timers");
        Instant now = clock.instant();
        for (AgentTimer timer : running) {
            OutputFormatter.printInfo(String.format("  %-4s every %-7s next in %-7s fired %d, %s left: %s",
                                                    timer.id(),
                                                    TimerInterval.render(timer.interval()),
                                                    untilDue(timer, now),
                                                    timer.fireCount(),
                                                    timer.remaining(),
                                                    timer.instruction()));
        }
        return 0;
    }

    /** How long until {@code timer} is next owed, or {@code now} when it already is. */
    private static String untilDue(AgentTimer timer, Instant now) {
        Duration left = Duration.between(now, timer.dueAt());
        return left.isNegative() || left.isZero() ? "now" : TimerInterval.render(left);
    }

    /**
     * Stops one timer, or all of them.
     *
     * @param args the id, or {@code all}
     * @return the exit code
     */
    private int cancel(String[] args) {
        if (args.length == 0) {
            OutputFormatter.printError("Which timer? `timer cancel <id>`, or `timer cancel all`.");
            return 1;
        }
        if ("all".equalsIgnoreCase(args[0].trim())) {
            int stopped = timers.cancelAll();
            OutputFormatter.printSuccess(stopped == 0
                    ? "There were no timers to cancel."
                    : "Cancelled " + stopped + (stopped == 1 ? " timer." : " timers."));
            return 0;
        }
        if (timers.cancel(args[0])) {
            OutputFormatter.printSuccess("Timer " + args[0].trim() + " cancelled.");
            return 0;
        }
        OutputFormatter.printError("No timer called " + args[0].trim()
                                   + ". `timer list` shows what is set.");
        return 1;
    }

    /**
     * Waits until something is owed.
     *
     * <p>Bounded twice over: by whatever the caller asked for, and by {@link #MAX_WAIT_SECONDS},
     * because a command that blocks for an hour is indistinguishable at the terminal from one that
     * has hung. The firing itself is NOT consumed here -- it is reported where every other firing is,
     * in the next prompt -- so waiting and being told are one thing that happens in order rather than
     * two that can disagree.</p>
     *
     * @param args how many seconds at most, if the caller said
     * @return the exit code
     */
    private int waitForOne(String[] args) {
        if (timers.active().isEmpty()) {
            OutputFormatter.printInfo("No timers are set, so there is nothing to wait for.");
            return 0;
        }
        OptionalLong capSeconds = capSeconds(args);
        if (capSeconds.isEmpty()) {
            return 1;
        }
        return waitUntilDue(capSeconds.getAsLong());
    }

    /**
     * How long a wait may last.
     *
     * @param args how many seconds at most, if the caller said
     * @return the bound in seconds, or empty when the caller's could not be read (an error has been
     *         printed)
     */
    private static OptionalLong capSeconds(String[] args) {
        if (args.length == 0) {
            return OptionalLong.of(MAX_WAIT_SECONDS);
        }
        try {
            return OptionalLong.of(Math.min(MAX_WAIT_SECONDS, Math.max(0, Long.parseLong(args[0].trim()))));
        } catch (NumberFormatException e) {
            OutputFormatter.printError("Not a number of seconds: " + args[0]);
            return OptionalLong.empty();
        }
    }

    /**
     * Blocks until a timer is due, the wait is taken back, or {@code capSeconds} have passed.
     *
     * @param capSeconds how long to wait at most
     * @return the exit code
     */
    private int waitUntilDue(long capSeconds) {
        long     started = ticker.nanos();
        Duration cap     = Duration.ofSeconds(capSeconds);
        while (ticker.since(started).compareTo(cap) < 0) {
            if (interrupted()) {
                OutputFormatter.printWarning("Stopped waiting.");
                return 0;
            }
            if (timers.nextDueAt().map(due -> !clock.instant().isBefore(due)).orElse(true)) {
                OutputFormatter.printInfo("A timer has come due; it is reported with the next step.");
                return 0;
            }
            try {
                Thread.sleep(WAIT_TICK_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                OutputFormatter.printWarning("Stopped waiting.");
                return 0;
            }
        }
        OutputFormatter.printInfo("Waited " + capSeconds + "s; the next timer is still not due.");
        return 0;
    }

    @Override
    public String getUsage() {
        return "timer create --every <interval> <what to check> [--limit <n>]\n"
             + "timer list                       what is set, and when each is next due\n"
             + "timer cancel <id>|all            stop one, or all of them\n"
             + "timer wait [<seconds>]           block until the next one is due\n"
             + "Intervals are written 30s, 5m, 2h or 1h30m.";
    }
}
