package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.session.ResumePoint;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * How an interrupted run's resume point reads to the person deciding whether to carry it on.
 *
 * <p>Stateless and thread-safe. A point may lack its kind, or the part its kind needs, when the
 * session file was edited by hand; it can then still be described, shown and discarded.</p>
 */
final class ResumePointReport {

    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);

    /** How much of a request or goal a heading shows before it is cut. */
    private static final int FIRST_LINE_WIDTH = 80;

    private ResumePointReport() {
    }

    /**
     * Says what would be resumed, without starting it.
     *
     * @param point where the run stopped
     * @param clock the zone the interruption's time is written in
     */
    static void show(ResumePoint point, Clock clock) {
        OutputFormatter.printHeader("The interrupted " + about(point));
        OutputFormatter.printInfo("Interrupted " + when(point, clock) + ", in " + point.project() + ".");
        showRecord(point);
        for (ResumePoint.Worker worker : point.workers()) {
            OutputFormatter.printInfo(String.format("  %-10s %-10s %s",
                    worker.finished() ? worker.status().toLowerCase(Locale.ROOT) : "unfinished",
                    "Worker " + worker.index(), worker.task()));
        }
        for (ResumePoint.Job job : point.jobs()) {
            OutputFormatter.printInfo("  job " + job.id() + "  " + job.command());
        }
        for (ResumePoint.Timer timer : point.timers()) {
            OutputFormatter.printInfo("  timer  " + timer.instruction());
        }
        OutputFormatter.printInfo(CommandUsage.render("resume") + " carries it on; "
                                  + CommandUsage.render("resume discard") + " forgets it.");
    }

    /** Prints what the chat, agent or loop the point belongs to had recorded. */
    private static void showRecord(ResumePoint point) {
        if (point.chat() != null) {
            OutputFormatter.printInfo("Request: " + point.chat().request());
            OutputFormatter.printInfo("Its record holds " + point.chat().transcript().size()
                                      + " entries.");
        }
        if (point.agent() != null && point.agent().record() != null) {
            OutputFormatter.printInfo("Its record: " + point.agent().record());
        }
        if (point.loop() != null && point.loop().interruptedPass() != null) {
            OutputFormatter.printInfo("Pass " + point.loop().pass() + " was interrupted part-way: "
                                      + point.loop().interruptedPass().transcript().size()
                                      + " entries of its record are kept.");
        }
    }

    /**
     * @param point where the run stopped
     * @return the run, as a few words for a heading
     */
    static String about(ResumePoint point) {
        if (point.kind() == null) {
            return "run";
        }
        if (lacksThePartItsKindNeeds(point)) {
            return point.kind() + " run";
        }
        return switch (point.kind()) {
            case ResumePoint.CHAT -> "chat: " + firstLine(point.chat().request());
            case ResumePoint.AGENT -> "agent: " + firstLine(
                    AgentOptions.parse(point.arguments().toArray(new String[0])).taskDescription());
            case ResumePoint.LOOP, ResumePoint.LOOPFRESH -> point.kind() + " at pass "
                    + point.loop().pass() + " of " + point.loop().times() + ": " + firstLine(
                    LoopCommand.Options.read(point.arguments().toArray(new String[0])).goal());
            case ResumePoint.WORKERS -> "workers run: "
                    + point.workers().stream().filter(ResumePoint.Worker::finished).count()
                    + " of " + point.workers().size() + " finished";
            default -> point.kind() + " run";
        };
    }

    /** Whether a chat point has no chat, or a loop point no loop. */
    private static boolean lacksThePartItsKindNeeds(ResumePoint point) {
        boolean loop = ResumePoint.LOOP.equals(point.kind()) || ResumePoint.LOOPFRESH.equals(point.kind());
        return point.chat() == null && ResumePoint.CHAT.equals(point.kind())
               || point.loop() == null && loop;
    }

    /**
     * @param point where the run stopped
     * @param clock the zone it is written in
     * @return when it was interrupted
     */
    static String when(ResumePoint point, Clock clock) {
        return WHEN.format(Instant.ofEpochMilli(point.interruptedAt()).atZone(clock.getZone()));
    }

    /** @return the first line of the text, cut to fit a heading */
    static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        String first = text.strip().lines().findFirst().orElse("");
        return first.length() > FIRST_LINE_WIDTH ? first.substring(0, FIRST_LINE_WIDTH) + "..." : first;
    }
}
