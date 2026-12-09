package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.logging.SessionLogger;
import com.eonmux.cadetcoder.session.SessionStore;
import com.eonmux.cadetcoder.ui.Clipboard;
import com.eonmux.cadetcoder.ui.Glyphs;
import com.eonmux.cadetcoder.ui.InteractiveSurface;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import com.eonmux.cadetcoder.ui.OutputRouter;

import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.TuiRunner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Interactive shell rendered with the TamboUI immediate-mode TUI framework.
 *
 * <p>The shell drives a {@link TuiRunner}: every frame is rebuilt from the shell's state by
 * {@link ShellScreen} and input is handled by {@link ShellEvents}. Command output captured
 * from {@code System.out}/{@code System.err} (via {@link OutputRouter}) is appended to a thread-safe
 * {@link ShellTranscript} and surfaced on the next render tick.</p>
 *
 * <p>Output is organised as a <b>transcript of result segments</b> — one per command — and any
 * sub-header a command prints (an AI agent's {@code -- Step n of m --}, say) opens a nested section.
 * This drives two display modes:</p>
 * <ul>
 *   <li><b>Live mode</b> (default) — the whole transcript scrolls together and auto-follows the
 *       newest output, with a thin rule separating consecutive results.</li>
 *   <li><b>Focus mode</b> ({@code Tab}) — a single result (or sub-agent section)
 *       fills the console and scrolls in isolation; {@code Esc} returns to live mode.</li>
 * </ul>
 *
 * <p>The interface is composed of four regions plus a modal help overlay: a header bar
 * ({@code provider/model} + git branch), the console, a mode-aware status bar, and a prompt-aware
 * input line. Glyphs degrade to ASCII on non-Unicode terminals ({@link Glyphs}).</p>
 *
 * <h2>Where each part lives</h2>
 *
 * <p>This class puts the parts together. {@link ShellScreen} lays out the regions, each of which
 * draws itself; {@link ShellEvents} sends keys and pastes to {@link ShellKeyboard} and the mouse to
 * {@link ShellMouse}; the line being typed is {@link ShellLineEditor}'s, a selection is
 * {@link ShellSelection}'s and moving about the console is {@link ShellNavigation}'s; what Enter
 * does with a line is {@link ShellSubmission}'s, whether the shell is busy is
 * {@link ShellActivity}'s, and what the shell writes into the transcript is
 * {@link ShellScrollback}'s. What runs a line a person typed stays here: it is the one place a
 * command is dispatched on a person's behalf rather than a model's.</p>
 *
 * <p>Thread-safe where it has to be: a command thread prints into it, asks questions through it and
 * may stop it, while the render thread handles every event and draws every frame.</p>
 */
public final class InteractiveShell implements InteractiveSurface {

    private static final String APP_VERSION       = "v1.0";
    private static final int    MAX_SEGMENTS      = 500;
    private static final int    PER_SEGMENT_LINES = 4000;

    /** What the shell does with a line typed while it may or may not be busy. */
    enum Admission { RUN, QUEUE, REFUSE_STILL_STOPPING }

    private final CommandRegistry registry;
    /** The run's session, whose transcript the shell keeps and which is saved when it closes. */
    private final SessionStore    sessionStore;

    /**
     * Command names already announced by {@link #noteShadowedCommand(String)}, so the "commands start
     * with '/'" hint appears once per name rather than on every message.
     */
    private final Set<String> shadowHintsShown = new HashSet<>();

    private final Glyphs           glyphs     = Glyphs.system();
    private final ShellRepaint     repaint    = new ShellRepaint();
    private final ShellFlash       flash      = new ShellFlash(repaint);
    private final ShellTranscript  transcript = new ShellTranscript(MAX_SEGMENTS, PER_SEGMENT_LINES);
    private final ShellConsoleView console;

    /**
     * The shell's single input line, when a command needs an answer from the person at the terminal.
     *
     * <p>One object rather than loose fields: two threads asking at once overwrote one another and
     * stranded the loser. See {@link PromptHandshake}.</p>
     */
    private final PromptHandshake promptHandshake = new PromptHandshake();

    private volatile TuiRunner runner;

    /** What the shell asks of the terminal itself: mouse ownership, and the clipboard. */
    private final ShellTerminal terminal = new ShellTerminal(() -> {
        TuiRunner active = runner;
        return active == null ? null : active.backend();
    }, Clipboard.ofThisMachine());

    private final ShellSelection  selection;
    private final ShellNavigation navigation;
    private final ShellActivity   activity;

    /** The modal help panel: whether it is up, how far it is scrolled, and what it says. */
    private final ShellHelp help;

    private final ShellScrollback scrollback;

    /** The theme, the permission mode, the model and the base directory the shell works with. */
    private final ShellSettings   settings;
    private final ShellLineEditor editor;
    private final ShellScreen     screen;
    private final ShellSubmission submission;
    private final ShellEvents     events;

    /**
     * Builds the shell, seeds the console, and takes over the process's output.
     *
     * <p>Output routing is the last thing started, so a failure anywhere before it leaves the
     * console as it was; should anything fail once it has started, routing is stopped again before
     * the failure reaches the caller, so the error can be read.</p>
     *
     * @param registry the commands the shell runs, and names in its help and completion
     * @param settings the theme, the permission mode, the model, the base directory and the
     *                 background work the shell works with
     * @param session  the run's session, and the lines sent while a command runs
     */
    public InteractiveShell(CommandRegistry registry, ShellSettings settings,
                            ConversationSession session) {
        this.registry     = Objects.requireNonNull(registry, "registry");
        this.settings     = Objects.requireNonNull(settings, "settings");
        this.sessionStore = session.store();
        this.console      = new ShellConsoleView(new BackgroundPanes(settings.background().workers(),
                                                                     settings.background().jobs()));
        this.selection    = new ShellSelection(console, new ShellClipboard(terminal, flash, glyphs),
                                               repaint);
        this.navigation   = new ShellNavigation(console, selection, flash, repaint);
        this.activity     = new ShellActivity(glyphs, transcript, promptHandshake,
                new ShellActivity.Pending(settings.metrics(), session.queued(),
                                          settings.background().workers()));
        this.scrollback   = new ShellScrollback(transcript, sessionStore, glyphs, repaint);
        this.help         = new ShellHelp(glyphs, registry);
        this.editor       = new ShellLineEditor(new CommandHistory(historyFile(settings.baseDir())),
                                                this::commandNames, promptHandshake, repaint);
        this.submission   = submission(session.queued());
        this.screen       = new ShellScreen(
                new ShellScreen.Sources(transcript, console, selection, activity, editor, flash,
                                        promptHandshake),
                help, new ShellScreen.Look(glyphs, "CadetCoder " + APP_VERSION), settings);
        this.events       = events();
        seedTheConsole();
        takeOverTheOutput();
    }

    /** What Enter does with a line, once the parts it reads and writes are built. */
    private ShellSubmission submission(QueuedMessages queued) {
        return new ShellSubmission(
                new ShellSubmission.Wiring(editor, promptHandshake, activity, scrollback,
                                           navigation, this::commandNames, queued,
                                           settings.attachments()),
                this::executeCommand, this::afterRun);
    }

    /** Where keys, pastes and the mouse go, once every part they reach is built. */
    private ShellEvents events() {
        return new ShellEvents(new ShellEvents.Wiring(
                keyboard(), new ShellMouse(selection, navigation, promptHandshake), help, activity,
                flash, selection, console, submission, repaint));
    }

    /** Routes the process's output into the shell, putting the console back if that fails. */
    private void takeOverTheOutput() {
        boolean started = false;
        try {
            OutputRouter.getInstance().setShell(this);
            OutputRouter.getInstance().startRouting();
            SessionLogger.getInstance().logSessionEvent("InteractiveShell",
                                                        "TUI session initialized successfully");
            started = true;
        } finally {
            if (!started) {
                ShellExit.restoreConsole();
            }
        }
    }

    /**
     * Where the history of typed lines is kept: the configured logs directory, or the user's own
     * {@code .cadet} directory when that cannot be created.
     */
    private static Path historyFile(Path baseDir) {
        Path logsDir = baseDir.resolve("logs");
        try {
            if (!Files.exists(logsDir)) {
                Files.createDirectories(logsDir);
            }
            return logsDir.resolve("history.log");
        } catch (IOException unwritable) {
            return Paths.get(System.getProperty("user.home"), ".cadet").resolve("history.log");
        }
    }

    /**
     * The theme, the branch, the banner and -- on a resumed session -- what was on screen before,
     * and the way a save reads the scrollback back out.
     */
    private void seedTheConsole() {
        settings.themes().applyConfiguredShellTheme();
        screen.refreshBranch();
        scrollback.welcome(APP_VERSION, settings.safeguards());
        scrollback.replayRestored();
        scrollback.offerForSaving();
    }

    /** The command names a line is routed and completed against. */
    private Set<String> commandNames() {
        return registry.getCommands().keySet();
    }

    /**
     * Run the interactive shell event loop. Blocks until the user quits.
     *
     * <p>Every failure of the loop ends here, Exception and not narrower: this is the TUI event
     * loop's boundary, and whatever escaped it must end as a reported failure with the console
     * restored rather than as a stack trace over a terminal still in raw mode.</p>
     *
     * @return 0 on a clean exit, 1 on a fatal error
     */
    public int runShell() {
        try {
            TuiConfig config = TuiConfig.builder()
                    .rawMode(true).alternateScreen(true).hideCursor(false)
                    .mouseCapture(true).bracketedPaste(true)
                    .tickRate(Duration.ofMillis(100))
                    .build();
            try (TuiRunner r = TuiRunner.create(config)) {
                this.runner = r;
                r.run((event, running) -> events.handle(event), screen::render);
            } finally {
                this.runner = null;
            }
            return 0;
        } catch (Exception e) {
            DebugLogger.getInstance().error("InteractiveShell", "Interactive shell failed", e);
            // Restore the console before reporting, so the error is visible
            ShellExit.restoreConsole();
            OutputFormatter.printError("Interactive shell error: " + e.getMessage());
            return 1;
        } finally {
            ShellExit.shutDown(sessionStore);
        }
    }

    // ---------------------------------------------------------------------
    // Running what was typed
    // ---------------------------------------------------------------------

    /**
     * Decides whether a newly typed line may start now.
     *
     * <p>Busy is busy. An interrupt being REQUESTED is not the same as the command having stopped:
     * admitting a line then means starting the next run clears the interrupt and the shared
     * {@link com.eonmux.cadetcoder.util.InterruptSignal}, withdrawing the interrupt before the first
     * command can observe it, and two commands run at once over the same singleton {@code Command}
     * objects. A command that never polls for interruption keeps that window open as long as it
     * runs.</p>
     *
     * <p>A line typed while a command runs is queued, never started beside it. A line typed while
     * the command is stopping is refused: the stop drops the queue, and a line queued after that
     * would run once the stop completes, which nobody asked for.</p>
     *
     * <p>Static and pure so the decision is testable without standing up a TUI, as the key
     * classifications in {@link ShellKeys} are.</p>
     *
     * <p>An idle shell with lines still queued queues the new line behind them. The command thread
     * ends a moment before the shell's tick starts the next queued line, and a line run at once in
     * that moment would run before the lines sent ahead of it.</p>
     *
     * @param busy   whether a command thread is still running, and whether it has been asked to stop
     * @param queued how many lines wait their turn
     * @return what to do with the line
     */
    static Admission classifyNewCommand(ShellActivity.Busy busy, int queued) {
        if (!busy.processing()) {
            return queued > 0 ? Admission.QUEUE : Admission.RUN;
        }
        return busy.interruptRequested() ? Admission.REFUSE_STILL_STOPPING : Admission.QUEUE;
    }

    /** What keys and pastes do, and what they ask of the shell as a whole. */
    private ShellKeyboard keyboard() {
        return new ShellKeyboard(
                new ShellKeyboard.Wiring(help, console, editor, selection, navigation, submission,
                                         activity, scrollback, promptHandshake, flash, repaint,
                                         glyphs),
                new ShellKeyboard.Requests(this::requestInterrupt, this::requestQuit,
                                           this::clearConsole,
                                           settings.safeguards().modes()::cycle));
    }

    /** Called on the command thread once a run has ended: a command may have changed branches. */
    private void afterRun() {
        screen.refreshBranch();
        repaint.request();
    }

    /**
     * Runs one line of shell input.
     *
     * <p>Routing is delegated to {@link InputRouter} in {@link InputRouter.Mode#CONVERSATION}: a
     * leading {@code /} means "command", anything else is a message for the AI. This replaced a
     * {@code split("\\s+")} whose first token was dispatched whenever it happened to name a
     * registered command, which meant an ordinary sentence was executed as a tool call --
     * {@code write a test for Foo} created a file named {@code a}, {@code commit the changes} made a
     * real git commit -- while a sentence starting with any other word went to the model. The
     * tokenizer is now quote-aware too, so {@code /write notes.txt "hello world"} passes two
     * arguments rather than three.</p>
     *
     * <p>Both lines are handed over, because the slash that names a command has to be one the
     * person typed. A dropped file's marker stands for an absolute path, so putting it back at the
     * start of a line writes a slash nobody typed, and a question about a dropped screenshot was
     * dispatched as a command named after the file.</p>
     *
     * <p>The segment this command's outcome belongs to is the one that was open when it started.
     * Read back at the end instead, it was whatever the command had left there: /session load opens
     * a fresh region of its own, so the load's result was stamped on that region and the command's
     * own segment stayed marked as still running for the rest of the session.</p>
     *
     * @param typed the line as the person typed it, markers and all
     * @param input the same line with each paste marker put back to what it stands for
     */
    private void executeCommand(String typed, String input) {
        ShellTranscript.Segment mine   = activity.segment();
        ShellTranscript.Status  status = ShellTranscript.Status.OK;
        try {
            InputRouter.Routed routed = InputRouter.route(
                    typed, input, commandNames(), InputRouter.Mode.CONVERSATION);
            if (!routed.isEmpty()) {
                status = dispatch(routed);
            }
        } catch (RuntimeException e) {
            status = ShellTranscript.Status.ERROR;
            DebugLogger.getInstance().error("InteractiveShell", "A typed line failed", e);
            scrollback.line(glyphs.errorMarker() + " Error executing command: " + e.getMessage());
        } finally {
            if (mine != null) {
                mine.setStatus(status);
            }
        }
    }

    /**
     * Runs a routed line: the command it names, or the AI with the whole line.
     *
     * <p>Both failure notices carry the error marker. Without one they classified as NORMAL and
     * rendered as ordinary body text -- the one line saying the command had failed looked exactly
     * like the command's own output.</p>
     *
     * @param routed the line, routed
     * @return how the run went
     */
    private ShellTranscript.Status dispatch(InputRouter.Routed routed) {
        String commandName;
        int    result;
        if (routed.isCommand()) {
            commandName = routed.getName();
            // Explicit "/name": never forward an unregistered name to the model.
            result = registry.executeRegistered(commandName, routed.getArgs());
        } else {
            noteShadowedCommand(routed.getShadowedCommand());
            commandName = "chat";
            // The whole line is ONE argument so the request reaches the model intact; ChatCommand
            // joins its arguments with spaces, which would otherwise collapse the user's spacing.
            result = registry.executeRegistered(commandName, new String[] {routed.getText()});
        }
        // A theme change takes effect on the next render, which reads the current theme each frame.
        if ("theme".equals(commandName) && result == 0) {
            repaint.request();
        }
        if (result == 0) {
            return ShellTranscript.Status.OK;
        }
        scrollback.line(glyphs.errorMarker() + " Command [" + commandName
                        + "] failed with exit code " + result);
        return ShellTranscript.Status.ERROR;
    }

    /**
     * Tells the user, at most once per command name per session, that the sentence they just typed
     * begins with a word that is also a command.
     *
     * <p>The message is deliberately not a prompt: the line is still sent to the AI, because that is
     * what the user asked for by omitting the slash. Repeating the notice on every message would be
     * noise, so each name is announced once.</p>
     *
     * @param shadowedCommand the command name the message's first word matches, or {@code null}
     */
    private void noteShadowedCommand(String shadowedCommand) {
        if (shadowedCommand == null || !shadowHintsShown.add(shadowedCommand)) {
            return;
        }
        scrollback.notice("Sent to the AI. Commands start with '/' " + glyphs.dash() + " use '/"
                          + shadowedCommand + "' to run the " + shadowedCommand
                          + " command instead.");
    }

    /**
     * Request interruption of the currently running command.
     */
    public void requestInterrupt() {
        if (submission.requestInterrupt()) {
            repaint.request();
        }
    }

    /**
     * Whether an interrupt has been requested for the running command.
     */
    public boolean isInterruptRequested() {
        return activity.isInterruptRequested();
    }

    /**
     * Request that the shell exit its event loop. Thread-safe.
     */
    @Override
    public void requestQuit() {
        // Release any command thread blocked on a prompt before stopping the loop.
        promptHandshake.cancel();
        TuiRunner r = runner;
        if (r != null) {
            r.quit();
        }
    }

    // ---------------------------------------------------------------------
    // Output transcript
    // ---------------------------------------------------------------------

    /**
     * Append text directly to the output transcript (called by {@link OutputRouter} from a
     * background command thread). The text is ANSI-stripped, split into lines, routed to the active
     * result segment (capped to {@value #PER_SEGMENT_LINES} lines each), and a redraw is requested.
     */
    @Override
    public void appendOutputDirect(String text) {
        if (text == null) {
            return;
        }
        scrollback.append(text);
    }

    /**
     * Clears the console, for {@code /clear} and Ctrl+L.
     *
     * <p>Only the view: the regions are kept for the scrollback saved with the session, and the
     * session log is never touched by the console at all. See {@link ShellTranscript#clearView()}.</p>
     */
    @Override
    public void clearConsole() {
        scrollback.clearView();
        resetConsoleView();
    }

    private void resetConsoleView() {
        activity.setSegment(null);
        console.reset();
        selection.forget();
        repaint.request();
    }

    // ---------------------------------------------------------------------
    // Questions on the input line
    // ---------------------------------------------------------------------

    /** Whether the event loop is running, and so whether a question can be put on the input line. */
    private boolean uiRunning() {
        TuiRunner current = runner;
        return current != null && current.isRunning();
    }

    @Override
    public String getUserInput(String prompt) {
        if (!uiRunning()) {
            // Fallback to console input if the TUI is not active. Printed as all output is, so
            // that, while output is routed into the transcript, the question goes with it.
            OutputFormatter.print(prompt);
            return System.console() != null ? System.console().readLine() : "";
        }
        return promptHandshake.ask(prompt, this::uiRunning, repaint::request);
    }

    /**
     * Reads a secret on the shell's input line, which draws each typed character as one mark.
     *
     * <p>The shell reads every key press while it runs, so a read from the terminal beside it gets
     * nothing. The answer is not echoed to the console, the history or the session log.</p>
     *
     * @param prompt what to ask
     * @return the answer, or {@code ""} when the prompt was cancelled or the shell is not running
     */
    @Override
    public String getSecretInput(String prompt) {
        if (!uiRunning()) {
            return "";
        }
        return promptHandshake.askForSecret(prompt, this::uiRunning, repaint::request);
    }

    /**
     * Prompts for a yes/no confirmation on the shell's input line and returns whether the
     * response begins with "y".
     */
    @Override
    public boolean getConfirmation(String message) {
        String response = getUserInput(message + " (y/n): ");
        return response != null && response.trim().toLowerCase().startsWith("y");
    }

    /**
     * Rebuilds the console for a session that has just been switched.
     *
     * <p>A session is the conversation, the todo list AND what is on screen, so changing which one
     * is open has to move all three. Left out, {@code /session new} would open an empty session
     * behind the previous one's scrollback — and the next save would then write that scrollback
     * into the new session, quietly undoing the separation the command exists to make.</p>
     */
    @Override
    public void reloadSession() {
        scrollback.clearAll();
        resetConsoleView();
        scrollback.welcome(APP_VERSION, settings.safeguards());
        scrollback.replayRestored();
        activity.setSegment(scrollback.openSessionNotes());
        repaint.request();
    }
}
