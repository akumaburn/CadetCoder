package com.eonmux.cadetcoder.commands;

/**
 * What one {@code write} was asked to do.
 *
 * <p>Immutable.</p>
 *
 * @param targetPath  the file to write, exactly as the caller named it; {@code write} never
 *                    rewrites it
 * @param content     the content given on the command line; unused when {@code interactive}
 * @param interactive whether the content is typed in after the command starts
 * @param force       whether the caller asked to overwrite an existing file without being asked
 */
record WriteRequest(String targetPath, String content, boolean interactive, boolean force) {
}
