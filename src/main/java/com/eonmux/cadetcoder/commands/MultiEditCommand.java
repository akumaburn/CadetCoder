package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.PromptSettings;
import com.eonmux.cadetcoder.ai.StandInAnswer;
import com.eonmux.cadetcoder.ui.OutputFormatter;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;

/**
 * Applies several edits to one file, all or nothing.
 *
 * <p>The steps that settle the file are {@link MultiEditFileChoice}'s, the ones that read the
 * request and try its edits are {@link MultiEditDrafting}'s, and the ones that approve and write
 * them are {@link MultiEditApproval}'s; this class reads the arguments and routes each step.</p>
 *
 * <p>Not thread-safe: the registry holds one instance, and each run is driven on one thread by
 * {@link IterativeExecutor}.</p>
 */
@Command (name = "multiedit", description = "Apply several edits to one file, all or nothing")
public final class MultiEditCommand extends LoggingCommandSupport implements IterativeCommand, Callable<Integer> {

    @Parameters (index = "0", description = "The file to edit")
    private String filePath;

    @Parameters (index = "1..*", description = "The edit request text or edit operations")
    private String[] editRequestParts;

    @Option (names = {"-r", "--replace-all"}, description = "Replace all occurrences for each edit")
    private boolean replaceAll;

    /** The conversation the dialogue holds, and the rules the file is put to. */
    private final TaskSettings            settings;
    /** The model and context settings the prompt asking for edits is built with. */
    private final PromptSettings          prompts;
    /** Commits the tree once applied edits are written, when auto-commit is on. */
    private final AutoCommit              autoCommit;
    /** Answers whether to apply the edits in the person's place, when the mode says to. */
    private final StandInAnswer           standIn;

    private final MultiEditFileChoice fileChoice = new MultiEditFileChoice(this);

    private final MultiEditDrafting drafting;

    private final MultiEditApproval approval;

    /**
     * @param settings   the conversation the dialogue holds, and the rules the file is put to
     * @param prompts    the model and context settings the prompt asking for edits is built with
     * @param autoCommit commits the tree once the change is written, when auto-commit is on
     * @param reads      the files the session has seen, which the file edited must be among and
     *                   joins once written
     */
    public MultiEditCommand(TaskSettings settings, PromptSettings prompts,
                            AutoCommit autoCommit, ReadBeforeEdit reads) {
        this.settings   = Objects.requireNonNull(settings, "settings");
        this.prompts    = Objects.requireNonNull(prompts, "prompts");
        this.autoCommit = Objects.requireNonNull(autoCommit, "autoCommit");
        this.drafting   = new MultiEditDrafting(this, Objects.requireNonNull(reads, "reads"));
        this.approval   = new MultiEditApproval(this, reads);
        this.standIn    = settings.conversation().standIn();
    }

    /** @return the conversation the dialogue holds, and the rules the file is put to */
    TaskSettings settings() {
        return settings;
    }

    /** @return what commits the tree once the change is written, when auto-commit is on */
    AutoCommit autoCommit() {
        return autoCommit;
    }

    /** @return what answers whether to apply the edits in the person's place */
    StandInAnswer standIn() {
        return standIn;
    }

    /** @return what decides whether the file may be written, asking the person when it is held */
    FileQuestion files() {
        return new FileQuestion(settings.safeguards());
    }

    @Override
    public StepResult executeStep(String[] args, Map<String, Object> context, String llmResponse) {
        String step = (String) context.getOrDefault("step", "initial");
        switch (step) {
            case "initial":
                return fileChoice.takeArguments(args, context);
            case "get_file":
                return fileChoice.takeNamedFile(context, llmResponse);
            case "search_file":
                return fileChoice.search(context, llmResponse);
            case "select_file":
                return fileChoice.takeSelection(context, llmResponse);
            case "get_edit_request":
                return drafting.takeAskedRequest(context, llmResponse);
            case "prepare_edits":
                return drafting.prepare(context);
            case "preview_edits":
                return approval.readConsent(context, llmResponse);
            case "modify_edits":
                return drafting.modifyRequest(context, llmResponse);
            case "apply_edits":
                return approval.apply(context);
            default:
                return StepResult.failure("Unknown step: " + step, context);
        }
    }

    /**
     * Moves the run to {@code step} and takes it at once, with no answer to give it.
     *
     * @param step    the step to take
     * @param args    the arguments to take it with
     * @param context the run's context
     * @return that step's result
     */
    StepResult continueAt(String step, String[] args, Map<String, Object> context) {
        context.put("step", step);
        return executeStep(args, context, null);
    }

    @Override
    public String getInitialPrompt(String[] args) {
        if (args.length < 1) {
            return "The user wants to perform multiple edits but didn't specify which file. What file should be edited?";
        } else if (args.length < 2) {
            return "The user wants to edit " +
                   args[0] +
                   " but didn't specify what changes to make. What edits should be performed?";
        }
        return null;
    }

    @Override
    public boolean supportsIterativeExecution(String[] args) {
        return true;
    }

