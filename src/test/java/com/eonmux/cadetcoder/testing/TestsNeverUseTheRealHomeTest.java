package com.eonmux.cadetcoder.testing;

import static org.junit.Assert.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.Test;

/**
 * The tests run with {@code user.home} at the test home directory, whatever {@code user.home}
 * the test process started with.
 */
public class TestsNeverUseTheRealHomeTest {

    @Test
    public void theHomeTheTestsSeeIsTheTestHome() {
        assertEquals(TestHome.directory(), Paths.get(System.getProperty("user.home")));
    }

    @Test
    public void theTestHomeIsTheOneTheBuildNamed() {
        String named = System.getProperty(TestHome.PROPERTY, "");
        if (!named.isBlank()) {
            assertEquals(Paths.get(named).toAbsolutePath(), TestHome.directory());
        }
    }

    @Test
    public void aConfigurationDirectoryIsCreatedInsideTheTestHome() throws IOException {
        Path configurations = TestHome.directory().resolve("configurations");
        Set<Path> before = children(configurations);
        TestServices.create();
        Set<Path> created = children(configurations);
        created.removeAll(before);
        assertEquals(1, created.size());
    }

    private static Set<Path> children(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return new HashSet<>();
        }
        try (Stream<Path> entries = Files.list(directory)) {
            return entries.collect(Collectors.toCollection(HashSet::new));
        }
    }
}
