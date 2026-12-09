package com.eonmux.cadetcoder.config;

import com.eonmux.cadetcoder.test.TestOutputCapture;
import com.eonmux.cadetcoder.ui.ConsoleNotices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The directories a configuration names exist once it is in force, and a directory that cannot be
 * made is reported rather than thrown.
 */
class TheDirectoriesAConfigurationNamesAreMadeTest {

    @TempDir
    Path directory;

    private TestOutputCapture output;

    @BeforeEach
    void capture() {
        output = new TestOutputCapture();
    }

    @AfterEach
    void restore() {
        output.restore();
    }

    private Configuration basedAt(Path base) {
        Configuration config = new Configuration();
        config.setBaseDir(base.toString());
        config.getLogging().setLogFile("logs/cadet.log");
        return config;
    }

    @Test
    void everyDirectoryUnderTheBaseIsMade() {
        Path base = directory.resolve("base");

        ConfigDirectories.ensure(basedAt(base), Notices.SILENT);

        assertThat(base.resolve("logs")).isDirectory();
        assertThat(base.resolve("sessions")).isDirectory();
        assertThat(base.resolve("indexes")).isDirectory();
        assertThat(base.resolve("models")).isDirectory();
    }

    @Test
    void aLogFileGivenByAbsolutePathHasItsOwnDirectoryMade() {
        Configuration config = basedAt(directory.resolve("base"));
        Path          logDir = directory.resolve("elsewhere");
        config.getLogging().setLogFile(logDir.resolve("cadet.log").toString());

        ConfigDirectories.ensure(config, Notices.SILENT);

        assertThat(logDir).isDirectory();
    }

    @Test
    void whatIsMadeIsAnnouncedWhenAnnouncingIsAllowed() {
        Path base = directory.resolve("base");

        ConfigDirectories.ensure(basedAt(base), new ConsoleNotices());

        assertThat(output.getAllOutput())
                .contains("Created base directory: " + base)
                .contains("Created sessions directory: " + base.resolve("sessions"));
    }

    @Test
    void nothingIsSaidWhileTheManagerIsBeingBuilt() {
        ConfigDirectories.ensure(basedAt(directory.resolve("base")), Notices.SILENT);

        assertThat(output.getAllOutput()).isEmpty();
    }

    @Test
    void aBaseDirectoryThatCannotBeMadeIsReportedRatherThanThrown() throws Exception {
        Path inTheWay = Files.writeString(directory.resolve("in-the-way"), "not a directory");

        ConfigDirectories.ensure(basedAt(inTheWay.resolve("base")), new ConsoleNotices());

        assertThat(output.getAllOutput()).contains("Failed to create directories: ");
    }

    @Test
    void aBaseDirectoryThisRunMadeIsPrivateToItsOwner() throws Exception {
        assumeTrue(Files.getFileStore(directory).supportsFileAttributeView(PosixFileAttributeView.class));
        Path base = directory.resolve("base");

        ConfigDirectories.ensure(basedAt(base), Notices.SILENT);

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(base))).isEqualTo("rwx------");
    }

    @Test
    void aBaseDirectoryTheUserNamedAndThisRunDidNotMakeIsLeftAsItIs() throws Exception {
        assumeTrue(Files.getFileStore(directory).supportsFileAttributeView(PosixFileAttributeView.class));
        Path base = Files.createDirectory(directory.resolve("shared"));
        Files.setPosixFilePermissions(base, PosixFilePermissions.fromString("rwxr-xr-x"));

        ConfigDirectories.ensure(basedAt(base), Notices.SILENT);

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(base))).isEqualTo("rwxr-xr-x");
    }
}
