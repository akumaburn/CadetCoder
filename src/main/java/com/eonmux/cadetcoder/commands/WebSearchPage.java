package com.eonmux.cadetcoder.commands;

/**
 * The body a search API answered with, and whether it was cut short.
 *
 * <p>The truncation flag lets the caller avoid feeding silently-truncated, and therefore likely
 * malformed, JSON to the AI.</p>
 *
 * @param body      the body as read, at most the size cap
 * @param truncated whether the body was cut at the size cap
 */
public record WebSearchPage(String body, boolean truncated) {
}
