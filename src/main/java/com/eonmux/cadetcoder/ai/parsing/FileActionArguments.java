package com.eonmux.cadetcoder.ai.parsing;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.eonmux.cadetcoder.ai.parsing.ActionArguments.addIntegerOption;
import static com.eonmux.cadetcoder.ai.parsing.ActionArguments.addOption;
import static com.eonmux.cadetcoder.ai.parsing.ParameterValues.asString;
import static com.eonmux.cadetcoder.ai.parsing.ParameterValues.asStringList;
import static com.eonmux.cadetcoder.ai.parsing.ParameterValues.firstString;
import static com.eonmux.cadetcoder.ai.parsing.ParameterValues.flagTrue;

/**
 * How the commands that read, list and write files want to be asked. The commands that change
 * part of a file are {@link EditActionArguments}'s.
 */
final class FileActionArguments {

    private FileActionArguments() {}

    /**
     * {@code read <file_path> [--limit <n>] [--offset <n>]}.
     *
     * <p>{@code ReadCommand} matches its flags literally as separate tokens, not as
     * {@code --limit=50}, so each is emitted as two.</p>
     */
    static ActionArgv read(ParsedAction action) {
        List<String> args = new ArrayList<>();
        String       path = action.getFilePath();
        if (path != null) {
            args.add(path);
        }
        addIntegerOption(args, "--limit", action.getIntegerParameter("limit"));
        addIntegerOption(args, "--offset", action.getIntegerParameter("offset"));
        return new ActionArgv("read", args);
    }

    /**
     * Every path as its own argv entry, then the batch options.
     *
     * <p>A model that named one path still works; a model that named five gets all five.</p>
     */
    static ActionArgv multiread(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        for (String path : asStringList(parameters.get("paths"))) {
            args.add(path);
        }
        if (args.isEmpty()) {
            String single = action.getFilePath();
            if (single != null) {
                args.add(single);
            }
        }
        addIntegerOption(args, "--limit", action.getIntegerParameter("limit"));
        addIntegerOption(args, "--offset", action.getIntegerParameter("offset"));
        addIntegerOption(args, "--max-files", either(action, "max_files", "max-files"));
        addIntegerOption(args, "--max-total-lines",
                         either(action, "max_total_lines", "max-total-lines"));
        return new ActionArgv("multiread", args);
    }

    /**
     * {@code write <file_path> <content> [-f]}.
     *
     * <p>Content is one verbatim argument: {@code WriteCommand} captures the first non-flag token
     * after the path as the whole content.</p>
     */
    static ActionArgv write(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        String path = action.getFilePath();
        if (path != null) {
            args.add(path);
        }
        String content = firstString(parameters, "content", "text");
        if (content != null) {
            args.add(content);
        }
        if (flagTrue(parameters, "force")) {
            args.add("-f");
        }
        return new ActionArgv("write", args);
    }

    /** {@code ls [path]} then the boolean flags and {@code --max-depth}, as LSCommand takes them. */
    static ActionArgv ls(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        String path = action.getFilePath();
        if (path != null) {
            args.add(path);
        }
        if (flagTrue(parameters, "all", "show_all", "show-all")) {
            args.add("-a");
        }
        if (flagTrue(parameters, "long", "long_format")) {
            args.add("-l");
        }
        if (flagTrue(parameters, "recursive")) {
            args.add("-R");
        }
        if (flagTrue(parameters, "reverse")) {
            args.add("-r");
        }
        if (flagTrue(parameters, "dirs_first", "dirs-first")) {
            args.add("-d");
        }
        addIntegerOption(args, "--max-depth", either(action, "max_depth", "max-depth"));
        return new ActionArgv("ls", args);
    }

    /** {@code notebookread <notebook> [--cell <id>]}. */
    static ActionArgv notebookread(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        addNotebookPath(args, action);
        String cell = firstString(parameters, "cell", "cell_id");
        if (cell != null) {
            args.add("--cell");
            args.add(cell);
        }
        return new ActionArgv("notebookread", args);
    }

    /** {@code notebookedit <notebook> <cell> <source> [--type <t>] [--mode <m>]}. */
    static ActionArgv notebookedit(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        addNotebookPath(args, action);
        String cellId = firstString(parameters, "cell_id", "cell");
        if (cellId != null) {
            args.add(cellId);
        }
        String source = firstString(parameters, "source", "new_source");
        if (source != null) {
            args.add(source);
        }
        addOption(args, "--type", asString(parameters.get("type")));
        addOption(args, "--mode", asString(parameters.get("mode")));
        return new ActionArgv("notebookedit", args);
    }

    /** The notebook first, named either way a model names it. */
    private static void addNotebookPath(List<String> args, ParsedAction action) {
        String path = action.getFilePath();
        if (path == null) {
            path = asString(action.parameters().get("notebook_path"));
        }
        if (path != null) {
            args.add(path);
        }
    }

    /** The first of two spellings of one integer option that the action actually carries. */
    private static Integer either(ParsedAction action, String first, String second) {
        Integer value = action.getIntegerParameter(first);
        return value != null ? value : action.getIntegerParameter(second);
    }
}
