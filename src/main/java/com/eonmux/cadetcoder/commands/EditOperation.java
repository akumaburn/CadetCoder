package com.eonmux.cadetcoder.commands;

/**
 * One replacement {@code multiedit} makes.
 *
 * @param oldString  the exact text to find, whitespace included
 * @param newString  the text to put in its place
 * @param replaceAll whether every occurrence is replaced rather than only the first
 */
record EditOperation(String oldString, String newString, boolean replaceAll) {

    /**
     * The text with this replacement made.
     *
     * @param content the text to edit
     * @return the edited text
     * @throws IllegalArgumentException when the old text is empty, equals the new text, or is not
     *                                  in {@code content}; the message says which, and for a miss
     *                                  what the text holds instead
     */
    String applyTo(String content) {
        // An empty OLD would match at index 0 (or between every character with replace-all),
        // inserting or duplicating NEW and corrupting the file.
        if (oldString.isEmpty()) {
            throw new IllegalArgumentException("Old text to find cannot be empty");
        }
        if (oldString.equals(newString)) {
            throw new IllegalArgumentException("Old and new strings cannot be the same");
        }
        int index = content.indexOf(oldString);
        if (index == -1) {
            // The reader already knows what it asked for; what it needs is what is there instead.
            // See UnmatchedEdit for the six-requests-in-a-row this replaces.
            throw new IllegalArgumentException(UnmatchedEdit.reasonItDidNotMatch(content, oldString));
        }
        if (replaceAll) {
            return content.replace(oldString, newString);
        }
        return content.substring(0, index) + newString + content.substring(index + oldString.length());
    }
}
