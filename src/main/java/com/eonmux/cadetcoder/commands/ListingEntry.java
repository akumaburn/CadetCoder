package com.eonmux.cadetcoder.commands;

import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * One entry of a directory listing, with the attributes read for it.
 *
 * @param path  where the entry is
 * @param attrs what the file system said about it when it was read
 */
record ListingEntry(Path path, BasicFileAttributes attrs) {

    /** @return the entry's own name, without the directory it is in */
    String name() {
        return path.getFileName().toString();
    }

    /** @return whether the entry is a directory */
    boolean isDirectory() {
        return attrs.isDirectory();
    }
}
