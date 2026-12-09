package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.config.Configuration;
import com.eonmux.cadetcoder.testing.ManualTicker;
import com.eonmux.cadetcoder.testing.TestServices;
import com.eonmux.cadetcoder.util.ProjectTreeWalk;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A path a model wrote with the wrong case is repaired to the file the project has.
 *
 * <p>The case-insensitive match is the first repair asked for after existence, and it walks the
 * path one segment at a time, so it has to work from a filesystem root as well as from the working
 * directory.</p>
 */
public class APathWrittenInTheWrongCaseIsFoundTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final ActionPaths paths = new ActionPaths(TestServices.create().command(ChatCommand.class),
                                                      new ProjectTreeWalk(new Configuration().getIndexing()),
                                                      new FileSearchMemory(ManualTicker.standing()));

    @Test
    public void anAbsolutePathIsMatchedSegmentBySegmentIgnoringCase() throws IOException {
        Path real = folder.getRoot().toPath().resolve("Docs").resolve("ReadMe.TXT");
        Files.createDirectories(real.getParent());
        Files.writeString(real, "probe");
        String asked = folder.getRoot().toPath().resolve("docs").resolve("readme.txt").toString();

        assertThat(paths.bestReplacementFor(asked, Map.of())).isEqualTo(real.toString());
    }

    @Test
    public void aRelativePathIsMatchedFromTheWorkingDirectoryAndStaysRelative() {
        String asked = "SRC/test/java/com/eonmux/cadetcoder/commands/apathwrittenInTheWrongCaseIsFoundTest.java";

        assertThat(paths.bestReplacementFor(asked, Map.of()))
                .isEqualTo("src/test/java/com/eonmux/cadetcoder/commands/APathWrittenInTheWrongCaseIsFoundTest.java");
    }
}
