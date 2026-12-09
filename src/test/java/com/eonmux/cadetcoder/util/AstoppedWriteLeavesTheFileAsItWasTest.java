package com.eonmux.cadetcoder.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A write staged a chunk at a time can be stopped between chunks, and a stopped write leaves the
 * target exactly as it was, with no staging file beside it.
 */
class AstoppedWriteLeavesTheFileAsItWasTest {

    /** Three chunks and a bit, so the write is asked to stop more than once. */
    private static final int LARGE = 3 * 1024 * 1024 + 17;

    @Test
    void aWriteThatGoesOnIsWrittenWholeAndAskedBeforeEachChunk(@TempDir Path dir) throws IOException {
        Path          target = dir.resolve("big.txt");
        List<Integer> asked  = new ArrayList<>();

        boolean written = AtomicFileWrite.write(target, "a".repeat(LARGE).getBytes(StandardCharsets.UTF_8),
                                                staged -> !asked.add(staged));

        assertThat(written).isTrue();
        assertThat(Files.size(target)).isEqualTo(LARGE);
        assertThat(asked).containsExactly(0, 1024 * 1024, 2 * 1024 * 1024, 3 * 1024 * 1024);
        assertThat(filesIn(dir)).containsExactly("big.txt");
    }

    @Test
    void aWriteStoppedPartWayLeavesTheTargetAndNoStagingFile(@TempDir Path dir) throws IOException {
        Path target = Files.writeString(dir.resolve("big.txt"), "original");

        boolean written = AtomicFileWrite.write(target, "a".repeat(LARGE).getBytes(StandardCharsets.UTF_8),
                                                staged -> staged > 0);

        assertThat(written).isFalse();
        assertThat(Files.readString(target)).isEqualTo("original");
        assertThat(filesIn(dir)).containsExactly("big.txt");
    }

    @Test
    void aStoppableWriteStillKeepsThePermissionsOfWhatItReplaces(@TempDir Path dir) throws IOException {
        assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"));
        Path script = Files.writeString(dir.resolve("build.sh"), "#!/bin/sh\necho one\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-x---"));

        AtomicFileWrite.write(script, "a".repeat(LARGE).getBytes(StandardCharsets.UTF_8), staged -> false);

        assertThat(Files.getPosixFilePermissions(script))
                .isEqualTo(PosixFilePermissions.fromString("rwxr-x---"));
    }

    private static List<String> filesIn(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(file -> file.getFileName().toString()).toList();
        }
    }
}
