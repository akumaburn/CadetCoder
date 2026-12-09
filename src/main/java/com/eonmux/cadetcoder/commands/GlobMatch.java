package com.eonmux.cadetcoder.commands;

import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;

/**
 * One path a glob matched, with what the listing shows about it.
 *
 * @param path         where it is
 * @param modifiedTime when it was last modified
 * @param size         its size in bytes
 * @param isDirectory  whether it is a directory
 */
record GlobMatch(Path path, FileTime modifiedTime, long size, boolean isDirectory) {

    /**
     * A match read from the attributes the walk was handed.
     *
     * @param path  the matched path
     * @param attrs its attributes
     * @return the match
     */
    static GlobMatch of(Path path, BasicFileAttributes attrs) {
        return new GlobMatch(path, attrs.lastModifiedTime(), attrs.size(), attrs.isDirectory());
    }

    /**
     * The file-name component, or an empty string when the path has none (such as a file-system
     * root), so the name order never meets a null.
     *
     * @return the name
     */
    String fileName() {
        Path name = path.getFileName();
        return name != null ? name.toString() : "";
    }
}
