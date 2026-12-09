package com.eonmux.cadetcoder.commands;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code EDIT_START}/{@code EDIT_END} block format {@code multiedit} reads, whether a caller
 * wrote the blocks or the model did.
 *
 * <p>Each block is {@code EDIT_START}, {@code OLD:}, {@code NEW:}, an optional
 * {@code REPLACE_ALL:} and {@code EDIT_END}, each opening its own line. A block parses without a
 * model round-trip, so a request written in it is applied exactly as written.</p>
 */
final class EditBlocks {

    /**
     * Compiled grammar for a single block. The {@code REPLACE_ALL:} line may be left out, which
     * means {@code false}.
     */
    private static final Pattern EDIT_BLOCK_PATTERN = Pattern.compile(
            "EDIT_START[ \\t]*\\r?\\n" +
            "OLD:[ \\t]?([\\s\\S]*?)\\r?\\n" +
            "NEW:[ \\t]?([\\s\\S]*?)" +
            "(?:\\r?\\nREPLACE_ALL:[ \\t]*(true|false)[ \\t]*)?\\r?\\n" +
            "EDIT_END",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private EditBlocks() {
    }

    /**
     * Whether the text holds at least one complete block.
     *
     * @param text the request, or a model's reply; may be {@code null}
     * @return whether a block can be parsed from it
     */
    static boolean present(String text) {
        return text != null && EDIT_BLOCK_PATTERN.matcher(text).find();
    }

    /**
     * Every block in the text, in order.
     *
     * <p>The OLD and NEW texts keep their exact whitespace; only the single newline the block layout
     * puts after each is removed.</p>
     *
     * @param text the request, or a model's reply; may be {@code null}
     * @return the operations, empty when the text holds no block
     */
    static List<EditOperation> parse(String text) {
        List<EditOperation> operations = new ArrayList<>();
        if (text == null) {
            return operations;
        }
        Matcher matcher = EDIT_BLOCK_PATTERN.matcher(text);
        while (matcher.find()) {
            boolean replaceAll = matcher.group(3) != null && Boolean.parseBoolean(matcher.group(3));
            operations.add(new EditOperation(withoutLastNewline(matcher.group(1)),
                                             withoutLastNewline(matcher.group(2)),
                                             replaceAll));
        }
        return operations;
    }

    private static String withoutLastNewline(String text) {
        return text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
    }
}
