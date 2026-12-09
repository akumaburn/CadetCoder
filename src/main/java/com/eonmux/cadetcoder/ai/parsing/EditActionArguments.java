package com.eonmux.cadetcoder.ai.parsing;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static com.eonmux.cadetcoder.ai.parsing.ActionArguments.appendRemainingPositionals;
import static com.eonmux.cadetcoder.ai.parsing.ParameterValues.normalizedKeys;
import static com.eonmux.cadetcoder.ai.parsing.ParameterValues.scalarText;

/**
 * How the commands that change part of a file want to be asked.
 *
 * <h2>Why an edit is translated rather than passed along</h2>
 *
 * <p>A model that names both the text to find and the text to put in its place has already done the
 * work {@code EditCommand} would ask a model to do. {@code EditCommand} joins whatever it is given
 * into one prose string and asks for SEARCH/REPLACE blocks; {@code MultiEditCommand} has exactly one
 * deterministic form and performs the replacement as stated. So a fully specified edit is rendered
 * into that form and dispatched there, and only an under-specified one is left to be worked out.</p>
 */
final class EditActionArguments {

    /** Parameter keys, normalised, naming the text an edit replaces. */
    private static final String[] OLD_STRING_KEYS =
            {"oldstring", "oldtext", "old", "from", "search", "find"};

    /** Parameter keys, normalised, naming the text an edit puts in its place. */
    private static final String[] NEW_STRING_KEYS =
            {"newstring", "newtext", "new", "to", "replace", "replacement"};

    /** Parameter keys, normalised, asking for every occurrence rather than the first. */
    private static final String[] REPLACE_ALL_KEYS = {"replaceall", "all", "global"};

    private EditActionArguments() {}

    /**
     * A fully specified edit, dispatched as the {@code multiedit} it is; anything less, left to
     * {@code edit} to work out.
     *
     * <p>The leftover parameters of an under-specified edit are emitted in stable key order, which
     * is alphabetical -- so {@code new_string} would arrive ahead of {@code old_string} and state
     * the replacement backwards, with nothing to say which word was which. That is the case this
     * translation exists to keep out of {@code EditCommand}.</p>
     */
    static ActionArgv edit(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        String path  = action.getFilePath();
        String block = renderEdit(parameters);
        if (path != null && block != null) {
            args.add(path);
            args.add(block);
            return new ActionArgv("multiedit", args);
        }
        if (path != null) {
            args.add(path);
        }
        appendRemainingPositionals(args, parameters);
        return new ActionArgv("edit", args);
    }

    /** {@code multiedit <file_path> <edit blocks>}. */
    static ActionArgv multiedit(ParsedAction action) {
        Map<String, Object> parameters = action.parameters();
        List<String>        args       = new ArrayList<>();
        String path = action.getFilePath();
        if (path != null) {
            args.add(path);
        }
        String edits = renderEdits(parameters.get("edits"));
        if (edits != null) {
            args.add(edits);
        }
        return new ActionArgv("multiedit", args);
    }

    /**
     * Renders the {@code edits} parameter of a multiedit into the block form the command parses.
     *
     * <p>The natural JSON shape for a multiedit is a list of objects,
     * {@code [{"old_string": "a", "new_string": "b"}]}. {@code MultiEditCommand} has exactly one
     * deterministic single-argument form -- {@code EDIT_START/OLD/NEW/REPLACE_ALL/EDIT_END} -- and
     * classifies any other single trailing argument as prose, which sends the request back to the
     * model to be re-derived. So the structure the model already supplied is translated here rather
     * than dropped and asked for again.</p>
     *
     * <p>A string that is already in block form is passed through untouched.</p>
     *
     * @param editsValue the raw {@code edits} parameter (may be {@code null})
     * @return the instruction to dispatch, or {@code null} when there is nothing usable
     */
    private static String renderEdits(Object editsValue) {
        if (editsValue == null) {
            return null;
        }
        if (!(editsValue instanceof Collection)) {
            String text = scalarText(editsValue);
            return (text == null || text.trim().isEmpty()) ? null : text;
        }

        StringBuilder blocks = new StringBuilder();
        for (Object element : (Collection<?>) editsValue) {
            String block = renderEdit(element);
            if (block == null) {
                continue;
            }
            if (blocks.length() > 0) {
                blocks.append('\n');
            }
            blocks.append(block);
        }
        return blocks.length() == 0 ? null : blocks.toString();
    }

    /**
     * Renders one deterministic replacement into the block form {@code MultiEditCommand} parses, or
     * {@code null} when the map names nothing to replace.
     *
     * <p>Used for each entry of a multiedit's {@code edits} list and for the parameters of a single
     * {@code edit} action, which is the same thing said once: both name the text to find and the
     * text to put in its place.</p>
     */
    private static String renderEdit(Object element) {
        if (!(element instanceof Map)) {
            String text = scalarText(element);
            return (text == null || text.trim().isEmpty()) ? null : text;
        }

        Map<String, Object> edit      = normalizedKeys((Map<?, ?>) element);
        String              oldString = firstScalarOf(edit, OLD_STRING_KEYS);
        if (oldString == null || oldString.isEmpty()) {
            return null;
        }
        String newString  = firstScalarOf(edit, NEW_STRING_KEYS);
        String replaceAll = firstScalarOf(edit, REPLACE_ALL_KEYS);

        return "EDIT_START\n"
               + "OLD: " + oldString + "\n"
               + "NEW: " + (newString != null ? newString : "") + "\n"
               + "REPLACE_ALL: " + Boolean.parseBoolean(replaceAll != null ? replaceAll.trim() : "false")
               + "\nEDIT_END";
    }

    /** The first present scalar value among {@code keys}, or {@code null}. */
    private static String firstScalarOf(Map<String, Object> values, String... keys) {
        for (String key : keys) {
            String text = scalarText(values.get(key));
            if (text != null) {
                return text;
            }
        }
        return null;
    }
}
