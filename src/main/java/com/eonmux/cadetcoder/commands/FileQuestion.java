package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.CommandApproval;
import com.eonmux.cadetcoder.logging.ObservabilityLogger;
import com.eonmux.cadetcoder.security.FileGrants;
import com.eonmux.cadetcoder.security.ReadOnlyGuard;
import com.eonmux.cadetcoder.security.SecurityValidator;
import com.eonmux.cadetcoder.security.WritePathPolicy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * What the person is asked when a command a model proposed names a file the file rules refuse.
 *
 * <h2>Why the person is asked</h2>
 *
 * <p>The file rules hold back what a model should not open on its own: a credential file, a system
 * location, a file outside the project. The person at the terminal may still want it opened, and a
 * refusal they were never shown stopped work they would have allowed. So the person is asked, with
 * the rule that holds each file, and a yes is carried to the command through {@link FileGrants}.
 * The model is not asked, under any permission mode, because it proposed the command.</p>
 *
 * <p>A file is refused without a question only when nobody can be asked, or when a yes would change
 * nothing: sandbox mode refuses it too, the session is in read-only mode and the command writes,
 * or the command reads a file that does not exist.</p>
 *
 * <h2>Before the action, and during it</h2>
 *
 * <p>{@link #put} asks about the paths an action names, before it runs. A command that finds its
 * files itself, such as {@code edit}, which learns them from the model's blocks, or {@code diff}
 * on its second file, asks through {@link #allowsDuring} when it reaches one. Both grant into the
 * scope of the action, so the yes ends with it.</p>
 *
 * <h2>Why both agent paths come here</h2>
 *
 * <p>The chat loop runs an action through {@link ActionRun}, and the {@code agent} harness runs a
 * command through its own environment. Each had to decide the same thing before dispatching, and a
 * question asked on one path only is a refusal on the other.</p>
 */
public final class FileQuestion {

    private static final ObservabilityLogger LOG = ObservabilityLogger.forCommand(FileQuestion.class);

    /** The commands that change the files they name, which read-only mode refuses whatever is asked. */
    private static final Set<String> WRITES =
            Set.of("write", "edit", "multiedit", "notebookedit", "refactor", "patch");

    /** The one command that creates the file it names, so the file need not exist beforehand. */
    private static final String CREATES = "write";

    /**
     * What came of the question.
     *
     * @param refusal why the command may not run, or {@code null} when it may
     * @param declined whether the refusal is the person's answer, rather than the rules'
     * @param allowed the files the person allowed although the rules refuse them
     */
    public record Answer(String refusal, boolean declined, List<String> allowed) {

        static final Answer NOTHING_HELD = new Answer(null, false, List.of());

        /** @return whether the command may not run */
        public boolean refused() {
            return refusal != null;
        }

        /**
         * Runs the command in a grant scope that holds the files the person allowed.
         *
         * <p>The scope is opened even when nothing was allowed yet, so a question the command
         * asks while it runs has a scope to grant into.</p>
         *
         * @param work the command
         * @param <T>  what it returns
         * @return what {@code work} returned
         */
        public <T> T running(Supplier<T> work) {
            return FileGrants.allowing(allowed, work);
        }
    }

    private FileQuestion() {
    }

    /**
     * Checks the files a command names, and asks the person about the ones the rules refuse.
     *
     * @param command   the command's name, as dispatched
     * @param arguments its arguments
     * @param log       where a command with no path mapping is reported; may be {@code null}
     * @return whether it may run, and with which files allowed
     */
    public static Answer put(String command, String[] arguments, LoggingCommandSupport log) {
        List<String> filePaths = pathArgumentsOf(command, arguments, log);
        if (filePaths.isEmpty()) {
            return Answer.NOTHING_HELD;
        }
        String              first  = filePaths.get(0);
        boolean             asking = CommandApproval.aPersonCanBeAsked() && !readOnlyRefuses(command);
        Map<String, String> held   = new LinkedHashMap<>();
        for (String filePath : filePaths) {
            String whyRefused = whyPathIsRefused(command, filePath);
            if (whyRefused == null) {
                continue;
            }
            if (asking && aYesWouldAllow(command, filePath) && existsIfItMust(command, filePath)) {
                held.put(filePath, whyHeld(command, filePath));
            } else if (filePath.equals(first)) {
                // A later file of a multiread that cannot be allowed is reported by multiread
                // itself, which reads the others.
                return new Answer("Error: " + first + " was not opened, because " + whyRefused + ".",
                                  false, List.of());
            }
        }
        if (held.isEmpty()) {
            return Answer.NOTHING_HELD;
        }
        if (!thePersonAllows(command, held)) {
            return new Answer("Error: " + String.join(", ", held.keySet()) + " was not opened, "
                              + "because the user declined to allow it. The file rules refuse it: "
                              + held.values().iterator().next() + ".", true, List.of());
        }
        return new Answer(null, false, List.copyOf(held.keySet()));
    }

    /**
     * Why a command may not open a path, or {@code null} when it may.
     *
     * <p>{@code read} and {@code multiread} show a dotenv file with its values hidden, so they
     * are asked the read rule. Every other command is asked the file rule, which refuses it.</p>
     *
     * @param command  the command
     * @param filePath its path argument
     * @return the reason, or {@code null}
     */
    static String whyPathIsRefused(String command, String filePath) {
        SecurityValidator validator = new SecurityValidator();
        if ("read".equals(command) || "multiread".equals(command)) {
            return validator.whyReadIsRefused(filePath);
        }
        String why = validator.whyFileIsRefused(filePath);
        if (why != null || !WRITES.contains(command)) {
            return why;
        }
        Path                     file     = FileGrants.resolve(filePath);
        WritePathPolicy.Decision decision = WritePathPolicy.decide(file);
        return decision.isAllowed() ? null : WritePathPolicy.reasonFor(decision, file);
    }

    /**
     * Whether a command may write a file, with the person asked when the write rules refuse it.
     *
     * <p>Every command that writes a file asks this in place of {@link WritePathPolicy#decide}, so
     * a file it finds while it runs, such as one named in {@code edit}'s blocks, is put to the
     * person as a file named in the action is.</p>
     *
     * @param command the command, as the person sees it named; {@code null} asks nobody, for a run
     *                that only reports what it would do
     * @param file    the file about to be written
     * @return the decision, after the person's answer
     */
    public static WritePathPolicy.Decision decideWrite(String command, Path file) {
        WritePathPolicy.Decision decision = WritePathPolicy.decide(file);
        if (decision.isAllowed() || decision == WritePathPolicy.Decision.MALFORMED
            || command == null) {
            return decision;
        }
        boolean allowed = allowsDuring(command, file, whyWriteIsHeld(file), true,
                                       () -> WritePathPolicy.decide(file).isAllowed());
        return allowed ? WritePathPolicy.decide(file) : decision;
    }

    /** The rule that holds a path, in the person's words, for the command about to open it. */
    private static String whyHeld(String command, String filePath) {
        return WRITES.contains(command) ? whyWriteIsHeld(FileGrants.resolve(filePath))
                                        : new SecurityValidator().whyFileIsHeld(filePath);
    }

    /** The rule that holds a write, in the person's words. */
    private static String whyWriteIsHeld(Path file) {
        String held = file == null ? null : new SecurityValidator().whyFileIsHeld(file.toString());
        return held != null ? held
                            : "it is outside the working directory, and CadetCoder keeps writes inside it";
    }

    /**
     * The paths a command names: every file a {@code multiread} will read, with its globs expanded;
     * the directory a {@code grep} searches; otherwise the one its {@link PathArgument} entry
     * points at.
     */
    static List<String> pathArgumentsOf(String command, String[] arguments,
                                        LoggingCommandSupport log) {
        if (arguments == null || arguments.length == 0) {
            return List.of();
        }
        if ("multiread".equals(command)) {
            return MultiReadCommand.filesNamed(arguments);
        }
        if ("grep".equals(command)) {
            String root = GrepCommand.searchRoot(arguments);
            return root == null ? List.of() : List.of(root);
        }
        int index = PathArgument.indexFor(command, log);
        if (index < 0 || arguments.length <= index || arguments[index] == null) {
            return List.of();
        }
        return List.of(arguments[index]);
    }

    /**
     * Asks the person about a file a running command found refused, and grants it on a yes.
     *
     * <p>For a command that finds its files while it runs. The person is asked only inside a
     * model's action, whose scope ends the grant, and only when one can be asked and a yes would
     * let the command open the file.</p>
     *
     * @param command           the command, as the person sees it named
     * @param file              the file the rules refuse
     * @param why               the rule that refuses it, in the person's words
     * @param writes            whether the command is about to change the file
     * @param allowedOnceGranted whether the command's own check passes with the file granted
     * @return whether the person allowed it; the command then checks the file again
     */
    public static boolean allowsDuring(String command, Path file, String why, boolean writes,
                                       BooleanSupplier allowedOnceGranted) {
        if (file == null || !FileGrants.isOpen() || !CommandApproval.aPersonCanBeAsked()
            || (writes && ReadOnlyGuard.isEnabled())) {
            return false;
        }
        String path = file.toString();
        if (!FileGrants.allowing(path, allowedOnceGranted::getAsBoolean)) {
            return false;
        }
        if (!thePersonAllows(command, Map.of(path, why))) {
            return false;
        }
        return FileGrants.grant(path);
    }

    /** Whether the person's yes would let the command open the path; sandbox mode can still refuse. */
    private static boolean aYesWouldAllow(String command, String filePath) {
        return FileGrants.allowing(filePath, () -> whyPathIsRefused(command, filePath) == null);
    }

    /** Whether read-only mode refuses the command whatever the person says. */
    private static boolean readOnlyRefuses(String command) {
        return WRITES.contains(command) && ReadOnlyGuard.isEnabled();
    }

    /**
     * Whether the path exists, or the command creates it.
     *
     * <p>A yes to a file that is not there opens nothing. Such a file is refused with the rule, as
     * it was before the person could be asked, so the refusal does not tell the model whether a
     * file outside the project exists.</p>
     */
    private static boolean existsIfItMust(String command, String filePath) {
        if (CREATES.equals(command)) {
            return true;
        }
        Path path = FileGrants.resolve(filePath);
        return path != null && Files.exists(path);
    }

    /**
     * Asks the person whether the command may open the paths the file rules refuse.
     *
     * @param command the command
     * @param held    each refused path, with the rule that refuses it
     * @return whether the person said yes
     */
    private static boolean thePersonAllows(String command, Map<String, String> held) {
        String warning;
        String subject;
        if (held.size() == 1) {
            Map.Entry<String, String> one = held.entrySet().iterator().next();
            warning = "Only you can allow this: " + one.getValue() + ".";
            subject = command + " " + one.getKey();
        } else {
            warning = "Only you can allow this: the file rules refuse " + held.size()
                      + " of the files it names.";
            StringBuilder lines = new StringBuilder(command);
            held.forEach((path, why) -> lines.append("\n  ").append(path).append(": ").append(why));
            subject = lines.toString();
        }
        LOG.userInteraction("CONFIRMATION_REQUIRED",
                "Only the person may allow " + command + " to open: " + held.keySet());
        boolean yes = CommandApproval.askThePerson(warning, subject,
                                                   held.size() == 1 ? "Open it?" : "Open them?");
        LOG.userInteraction(yes ? "CONFIRMATION_GRANTED" : "CONFIRMATION_DENIED",
                (yes ? "The person allowed " : "The person declined ") + command + " to open: "
                + held.keySet());
        return yes;
    }
}