    /**
     * What is wrong with edit blocks that do not parse, and how to write them.
     *
     * <p>The arguments arrive joined with spaces, so blocks written on one line, or given as
     * separate tokens, lose the line breaks the grammar requires.</p>
     *
     * @param file the file the edit was for
     * @return the message
     */
    static String malformedRequest(String file) {
        return "Error: the edit blocks could not be read. EDIT_START, OLD:, NEW:, REPLACE_ALL: and "
               + "EDIT_END must each start their own line (REPLACE_ALL: may be left out, which means "
               + "false), and a text of more than one word or line "
               + "needs ARGS_BEGIN/ARGS_END around the arguments so its line breaks are kept:\n"
               + "ARGS_BEGIN\n"
               + (file == null || file.isBlank() ? "<file>" : file) + "\n"
               + "EDIT_START\n"
               + "OLD: <the exact text in the file, with its whitespace>\n"
               + "NEW: <the text to put in its place>\n"
               + "REPLACE_ALL: false\n"
               + "EDIT_END\n"
               + "ARGS_END\n"
               + "Nothing was changed.";
    }

    /**
     * The edit operations a request asks for.
     *
     * <p>Blocks are parsed as written, with no model round-trip. Blocks that do not parse, and a
     * model's request in words, are refused rather than handed to a second model: that model is
     * shown nothing of the conversation, so its reply -- "you have not said which file" -- would
     * come back as the error. The model that wrote the request is told how to write it instead.</p>
     *
     * @param path            the file being edited
     * @param originalContent what the file holds
     * @param requestParts    the arguments after the file
     * @return the operations, which may be none; empty when the request has to be refused with
     *         {@link #malformedRequest(String)}
     */
    Optional<List<EditOperation>> operationsFor(Path path, String originalContent,
                                                String[] requestParts) {
        String combinedRequest = String.join(" ", requestParts);
        if (containsStructuredEditBlocks(combinedRequest)) {
            return Optional.of(parseStructuredEditBlocks(combinedRequest));
        }
        if (combinedRequest.toUpperCase(Locale.ROOT).contains("EDIT_START")
            || ModelDispatch.isModelDriven()) {
            return Optional.empty();
        }
        if (ModelWrittenEdits.areNeededFor(requestParts)) {
            return Optional.of(ModelWrittenEdits.askFor(path, originalContent, combinedRequest,
                                                        prompts));
        }
        return Optional.of(parseDirectEditOperations(requestParts));
    }

    private static boolean containsStructuredEditBlocks(String text) {
        return EditBlocks.present(text);
    }

    private static List<EditOperation> parseStructuredEditBlocks(String text) {
        return EditBlocks.parse(text);
    }

    /**
     * Reads the arguments as old/new pairs, each replacing as {@code -r} says.
     *
     * @param parts the arguments after the file
     * @return one operation per pair; a final unpaired argument is dropped, with a warning
     */
    private List<EditOperation> parseDirectEditOperations(String[] parts) {
        if (parts.length % 2 != 0) {
            OutputFormatter.printWarning(
                    "Ignoring unpaired final edit argument: " + parts[parts.length - 1]);
        }
        List<EditOperation> operations = new ArrayList<>();
        for (int i = 0; i < parts.length - 1; i += 2) {
            operations.add(new EditOperation(parts[i], parts[i + 1], replaceAll));
        }
        return operations;
    }

    @Override
    public Integer call() throws Exception {
        if (filePath == null) {
            return execute(replaceAll ? new String[] {"-r"} : new String[0]);
        }
        List<String> argList = new ArrayList<>();
        argList.add(filePath);
        if (editRequestParts != null) {
            Collections.addAll(argList, editRequestParts);
        }
        // The picocli-bound flag goes back into argv so execute() has one source of truth for it,
        // as AgentCommand.call() does for its own options. execute() resets the field, since this
        // command is a reused singleton, and would otherwise discard a --replace-all picocli bound.
        if (replaceAll) {
            argList.add("-r");
        }
        return execute(argList.toArray(new String[0]));
    }

    @Override
    public int execute(String[] args) {
        startCommandLogging("multiedit", args);
        logStep("Initializing multi-edit command");
        // -r/--replace-all is consumed here, so on the registry path (shell, script, agentic
        // dispatch) it takes effect and is not passed on as part of the edit request.
        String[] remaining = extractReplaceAllFlag(args);
        logStep("Starting iterative multi-edit execution");
        logStep("Multi-edit configuration", String.format("Replace all: %b", replaceAll));
        int result = new IterativeExecutor(settings.conversation()).execute(this, remaining);
        completeCommandLogging(result);
        return result;
    }

    /**
     * Consumes {@code -r}/{@code --replace-all} from {@code argv}, setting {@link #replaceAll}.
     *
     * <p>{@code replaceAll} is reset to {@code false} first so this reused singleton does not carry a
     * previous invocation's flag into a later one.</p>
     *
     * @param argv the raw argument vector (may be {@code null})
     * @return the remaining arguments, never {@code null}
     */
    private String[] extractReplaceAllFlag(String[] argv) {
        this.replaceAll = false;
        if (argv == null) {
            return new String[0];
        }
        List<String> remaining = new ArrayList<>(argv.length);
        for (String token : argv) {
            if ("-r".equals(token) || "--replace-all".equals(token)) {
                this.replaceAll = true;
            } else {
                remaining.add(token);
            }
        }
        return remaining.toArray(new String[0]);
    }

    @Override
    public String getUsage() {
        // One form per line: joined with " OR " they made one line well over 300 characters, which
        // wrapped into a block no one could pick an option out of.
        return "multiedit <file> \"<edit-request>\"\n"
             + "multiedit <file> \"<old1>\" \"<new1>\" [\"<old2>\" \"<new2>\"] ... [-r|--replace-all]\n"
             + "multiedit <file> \"EDIT_START\\nOLD: <old>\\nNEW: <new>\\nREPLACE_ALL: <true|false>\\nEDIT_END\"\n"
             + "  Repeat EDIT_START..EDIT_END blocks for several deterministic edits.";
    }
}
